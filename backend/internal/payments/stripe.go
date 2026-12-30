package payments

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

type StripeClient struct {
	cfg  StripeConfig
	http *http.Client
	now  func() time.Time
}

func newStripeClient(cfg StripeConfig, client *http.Client, now func() time.Time) *StripeClient {
	if now == nil {
		now = time.Now
	}
	if client == nil {
		client = &http.Client{Timeout: 30 * time.Second}
	}
	base := strings.TrimRight(cfg.BaseURL, "/")
	if base == "" {
		base = "https://api.stripe.com"
	}
	cfg.BaseURL = base
	if cfg.DefaultConnectCountry == "" {
		cfg.DefaultConnectCountry = "US"
	}
	return &StripeClient{cfg: cfg, http: client, now: now}
}

func (c *StripeClient) Enabled() bool { return c.cfg.SecretKey != "" }

type stripeErrorEnvelope struct {
	Error struct {
		Message string `json:"message"`
		Type    string `json:"type"`
		Code    string `json:"code"`
	} `json:"error"`
}

func (c *StripeClient) do(ctx context.Context, method, path string, form url.Values, idempotencyKey string, out any) error {
	if !c.Enabled() {
		return unavailableError("Stripe secret key is not configured")
	}
	var body io.Reader
	if form != nil {
		body = strings.NewReader(form.Encode())
	}
	req, err := http.NewRequestWithContext(ctx, method, c.cfg.BaseURL+path, body)
	if err != nil {
		return err
	}
	req.SetBasicAuth(c.cfg.SecretKey, "")
	if form != nil {
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	}
	if idempotencyKey != "" {
		req.Header.Set("Idempotency-Key", idempotencyKey)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return transportError("Stripe request failed: %v", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if resp.StatusCode >= 500 {
		return transportError("Stripe returned HTTP %d", resp.StatusCode)
	}
	if resp.StatusCode >= 400 {
		var env stripeErrorEnvelope
		_ = json.Unmarshal(raw, &env)
		msg := firstNonEmpty(env.Error.Message, fmt.Sprintf("Stripe rejected the request (HTTP %d)", resp.StatusCode))
		return invalidError("%s", msg)
	}
	if out != nil {
		if err := json.Unmarshal(raw, out); err != nil {
			return transportError("Stripe response could not be parsed: %v", err)
		}
	}
	return nil
}

func (c *StripeClient) InitiateCheckout(ctx context.Context, req ChargeRequest) (ChargeInitiation, error) {
	if req.OrderID == "" {
		return ChargeInitiation{}, invalidError("payment order ID is required")
	}
	amountMinor, err := MinorUnits(req.Amount, req.Currency)
	if err != nil {
		return ChargeInitiation{}, err
	}
	currency := strings.ToLower(strings.TrimSpace(req.Currency))
	if currency == "" {
		return ChargeInitiation{}, invalidError("currency is required")
	}
	successURL := firstNonEmpty(req.ReturnURL, c.cfg.CheckoutSuccessURL)
	cancelURL := firstNonEmpty(req.CancelURL, c.cfg.CheckoutCancelURL)
	if successURL == "" || cancelURL == "" {
		return ChargeInitiation{}, unavailableError("Stripe checkout return URLs are not configured")
	}
	description := req.Description
	if description == "" {
		description = "BahariMRV carbon credits"
	}
	form := url.Values{}
	form.Set("mode", "payment")
	form.Set("success_url", successURL)
	form.Set("cancel_url", cancelURL)
	form.Set("client_reference_id", req.OrderID)
	form.Set("line_items[0][quantity]", "1")
	form.Set("line_items[0][price_data][currency]", currency)
	form.Set("line_items[0][price_data][unit_amount]", strconv.FormatInt(amountMinor, 10))
	form.Set("line_items[0][price_data][product_data][name]", truncateRunes(description, 200))
	form.Set("metadata[paymentOrderId]", req.OrderID)
	form.Set("payment_intent_data[metadata][paymentOrderId]", req.OrderID)
	if req.CustomerEmail != "" {
		form.Set("customer_email", req.CustomerEmail)
	}
	var session struct {
		ID            string  `json:"id"`
		URL           string  `json:"url"`
		PaymentIntent *string `json:"payment_intent"`
	}
	if err := c.do(ctx, http.MethodPost, "/v1/checkout/sessions", form, req.IdempotencyKey, &session); err != nil {
		return ChargeInitiation{}, err
	}
	if session.ID == "" || session.URL == "" {
		return ChargeInitiation{}, transportError("Stripe checkout session response was incomplete")
	}
	pi := ""
	if session.PaymentIntent != nil {
		pi = *session.PaymentIntent
	}
	return ChargeInitiation{
		Provider: RailStripe, ProviderReference: session.ID, PaymentIntentID: pi,
		CheckoutURL: session.URL, Status: "pending",
	}, nil
}

type stripeSessionResponse struct {
	ID            string            `json:"id"`
	Status        string            `json:"status"`
	PaymentStatus string            `json:"payment_status"`
	PaymentIntent json.RawMessage   `json:"payment_intent"`
	AmountTotal   int64             `json:"amount_total"`
	Currency      string            `json:"currency"`
	Metadata      map[string]string `json:"metadata"`
}

func rawStringOrID(raw json.RawMessage) string {
	trimmed := strings.TrimSpace(string(raw))
	if trimmed == "" || trimmed == "null" {
		return ""
	}
	if trimmed[0] == '"' {
		var s string
		if json.Unmarshal([]byte(trimmed), &s) == nil {
			return s
		}
	}
	var obj struct {
		ID string `json:"id"`
	}
	if json.Unmarshal([]byte(trimmed), &obj) == nil {
		return obj.ID
	}
	return ""
}

func (c *StripeClient) QueryCheckout(ctx context.Context, sessionID string) (ChargeStatus, error) {
	if sessionID == "" {
		return ChargeStatus{}, invalidError("Stripe checkout session reference is required")
	}
	var s stripeSessionResponse
	if err := c.do(ctx, http.MethodGet, "/v1/checkout/sessions/"+url.PathEscape(sessionID), nil, "", &s); err != nil {
		return ChargeStatus{}, err
	}
	currency := strings.ToUpper(s.Currency)
	if s.Status == "complete" && s.PaymentStatus == "paid" {
		return ChargeStatus{
			Status: "paid", ProviderReceipt: rawStringOrID(s.PaymentIntent),
			AmountMinor: s.AmountTotal, Currency: currency, HasAmount: true,
		}, nil
	}
	if s.Status == "expired" {
		return ChargeStatus{Status: "expired", FailureReason: "The checkout session expired before payment was completed."}, nil
	}
	return ChargeStatus{Status: "pending"}, nil
}

// QueryPaymentIntent checks a PaymentIntent's verified settlement state and amount.
func (c *StripeClient) QueryPaymentIntent(ctx context.Context, paymentIntentID string) (ChargeStatus, error) {
	var pi struct {
		ID             string `json:"id"`
		Status         string `json:"status"`
		AmountReceived int64  `json:"amount_received"`
		Currency       string `json:"currency"`
	}
	if err := c.do(ctx, http.MethodGet, "/v1/payment_intents/"+url.PathEscape(paymentIntentID), nil, "", &pi); err != nil {
		return ChargeStatus{}, err
	}
	switch pi.Status {
	case "succeeded":
		return ChargeStatus{Status: "paid", ProviderReceipt: pi.ID, AmountMinor: pi.AmountReceived, Currency: strings.ToUpper(pi.Currency), HasAmount: true}, nil
	case "canceled":
		return ChargeStatus{Status: "failed", FailureReason: "The payment intent was cancelled."}, nil
	default:
		return ChargeStatus{Status: "pending"}, nil
	}
}

func (c *StripeClient) CreateConnectAccount(ctx context.Context, userID, email, country string) (string, error) {
	if strings.TrimSpace(userID) == "" {
		return "", invalidError("user ID is required")
	}
	if strings.TrimSpace(country) == "" {
		country = c.cfg.DefaultConnectCountry
	}
	form := url.Values{}
	form.Set("type", "express")
	form.Set("country", strings.ToUpper(strings.TrimSpace(country)))
	form.Set("capabilities[transfers][requested]", "true")
	form.Set("metadata[userId]", userID)
	if email != "" {
		form.Set("email", email)
	}
	var out struct {
		ID string `json:"id"`
	}
	if err := c.do(ctx, http.MethodPost, "/v1/accounts", form, "", &out); err != nil {
		return "", err
	}
	if out.ID == "" {
		return "", transportError("Stripe did not return a connected account ID")
	}
	return out.ID, nil
}

func (c *StripeClient) CreateAccountLink(ctx context.Context, accountID, refreshURL, returnURL string) (string, error) {
	if refreshURL == "" {
		refreshURL = c.cfg.ConnectRefreshURL
	}
	if returnURL == "" {
		returnURL = c.cfg.ConnectReturnURL
	}
	if refreshURL == "" || returnURL == "" {
		return "", unavailableError("Stripe Connect refresh and return URLs are not configured")
	}
	form := url.Values{}
	form.Set("account", accountID)
	form.Set("refresh_url", refreshURL)
	form.Set("return_url", returnURL)
	form.Set("type", "account_onboarding")
	var out struct {
		URL string `json:"url"`
	}
	if err := c.do(ctx, http.MethodPost, "/v1/account_links", form, "", &out); err != nil {
		return "", err
	}
	if out.URL == "" {
		return "", transportError("Stripe did not return an onboarding URL")
	}
	return out.URL, nil
}

func (c *StripeClient) AccountStatus(ctx context.Context, accountID string) (ConnectAccountStatus, error) {
	var out struct {
		DetailsSubmitted bool `json:"details_submitted"`
		PayoutsEnabled   bool `json:"payouts_enabled"`
	}
	if err := c.do(ctx, http.MethodGet, "/v1/accounts/"+url.PathEscape(accountID), nil, "", &out); err != nil {
		return ConnectAccountStatus{}, err
	}
	return ConnectAccountStatus{DetailsSubmitted: out.DetailsSubmitted, PayoutsEnabled: out.PayoutsEnabled}, nil
}

func (c *StripeClient) InitiateTransfer(ctx context.Context, req PayoutRequest) (PayoutInitiation, error) {
	amountMinor, err := MinorUnits(req.Amount, req.Currency)
	if err != nil {
		return PayoutInitiation{}, err
	}
	if req.StripeAccountID == "" {
		return PayoutInitiation{}, invalidError("a Stripe Connect account is required for card-currency withdrawals")
	}
	form := url.Values{}
	form.Set("amount", strconv.FormatInt(amountMinor, 10))
	form.Set("currency", strings.ToLower(req.Currency))
	form.Set("destination", req.StripeAccountID)
	form.Set("metadata[withdrawalId]", req.WithdrawalID)
	var out struct {
		ID string `json:"id"`
	}
	if err := c.do(ctx, http.MethodPost, "/v1/transfers", form, req.IdempotencyKey, &out); err != nil {
		return PayoutInitiation{}, err
	}
	if out.ID == "" {
		return PayoutInitiation{}, transportError("Stripe transfer response was incomplete")
	}
	return PayoutInitiation{ProviderReference: out.ID, Status: "paid"}, nil
}

func (c *StripeClient) TransferStatus(ctx context.Context, transferID string) (PayoutStatus, error) {
	var out struct {
		ID       string `json:"id"`
		Reversed bool   `json:"reversed"`
	}
	if err := c.do(ctx, http.MethodGet, "/v1/transfers/"+url.PathEscape(transferID), nil, "", &out); err != nil {
		return PayoutStatus{}, err
	}
	if out.Reversed {
		return PayoutStatus{Status: "failed", FailureReason: "Stripe transfer was reversed."}, nil
	}
	return PayoutStatus{Status: "paid", ProviderReceipt: out.ID}, nil
}

type StripeEvent struct {
	ID     string
	Type   string
	Object json.RawMessage
}

const stripeSignatureTolerance = 5 * time.Minute

// VerifyWebhook checks Stripe-Signature HMAC-SHA256 and timestamp tolerance and
// parses the event envelope without trusting any unverified fields.
func (c *StripeClient) VerifyWebhook(payload []byte, signatureHeader string) (StripeEvent, error) {
	if c.cfg.WebhookSecret == "" {
		return StripeEvent{}, unavailableError("Stripe webhook signing secret is not configured")
	}
	var timestamp string
	var signatures []string
	for _, part := range strings.Split(signatureHeader, ",") {
		kv := strings.SplitN(strings.TrimSpace(part), "=", 2)
		if len(kv) != 2 {
			continue
		}
		switch kv[0] {
		case "t":
			timestamp = kv[1]
		case "v1":
			signatures = append(signatures, kv[1])
		}
	}
	if timestamp == "" || len(signatures) == 0 {
		return StripeEvent{}, invalidError("Stripe-Signature header is missing timestamp or signature")
	}
	tsUnix, err := strconv.ParseInt(timestamp, 10, 64)
	if err != nil {
		return StripeEvent{}, invalidError("Stripe-Signature timestamp is invalid")
	}
	ts := time.Unix(tsUnix, 0)
	delta := c.now().Sub(ts)
	if delta < 0 {
		delta = -delta
	}
	if delta > stripeSignatureTolerance {
		return StripeEvent{}, invalidError("Stripe webhook timestamp is outside the allowed tolerance")
	}
	mac := hmac.New(sha256.New, []byte(c.cfg.WebhookSecret))
	mac.Write([]byte(timestamp + "." + string(payload)))
	expected := hex.EncodeToString(mac.Sum(nil))
	matched := false
	for _, sig := range signatures {
		if hmac.Equal([]byte(strings.ToLower(sig)), []byte(expected)) {
			matched = true
			break
		}
	}
	if !matched {
		return StripeEvent{}, invalidError("Stripe webhook signature verification failed")
	}
	var envelope struct {
		ID   string `json:"id"`
		Type string `json:"type"`
		Data struct {
			Object json.RawMessage `json:"object"`
		} `json:"data"`
	}
	if err := json.Unmarshal(payload, &envelope); err != nil || envelope.ID == "" || envelope.Type == "" {
		return StripeEvent{}, invalidError("Stripe webhook event body is invalid")
	}
	return StripeEvent{ID: envelope.ID, Type: envelope.Type, Object: envelope.Data.Object}, nil
}
