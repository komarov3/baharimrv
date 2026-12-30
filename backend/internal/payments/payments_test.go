package payments

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"math/big"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestNormalizeKenyanPhone(t *testing.T) {
	valid := map[string]string{
		"0712345678":    "254712345678",
		"+254712345678": "254712345678",
		"254712345678":  "254712345678",
		"712345678":     "254712345678",
		"0712-345-678":  "254712345678",
		"0101234567":    "254101234567",
	}
	for in, want := range valid {
		got, err := NormalizeKenyanPhone(in)
		if err != nil || got != want {
			t.Fatalf("NormalizeKenyanPhone(%q) = %q, %v; want %q", in, got, err, want)
		}
	}
	for _, bad := range []string{"", "12345", "+14155552671", "071234567", "0800000000", "2547123456789"} {
		if got, err := NormalizeKenyanPhone(bad); err == nil {
			t.Fatalf("expected %q to be rejected, got %s", bad, got)
		}
	}
}

func TestMinorUnitsExactDecimal(t *testing.T) {
	cases := []struct {
		in, cur string
		want    int64
		wantErr bool
	}{
		{"300.00", "USD", 30000, false},
		{"0.01", "USD", 1, false},
		{"0.001", "USD", 0, true},
		{"500", "JPY", 500, false},
		{"3000.50", "KES", 300050, false},
	}
	for _, tc := range cases {
		got, err := MinorUnits(tc.in, tc.cur)
		if tc.wantErr && err == nil {
			t.Fatalf("expected error for %s %s", tc.in, tc.cur)
		}
		if !tc.wantErr && (err != nil || got != tc.want) {
			t.Fatalf("MinorUnits(%s,%s) = %d,%v want %d", tc.in, tc.cur, got, err, tc.want)
		}
	}
	if _, err := wholePositiveInteger("100.50", "KES"); err == nil {
		t.Fatal("expected KES fractional cents to be rejected for Daraja")
	}
	if got, err := wholePositiveInteger("1250.00", "KES"); err != nil || got != "1250" {
		t.Fatalf("wholePositiveInteger got %q %v", got, err)
	}
}

func TestMpesaSTKOAuthPushQueryAndCallback(t *testing.T) {
	var oauthCalls int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/oauth/v1/generate":
			atomic.AddInt32(&oauthCalls, 1)
			user, pass, ok := r.BasicAuth()
			if !ok || user != "ck" || pass != "cs" {
				t.Errorf("bad basic auth %v %s %s", ok, user, pass)
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"access_token": "tok-123", "expires_in": "3599"})
		case "/mpesa/stkpush/v1/processrequest":
			if r.Header.Get("Authorization") != "Bearer tok-123" {
				t.Errorf("missing bearer token")
			}
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			if body["PhoneNumber"] != "254712345678" || body["PartyA"] != "254712345678" || body["Amount"] != "1250" {
				t.Errorf("unexpected STK body: %v", body)
			}
			password, _ := base64.StdEncoding.DecodeString(body["Password"].(string))
			ts := body["Timestamp"].(string)
			if string(password) != "174379"+"passkey"+ts {
				t.Errorf("unexpected STK password encoding: %q", string(password))
			}
			_ = json.NewEncoder(w).Encode(map[string]any{
				"MerchantRequestID": "mreq-1", "CheckoutRequestID": "chk-1",
				"ResponseCode": "0", "ResponseDescription": "Success", "CustomerMessage": "Success",
			})
		case "/mpesa/stkpushquery/v1/query":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ResponseCode": "0", "ResponseDescription": "ok", "ResultCode": "0", "ResultDesc": "Success",
			})
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	client := newMpesaClient(MpesaConfig{
		BaseURL: srv.URL, ConsumerKey: "ck", ConsumerSecret: "cs",
		ShortCode: "174379", PassKey: "passkey", CallbackURL: "https://mrv.example.test/cb",
	}, srv.Client(), func() time.Time { return time.Date(2026, 12, 30, 12, 0, 0, 0, time.UTC) })

	init, err := client.STKPush(context.Background(), "0712345678", "1250", "ORDER1", "Credits")
	if err != nil || init.ProviderReference != "chk-1" || init.ProviderRefAlt != "mreq-1" {
		t.Fatalf("STKPush: %+v %v", init, err)
	}
	// Token is cached across calls.
	if _, err := client.STKQuery(context.Background(), "chk-1"); err != nil {
		t.Fatalf("STKQuery: %v", err)
	}
	if atomic.LoadInt32(&oauthCalls) != 1 {
		t.Fatalf("expected OAuth token caching (1 call), got %d", oauthCalls)
	}
	q, err := client.STKQuery(context.Background(), "chk-1")
	if err != nil || q.Status != "paid" {
		t.Fatalf("expected paid query result, got %+v %v", q, err)
	}

	// Amount sent as JSON number and phone as JSON number must parse losslessly.
	cb, err := ParseSTKCallback([]byte(`{"Body":{"stkCallback":{"MerchantRequestID":"mreq-1","CheckoutRequestID":"chk-1","ResultCode":0,"ResultDesc":"ok","CallbackMetadata":{"Item":[{"Name":"Amount","Value":1250},{"Name":"MpesaReceiptNumber","Value":"SGH12345"},{"Name":"PhoneNumber","Value":254712345678}]}}}}`))
	if err != nil {
		t.Fatal(err)
	}
	if cb.Amount != "1250" || cb.ReceiptNumber != "SGH12345" || cb.PhoneNumber != "254712345678" || cb.ResultCode != 0 {
		t.Fatalf("unexpected callback parse: %+v", cb)
	}
}

