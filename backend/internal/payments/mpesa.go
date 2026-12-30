package payments

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"time"
)

type MpesaClient struct {
	cfg     MpesaConfig
	baseURL string
	http    *http.Client
	now     func() time.Time

	mu          sync.Mutex
	token       string
	tokenExpiry time.Time
}

func newMpesaClient(cfg MpesaConfig, client *http.Client, now func() time.Time) *MpesaClient {
	if now == nil {
		now = time.Now
	}
	if client == nil {
		client = &http.Client{Timeout: 30 * time.Second}
	}
	base := strings.TrimRight(cfg.BaseURL, "/")
	if base == "" {
		if strings.EqualFold(cfg.Environment, "production") {
			base = "https://api.safaricom.co.ke"
		} else {
			base = "https://sandbox.safaricom.co.ke"
		}
	}
	if cfg.TransactionType == "" {
		cfg.TransactionType = "CustomerPayBillOnline"
	}
	if cfg.B2CCommandID == "" {
		cfg.B2CCommandID = "BusinessPayment"
	}
	return &MpesaClient{cfg: cfg, baseURL: base, http: client, now: now}
}

func (c *MpesaClient) STKEnabled() bool {
	return c.cfg.ConsumerKey != "" && c.cfg.ConsumerSecret != "" &&
		c.cfg.ShortCode != "" && c.cfg.PassKey != "" && c.cfg.CallbackURL != ""
}

func (c *MpesaClient) B2CEnabled() bool {
	credentialOK := c.cfg.B2CSecurityCredential != "" ||
		(c.cfg.B2CInitiatorPassword != "" && c.cfg.B2CCertPEM != "")
	return c.cfg.ConsumerKey != "" && c.cfg.ConsumerSecret != "" && credentialOK &&
		c.cfg.B2CShortCode != "" && c.cfg.B2CInitiatorName != "" &&
		c.cfg.B2CResultURL != "" && c.cfg.B2CTimeoutURL != ""
}

func (c *MpesaClient) password(ts string) string {
	sum := c.cfg.ShortCode + c.cfg.PassKey + ts
	return base64.StdEncoding.EncodeToString([]byte(sum))
}

// Daraja timestamps are formatted in East Africa Time (UTC+3).
func (c *MpesaClient) timestamp() string {
	return c.now().In(time.FixedZone("EAT", 3*60*60)).Format("20060102150405")
}