func TestMpesaB2CPaymentAndEncryptedCredential(t *testing.T) {
	priv, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der := x509.MarshalPKCS1PublicKey(&priv.PublicKey)
	// Wrap in a self-signed certificate for the realistic path.
	tmpl := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "daraja-test"}}
	certDER, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &priv.PublicKey, priv)
	if err != nil {
		t.Fatal(err)
	}
	certPEM := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: certDER})
	_ = der

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/oauth/v1/generate":
			_ = json.NewEncoder(w).Encode(map[string]any{"access_token": "tok", "expires_in": "3599"})
		case "/mpesa/b2c/v1/paymentrequest":
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			if body["CommandID"] != "BusinessPayment" || body["PartyA"] != "600000" || body["PartyB"] != "254712345678" || body["Amount"] != "500" {
				t.Errorf("unexpected B2C body: %v", body)
			}
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ConversationID": "conv-1", "OriginatorConversationID": "orig-1", "ResponseCode": "0", "ResponseDescription": "accepted",
			})
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	client := newMpesaClient(MpesaConfig{
		BaseURL: srv.URL, ConsumerKey: "ck", ConsumerSecret: "cs",
		B2CShortCode: "600000", B2CInitiatorName: "testapi", B2CInitiatorPassword: "secret-pass",
		B2CCertPEM: string(certPEM), B2CResultURL: "https://example.test/r", B2CTimeoutURL: "https://example.test/t",
	}, srv.Client(), nil)
	if !client.B2CEnabled() {
		t.Fatal("expected B2C to be enabled")
	}
	out, err := client.B2CPayment(context.Background(), "0712345678", "500", "payout")
	if err != nil || out.ProviderReference != "conv-1" || out.ProviderRefAlt != "orig-1" || out.Status != "processing" {
		t.Fatalf("B2CPayment: %+v %v", out, err)
	}
	_ = priv
}