func (c *MpesaClient) accessToken(ctx context.Context) (string, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.token != "" && c.now().Before(c.tokenExpiry) {
		return c.token, nil
	}
	endpoint := c.baseURL + "/oauth/v1/generate?grant_type=client_credentials"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return "", err
	}
	req.SetBasicAuth(c.cfg.ConsumerKey, c.cfg.ConsumerSecret)
	resp, err := c.http.Do(req)
	if err != nil {
		return "", transportError("M-Pesa OAuth request failed: %v", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode >= 500 {
		return "", transportError("M-Pesa OAuth returned HTTP %d", resp.StatusCode)
	}
	if resp.StatusCode >= 400 {
		return "", invalidError("M-Pesa OAuth rejected the consumer credentials (HTTP %d)", resp.StatusCode)
	}
	var body struct {
		AccessToken TextString `json:"access_token"`
		ExpiresIn   TextString `json:"expires_in"`
	}
	if err := json.Unmarshal(raw, &body); err != nil || body.AccessToken == "" {
		return "", unavailableError("M-Pesa OAuth response did not include an access token")
	}
	ttl := 3500 * time.Second
	if seconds, parseErr := time.ParseDuration(string(body.ExpiresIn) + "s"); parseErr == nil && seconds > 120*time.Second {
		ttl = seconds - 60*time.Second
	}
	c.token = string(body.AccessToken)
	c.tokenExpiry = c.now().Add(ttl)
	return c.token, nil
}

func (c *MpesaClient) postJSON(ctx context.Context, path string, payload any, out any) (int, error) {
	token, err := c.accessToken(ctx)
	if err != nil {
		return 0, err
	}
	rawBody, err := json.Marshal(payload)
	if err != nil {
		return 0, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+path, bytes.NewReader(rawBody))
	if err != nil {
		return 0, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+token)
	resp, err := c.http.Do(req)
	if err != nil {
		return 0, transportError("M-Pesa request failed: %v", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if len(raw) > 0 && out != nil {
		_ = json.Unmarshal(raw, out)
	}
	return resp.StatusCode, nil
}

type darajaErrorBody struct {
	ErrorCode    string `json:"errorCode"`
	ErrorMessage string `json:"errorMessage"`
}

type stkPushResponse struct {
	MerchantRequestID   string `json:"MerchantRequestID"`
	CheckoutRequestID   string `json:"CheckoutRequestID"`
	ResponseCode        string `json:"ResponseCode"`
	ResponseDescription string `json:"ResponseDescription"`
	CustomerMessage     string `json:"CustomerMessage"`
	darajaErrorBody
}

func (c *MpesaClient) STKPush(ctx context.Context, rawPhone, integerAmount, reference, description string) (ChargeInitiation, error) {
	phone, err := NormalizeKenyanPhone(rawPhone)
	if err != nil {
		return ChargeInitiation{}, invalidError("%s", err.Error())
	}
	ts := c.timestamp()
	partyB := c.cfg.PartyB
	if partyB == "" {
		partyB = c.cfg.ShortCode
	}
	if reference == "" {
		reference = "BahariMRV"
	}
	if len(reference) > 12 {
		reference = reference[:12]
	}
	if description == "" {
		description = "BahariMRV payment"
	}
	payload := map[string]any{
		"BusinessShortCode": c.cfg.ShortCode,
		"Password":          c.password(ts),
		"Timestamp":         ts,
		"TransactionType":   c.cfg.TransactionType,
		"Amount":            integerAmount,
		"PartyA":            phone,
		"PartyB":            partyB,
		"PhoneNumber":       phone,
		"CallBackURL":       c.cfg.CallbackURL,
		"AccountReference":  reference,
		"TransactionDesc":   truncateRunes(description, 100),
	}
	var out stkPushResponse
	status, err := c.postJSON(ctx, "/mpesa/stkpush/v1/processrequest", payload, &out)
	if err != nil {
		return ChargeInitiation{}, err
	}
	if status >= 500 {
		return ChargeInitiation{}, transportError("M-Pesa STK push returned HTTP %d", status)
	}
	if status >= 400 || out.ResponseCode != "0" || out.CheckoutRequestID == "" {
		msg := firstNonEmpty(out.ResponseDescription, out.CustomerMessage, out.ErrorMessage)
		if msg == "" {
			msg = fmt.Sprintf("M-Pesa STK push was rejected (HTTP %d)", status)
		}
		return ChargeInitiation{}, invalidError("%s", msg)
	}
	return ChargeInitiation{
		Provider: RailMpesa, ProviderReference: out.CheckoutRequestID,
		ProviderRefAlt: out.MerchantRequestID, Status: "pending",
	}, nil
}

type stkQueryResponse struct {
	ResponseCode        string     `json:"ResponseCode"`
	ResponseDescription string     `json:"ResponseDescription"`
	ResultCode          TextString `json:"ResultCode"`
	ResultDesc          string     `json:"ResultDesc"`
	ErrorMessage        string     `json:"errorMessage"`
}

func (c *MpesaClient) STKQuery(ctx context.Context, checkoutRequestID string) (ChargeStatus, error) {
	if checkoutRequestID == "" {
		return ChargeStatus{}, invalidError("checkout request reference is missing")
	}
	ts := c.timestamp()
	payload := map[string]any{
		"BusinessShortCode": c.cfg.ShortCode,
		"Password":          c.password(ts),
		"Timestamp":         ts,
		"CheckoutRequestID": checkoutRequestID,
	}
	var out stkQueryResponse
	status, err := c.postJSON(ctx, "/mpesa/stkpushquery/v1/query", payload, &out)
	if err != nil {
		return ChargeStatus{}, err
	}
	if status >= 500 || strings.Contains(strings.ToLower(out.ErrorMessage), "being processed") {
		return ChargeStatus{Status: "pending"}, nil
	}
	if string(out.ResultCode) != "" {
		if string(out.ResultCode) == "0" {
			return ChargeStatus{Status: "paid"}, nil
		}
		return ChargeStatus{Status: "failed", FailureReason: firstNonEmpty(out.ResultDesc, "M-Pesa transaction was not completed")}, nil
	}
	// ResponseCode 11 ("The service request is still being processed") or similar
	// intermediate states keep the payment pending for later reconciliation.
	return ChargeStatus{Status: "pending", FailureReason: out.ResponseDescription}, nil
}

func (c *MpesaClient) securityCredential() (string, error) {
	if c.cfg.B2CSecurityCredential != "" {
		return c.cfg.B2CSecurityCredential, nil
	}
	return EncryptSecurityCredential(c.cfg.B2CInitiatorPassword, []byte(c.cfg.B2CCertPEM))
}

// EncryptSecurityCredential RSA-PKCS#1 v1.5 encrypts the B2C initiator password
// with Safaricom's public certificate and base64-encodes it for Daraja.
func EncryptSecurityCredential(password string, certPEM []byte) (string, error) {
	block, _ := pem.Decode(certPEM)
	if block == nil {
		return "", fmt.Errorf("M-Pesa public certificate PEM could not be parsed")
	}
	var pub *rsa.PublicKey
	if cert, err := x509.ParseCertificate(block.Bytes); err == nil {
		pub, _ = cert.PublicKey.(*rsa.PublicKey)
	}
	if pub == nil {
		if parsed, err := x509.ParsePKIXPublicKey(block.Bytes); err == nil {
			pub, _ = parsed.(*rsa.PublicKey)
		}
	}
	if pub == nil {
		return "", fmt.Errorf("M-Pesa public certificate does not contain an RSA key")
	}
	encrypted, err := rsa.EncryptPKCS1v15(rand.Reader, pub, []byte(password))
	if err != nil {
		return "", fmt.Errorf("could not encrypt M-Pesa security credential: %w", err)
	}
	return base64.StdEncoding.EncodeToString(encrypted), nil
}

type b2cResponse struct {
	ConversationID           string `json:"ConversationID"`
	OriginatorConversationID string `json:"OriginatorConversationID"`
	ResponseCode             string `json:"ResponseCode"`
	ResponseDescription      string `json:"ResponseDescription"`
	ErrorMessage             string `json:"errorMessage"`
}

func (c *MpesaClient) B2CPayment(ctx context.Context, rawPhone, integerAmount, remarks string) (PayoutInitiation, error) {
	phone, err := NormalizeKenyanPhone(rawPhone)
	if err != nil {
		return PayoutInitiation{}, invalidError("%s", err.Error())
	}
	credential, err := c.securityCredential()
	if err != nil {
		return PayoutInitiation{}, invalidError("%s", err.Error())
	}
	if remarks == "" {
		remarks = "BahariMRV withdrawal"
	}
	payload := map[string]any{
		"InitiatorName":      c.cfg.B2CInitiatorName,
		"SecurityCredential": credential,
		"CommandID":          c.cfg.B2CCommandID,
		"Amount":             integerAmount,
		"PartyA":             c.cfg.B2CShortCode,
		"PartyB":             phone,
		"Remarks":            truncateRunes(remarks, 100),
		"QueueTimeOutURL":    c.cfg.B2CTimeoutURL,
		"ResultURL":          c.cfg.B2CResultURL,
		"Occasion":           "BahariMRV",
	}
	var out b2cResponse
	status, err := c.postJSON(ctx, "/mpesa/b2c/v1/paymentrequest", payload, &out)
	if err != nil {
		return PayoutInitiation{}, err
	}
	if status >= 500 {
		return PayoutInitiation{}, transportError("M-Pesa B2C returned HTTP %d", status)
	}
	if status >= 400 || out.ResponseCode != "0" {
		msg := firstNonEmpty(out.ResponseDescription, out.ErrorMessage)
		if msg == "" {
			msg = fmt.Sprintf("M-Pesa B2C payout was rejected (HTTP %d)", status)
		}
		return PayoutInitiation{}, invalidError("%s", msg)
	}
	return PayoutInitiation{
		ProviderReference: out.ConversationID, ProviderRefAlt: out.OriginatorConversationID, Status: "processing",
	}, nil
}

func (c *MpesaClient) B2CStatus(ctx context.Context, transactionID string) (PayoutStatus, error) {
	if transactionID == "" {
		return PayoutStatus{}, invalidError("B2C reference is required")
	}
	credential, err := c.securityCredential()
	if err != nil {
		return PayoutStatus{}, invalidError("%s", err.Error())
	}
	payload := map[string]any{
		"Initiator":          c.cfg.B2CInitiatorName,
		"SecurityCredential": credential,
		"CommandID":          "TransactionStatusQuery",
		"TransactionID":      transactionID,
		"PartyA":             c.cfg.B2CShortCode,
		"IdentifierType":     "4",
		"Remarks":            "Status reconciliation",
		"Occasion":           "BahariMRV",
	}
	var out struct {
		ResponseCode string     `json:"ResponseCode"`
		ResultCode   TextString `json:"ResultCode"`
		ResultDesc   string     `json:"ResultDesc"`
	}
	status, err := c.postJSON(ctx, "/mpesa/b2c/v1/transactionstatus", payload, &out)
	if err != nil {
		return PayoutStatus{}, err
	}
	if status >= 500 {
		return PayoutStatus{Status: "processing"}, nil
	}
	if string(out.ResultCode) != "" {
		if string(out.ResultCode) == "0" {
			return PayoutStatus{Status: "paid"}, nil
		}
		return PayoutStatus{Status: "failed", FailureReason: firstNonEmpty(out.ResultDesc, "B2C payout failed")}, nil
	}
	return PayoutStatus{Status: "processing"}, nil
}

type STKCallbackData struct {
	MerchantRequestID string
	CheckoutRequestID string
	ResultCode        int
	ResultDesc        string
	Amount            string
	ReceiptNumber     string
	PhoneNumber       string
}

func ParseSTKCallback(body []byte) (STKCallbackData, error) {
	dec := json.NewDecoder(bytes.NewReader(body))
	dec.UseNumber()
	var outer struct {
		Body struct {
			StkCallback struct {
				MerchantRequestID string `json:"MerchantRequestID"`
				CheckoutRequestID string `json:"CheckoutRequestID"`
				ResultCode        int    `json:"ResultCode"`
				ResultDesc        string `json:"ResultDesc"`
				CallbackMetadata  struct {
					Item []struct {
						Name  string `json:"Name"`
						Value any    `json:"Value"`
					} `json:"Item"`
				} `json:"CallbackMetadata"`
			} `json:"stkCallback"`
		} `json:"Body"`
	}
	if err := dec.Decode(&outer); err != nil {
		return STKCallbackData{}, fmt.Errorf("invalid M-Pesa callback body")
	}
	cb := outer.Body.StkCallback
	if cb.CheckoutRequestID == "" {
		return STKCallbackData{}, fmt.Errorf("M-Pesa callback is missing CheckoutRequestID")
	}
	data := STKCallbackData{
		MerchantRequestID: cb.MerchantRequestID, CheckoutRequestID: cb.CheckoutRequestID,
		ResultCode: cb.ResultCode, ResultDesc: cb.ResultDesc,
	}
	for _, item := range cb.CallbackMetadata.Item {
		switch item.Name {
		case "Amount":
			data.Amount = jsonScalarString(item.Value)
		case "MpesaReceiptNumber":
			data.ReceiptNumber = jsonScalarString(item.Value)
		case "PhoneNumber":
			data.PhoneNumber = jsonScalarString(item.Value)
		}
	}
	return data, nil
}

type B2CCallbackData struct {
	ConversationID           string
	OriginatorConversationID string
	TransactionID            string
	ResultCode               int
	ResultDesc               string
	Amount                   string
	Receipt                  string
}

func ParseB2CCallback(body []byte) (B2CCallbackData, error) {
	dec := json.NewDecoder(bytes.NewReader(body))
	dec.UseNumber()
	var outer struct {
		Result struct {
			ConversationID           string `json:"ConversationID"`
			OriginatorConversationID string `json:"OriginatorConversationID"`
			TransactionID            string `json:"TransactionID"`
			ResultCode               int    `json:"ResultCode"`
			ResultDesc               string `json:"ResultDesc"`
			ResultParameters         struct {
				ResultParameter []struct {
					Key   string `json:"Key"`
					Value any    `json:"Value"`
				} `json:"ResultParameter"`
			} `json:"ResultParameters"`
		} `json:"Result"`
	}
	if err := dec.Decode(&outer); err != nil {
		return B2CCallbackData{}, fmt.Errorf("invalid M-Pesa B2C callback body")
	}
	res := outer.Result
	if res.ConversationID == "" && res.OriginatorConversationID == "" && res.TransactionID == "" {
		return B2CCallbackData{}, fmt.Errorf("M-Pesa B2C callback is missing transaction identifiers")
	}
	data := B2CCallbackData{
		ConversationID: res.ConversationID, OriginatorConversationID: res.OriginatorConversationID,
		TransactionID: res.TransactionID, ResultCode: res.ResultCode, ResultDesc: res.ResultDesc,
	}
	for _, p := range res.ResultParameters.ResultParameter {
		switch p.Key {
		case "TransactionReceipt":
			data.Receipt = jsonScalarString(p.Value)
		case "TransactionAmount":
			data.Amount = jsonScalarString(p.Value)
		}
	}
	return data, nil
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func truncateRunes(s string, max int) string {
	r := []rune(s)
	if len(r) <= max {
		return s
	}
	return string(r[:max])
}