func TestStripeCheckoutWebhookSignatureAndConnectTransfer(t *testing.T) {
	secret := "whsec_test_secret"
	fixedNow := time.Date(2026, 12, 30, 12, 0, 0, 0, time.UTC)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		user, _, ok := r.BasicAuth()
		if !ok || user != "sk_test_123" {
			t.Errorf("bad Stripe auth")
		}
		switch r.URL.Path {
		case "/v1/checkout/sessions":
			if err := r.ParseForm(); err != nil {
				t.Fatal(err)
			}
			if r.Header.Get("Idempotency-Key") != "idem-1" || r.Form.Get("line_items[0][price_data][unit_amount]") != "30000" ||
				r.Form.Get("line_items[0][price_data][currency]") != "usd" || r.Form.Get("metadata[paymentOrderId]") != "ord-1" {
				t.Errorf("unexpected Stripe form: %v", r.Form)
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"id": "cs_test_1", "url": "https://checkout.stripe.com/c/pay/cs_test_1", "payment_intent": "pi_1"})
		case "/v1/checkout/sessions/cs_test_1":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"id": "cs_test_1", "status": "complete", "payment_status": "paid",
				"payment_intent": "pi_1", "amount_total": 30000, "currency": "usd",
			})
		case "/v1/accounts":
			_ = r.ParseForm()
			if r.Form.Get("type") != "express" || r.Form.Get("metadata[userId]") != "user-9" {
				t.Errorf("bad account form: %v", r.Form)
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"id": "acct_123"})
		case "/v1/account_links":
			_ = json.NewEncoder(w).Encode(map[string]any{"url": "https://connect.stripe.com/setup/e/acct_123"})
		case "/v1/accounts/acct_123":
			_ = json.NewEncoder(w).Encode(map[string]any{"details_submitted": true, "payouts_enabled": true})
		case "/v1/transfers":
			_ = r.ParseForm()
			if r.Form.Get("amount") != "15000" || r.Form.Get("destination") != "acct_123" || r.Form.Get("currency") != "usd" {
				t.Errorf("bad transfer form: %v", r.Form)
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"id": "tr_123"})
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	stripe := newStripeClient(StripeConfig{
		BaseURL: srv.URL, SecretKey: "sk_test_123", WebhookSecret: secret,
		CheckoutSuccessURL: "https://app.example.test/ok", CheckoutCancelURL: "https://app.example.test/cancel", ConnectRefreshURL: "https://app.example.test/refresh", ConnectReturnURL: "https://app.example.test/return",
	}, srv.Client(), func() time.Time { return fixedNow })

	init, err := stripe.InitiateCheckout(context.Background(), ChargeRequest{OrderID: "ord-1", Amount: "300.00", Currency: "USD", IdempotencyKey: "idem-1"})
	if err != nil || init.CheckoutURL == "" || init.PaymentIntentID != "pi_1" {
		t.Fatalf("InitiateCheckout: %+v %v", init, err)
	}
	q, err := stripe.QueryCheckout(context.Background(), init.ProviderReference)
	if err != nil || q.Status != "paid" || q.AmountMinor != 30000 || q.Currency != "USD" {
		t.Fatalf("QueryCheckout: %+v %v", q, err)
	}

	// Build and verify a real HMAC-signed webhook payload.
	payload := []byte(`{"id":"evt_1","type":"checkout.session.completed","data":{"object":{"id":"cs_test_1","metadata":{"paymentOrderId":"ord-1"},"payment_status":"paid"}}}`)
	ts := strconvFormatInt(fixedNow.Unix())
	signed := ts + "." + string(payload)
	sig := computeHMACHex(secret, signed)
	header := "t=" + ts + ",v1=" + sig
	ev, err := stripe.VerifyWebhook(payload, header)
	if err != nil || ev.ID != "evt_1" || ev.Type != "checkout.session.completed" {
		t.Fatalf("VerifyWebhook valid failed: %+v %v", ev, err)
	}
	// Tampered body must fail signature check.
	if _, err := stripe.VerifyWebhook(append(payload[:len(payload)-1], 'X'), header); err == nil {
		t.Fatal("expected tampered payload to fail verification")
	}
	// Stale timestamp must be rejected.
	staleTs := strconvFormatInt(fixedNow.Add(-time.Hour).Unix())
	staleHeader := "t=" + staleTs + ",v1=" + computeHMACHex(secret, staleTs+"."+string(payload))
	if _, err := stripe.VerifyWebhook(payload, staleHeader); err == nil {
		t.Fatal("expected stale timestamp to be rejected")
	}

	acct, err := stripe.CreateConnectAccount(context.Background(), "user-9", "m@example.test", "US")
	if err != nil || acct != "acct_123" {
		t.Fatalf("CreateConnectAccount: %s %v", acct, err)
	}
	link, err := stripe.CreateAccountLink(context.Background(), acct, "", "")
	if err != nil || !strings.Contains(link, "connect.stripe.com") {
		t.Fatalf("CreateAccountLink: %s %v", link, err)
	}
	st, err := stripe.AccountStatus(context.Background(), acct)
	if err != nil || !st.PayoutsEnabled {
		t.Fatalf("AccountStatus: %+v %v", st, err)
	}
	tr, err := stripe.InitiateTransfer(context.Background(), PayoutRequest{WithdrawalID: "w-1", Amount: "150.00", Currency: "USD", StripeAccountID: acct, IdempotencyKey: "widem-1"})
	if err != nil || tr.ProviderReference != "tr_123" || tr.Status != "paid" {
		t.Fatalf("InitiateTransfer: %+v %v", tr, err)
	}
}

func strconvFormatInt(v int64) string { return strconv.FormatInt(v, 10) }

func computeHMACHex(secret, msg string) string {
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(msg))
	return hex.EncodeToString(mac.Sum(nil))
}
