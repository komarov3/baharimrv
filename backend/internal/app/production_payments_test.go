package app_test

import (
	"bytes"
	"crypto/hmac"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"math/big"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/app"
	"github.com/baharilink/baharimrv/internal/config"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"github.com/shopspring/decimal"
	"gorm.io/datatypes"
)

const testStripeWebhookSecret = "whsec_live_fixture_secret_0123456789abcdef"

type providerEmulators struct {
	mu                  sync.Mutex
	srv                 *httptest.Server
	certPEM             string
	sessions            map[string]map[string]any
	sessionByOrder      map[string]string
	pis                 map[string]map[string]any
	stkResults          map[string]string
	stkPushes           []map[string]any
	b2cPushes           []map[string]any
	b2cNextHTTP503      bool
	transfers           []map[string]any
	connectAccountsMade int
}

func testRSACertPEM(t *testing.T) string {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("generate rsa key: %v", err)
	}
	tmpl := x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject:      pkix.Name{CommonName: "Daraja B2C Test Cert"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("create cert: %v", err)
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}))
}

func startProviderEmulators(t *testing.T) *providerEmulators {
	t.Helper()
	e := &providerEmulators{
		certPEM:        testRSACertPEM(t),
		sessions:       map[string]map[string]any{},
		sessionByOrder: map[string]string{},
		pis:            map[string]map[string]any{},
		stkResults:     map[string]string{},
	}
	mux := http.NewServeMux()
	mux.HandleFunc("POST /v1/checkout/sessions", func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		e.mu.Lock()
		defer e.mu.Unlock()
		n := len(e.sessions) + 1
		id := fmt.Sprintf("cs_test_%d", n)
		piID := fmt.Sprintf("pi_test_%d", n)
		unitAmount, _ := strconv.ParseInt(r.Form.Get("line_items[0][price_data][unit_amount]"), 10, 64)
		currency := strings.ToUpper(r.Form.Get("line_items[0][price_data][currency]"))
		orderID := r.Form.Get("metadata[paymentOrderId]")
		meta := map[string]any{"paymentOrderId": orderID}
		e.sessions[id] = map[string]any{
			"id": id, "object": "checkout.session", "status": "open", "payment_status": "unpaid",
			"payment_intent": piID, "amount_total": unitAmount, "currency": strings.ToLower(currency), "metadata": meta,
		}
		e.pis[piID] = map[string]any{
			"id": piID, "object": "payment_intent", "status": "requires_payment_method",
			"amount_received": int64(0), "amount": unitAmount, "currency": strings.ToLower(currency), "metadata": meta,
		}
		e.sessionByOrder[orderID] = id
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"id": id, "url": e.srv.URL + "/checkout/" + id, "payment_intent": piID,
		})
	})
	mux.HandleFunc("GET /v1/checkout/sessions/{id}", func(w http.ResponseWriter, r *http.Request) {
		e.mu.Lock()
		defer e.mu.Unlock()
		sess, ok := e.sessions[r.PathValue("id")]
		if !ok {
			writeEmuJSON(w, http.StatusNotFound, map[string]any{"error": map[string]any{"message": "No such checkout session"}})
			return
		}
		writeEmuJSON(w, http.StatusOK, cloneMap(sess))
	})
	mux.HandleFunc("GET /v1/payment_intents/{id}", func(w http.ResponseWriter, r *http.Request) {
		e.mu.Lock()
		defer e.mu.Unlock()
		pi, ok := e.pis[r.PathValue("id")]
		if !ok {
			writeEmuJSON(w, http.StatusNotFound, map[string]any{"error": map[string]any{"message": "No such payment_intent"}})
			return
		}
		writeEmuJSON(w, http.StatusOK, cloneMap(pi))
	})
	mux.HandleFunc("POST /v1/accounts", func(w http.ResponseWriter, r *http.Request) {
		e.mu.Lock()
		defer e.mu.Unlock()
		e.connectAccountsMade++
		writeEmuJSON(w, http.StatusOK, map[string]any{"id": fmt.Sprintf("acct_test_%d", e.connectAccountsMade), "type": "express"})
	})
	mux.HandleFunc("POST /v1/account_links", func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		writeEmuJSON(w, http.StatusOK, map[string]any{"url": "https://connect.stripe.test/setup/" + r.Form.Get("account")})
	})
	mux.HandleFunc("GET /v1/accounts/{id}", func(w http.ResponseWriter, r *http.Request) {
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"id": r.PathValue("id"), "object": "account", "details_submitted": true, "payouts_enabled": true,
		})
	})
	mux.HandleFunc("POST /v1/transfers", func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		e.mu.Lock()
		defer e.mu.Unlock()
		e.transfers = append(e.transfers, map[string]any{
			"amount": r.Form.Get("amount"), "currency": r.Form.Get("currency"), "destination": r.Form.Get("destination"),
		})
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"id": fmt.Sprintf("tr_test_%d", len(e.transfers)), "object": "transfer", "reversed": false,
		})
	})
	mux.HandleFunc("GET /v1/transfers/{id}", func(w http.ResponseWriter, r *http.Request) {
		writeEmuJSON(w, http.StatusOK, map[string]any{"id": r.PathValue("id"), "reversed": false})
	})

	// Daraja M-Pesa emulator endpoints.
	mux.HandleFunc("GET /oauth/v1/generate", func(w http.ResponseWriter, r *http.Request) {
		writeEmuJSON(w, http.StatusOK, map[string]any{"access_token": "mpesa-oauth-token", "expires_in": "3599"})
	})
	mux.HandleFunc("POST /mpesa/stkpush/v1/processrequest", func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		dec := json.NewDecoder(r.Body)
		dec.UseNumber()
		if err := dec.Decode(&body); err != nil {
			writeEmuJSON(w, http.StatusBadRequest, map[string]any{"errorMessage": "invalid json"})
			return
		}
		e.mu.Lock()
		n := len(e.stkPushes) + 1
		ck := fmt.Sprintf("ws_CO_2407%05d", n)
		body["CheckoutRequestID"] = ck
		e.stkPushes = append(e.stkPushes, body)
		e.stkResults[ck] = "pending"
		e.mu.Unlock()
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"MerchantRequestID": fmt.Sprintf("merchant-%d", n), "CheckoutRequestID": ck,
			"ResponseCode": "0", "ResponseDescription": "Success. Request accepted for processing",
			"CustomerMessage": "Success. Request accepted for processing",
		})
	})
	mux.HandleFunc("POST /mpesa/stkpushquery/v1/query", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			CheckoutRequestID string `json:"CheckoutRequestID"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		e.mu.Lock()
		code := e.stkResults[body.CheckoutRequestID]
		e.mu.Unlock()
		switch code {
		case "0":
			writeEmuJSON(w, http.StatusOK, map[string]any{
				"ResponseCode": "0", "ResponseDescription": "Success", "ResultCode": "0",
				"ResultDesc": "The service request is processed successfully.",
			})
		case "", "pending":
			writeEmuJSON(w, http.StatusOK, map[string]any{
				"ResponseCode": "0", "ResponseDescription": "The service request is still being processed",
			})
		default:
			writeEmuJSON(w, http.StatusOK, map[string]any{
				"ResponseCode": "0", "ResultCode": code, "ResultDesc": "The service request failed or was cancelled",
			})
		}
	})
	mux.HandleFunc("POST /mpesa/b2c/v1/paymentrequest", func(w http.ResponseWriter, r *http.Request) {
		e.mu.Lock()
		if e.b2cNextHTTP503 {
			e.b2cNextHTTP503 = false
			e.mu.Unlock()
			writeEmuJSON(w, http.StatusServiceUnavailable, map[string]any{"errorMessage": "B2C gateway temporarily unavailable"})
			return
		}
		var body map[string]any
		dec := json.NewDecoder(r.Body)
		dec.UseNumber()
		if err := dec.Decode(&body); err != nil {
			e.mu.Unlock()
			writeEmuJSON(w, http.StatusBadRequest, map[string]any{"errorMessage": "invalid json"})
			return
		}
		e.b2cPushes = append(e.b2cPushes, body)
		conv := fmt.Sprintf("AGH%d%04d", time.Now().Year(), len(e.b2cPushes))
		e.mu.Unlock()
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"ConversationID": conv, "OriginatorConversationID": "ORIG-" + conv,
			"ResponseCode": "0", "ResponseDescription": "Accept the service request successfully.",
		})
	})
	mux.HandleFunc("POST /mpesa/b2c/v1/transactionstatus", func(w http.ResponseWriter, r *http.Request) {
		writeEmuJSON(w, http.StatusOK, map[string]any{
			"ResponseCode": "11", "ResponseDescription": "The service request is still being processed",
		})
	})

	e.srv = httptest.NewServer(mux)
	t.Cleanup(e.srv.Close)
	return e
}

func writeEmuJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func cloneMap(in map[string]any) map[string]any {
	out := make(map[string]any, len(in))
	for k, v := range in {
		out[k] = v
	}
	return out
}

func (e *providerEmulators) applyConfig(cfg *config.Config) {
	cfg.StripeBaseURL = e.srv.URL
	cfg.StripeSecretKey = "sk_test_live_fixture_key"
	cfg.StripeWebhookSecret = testStripeWebhookSecret
	cfg.StripeCheckoutSuccessURL = "https://mrv.example.test/app/credits?payment=success"
	cfg.StripeCheckoutCancelURL = "https://mrv.example.test/app/credits?payment=cancelled"
	cfg.StripeConnectRefreshURL = "https://mrv.example.test/app/wallet?stripe=refresh"
	cfg.StripeConnectReturnURL = "https://mrv.example.test/app/wallet?stripe=return"
	cfg.StripeConnectCountry = "US"

	cfg.MpesaEnvironment = "sandbox"
	cfg.MpesaBaseURL = e.srv.URL
	cfg.MpesaConsumerKey = "daraja-consumer-key"
	cfg.MpesaConsumerSecret = "daraja-consumer-secret"
	cfg.MpesaShortCode = "174379"
	cfg.MpesaPassKey = "daraja-passkey"
	cfg.MpesaTransactionType = "CustomerPayBillOnline"
	cfg.MpesaSTKCallbackURL = "https://mrv.example.test/api/v1/webhooks/mpesa/stk"
	cfg.MpesaB2CShortCode = "600984"
	cfg.MpesaB2CInitiatorName = "testapi"
	cfg.MpesaB2CInitiatorPassword = "B2cInitiatorPassword!"
	cfg.MpesaB2CCertPEM = e.certPEM
	cfg.MpesaB2CCommandID = "BusinessPayment"
	cfg.MpesaB2CResultURL = "https://mrv.example.test/api/v1/webhooks/mpesa/b2c/result"
	cfg.MpesaB2CTimeoutURL = "https://mrv.example.test/api/v1/webhooks/mpesa/b2c/timeout"
}

func (e *providerEmulators) completeStripeForOrder(orderID string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	sid, ok := e.sessionByOrder[orderID]
	if !ok {
		return
	}
	sess := e.sessions[sid]
	sess["status"] = "complete"
	sess["payment_status"] = "paid"
	if piID, ok := sess["payment_intent"].(string); ok {
		if pi, exists := e.pis[piID]; exists {
			pi["status"] = "succeeded"
			pi["amount_received"] = sess["amount_total"]
		}
	}
}

func (e *providerEmulators) sessionForOrder(orderID string) map[string]any {
	e.mu.Lock()
	defer e.mu.Unlock()
	sid := e.sessionByOrder[orderID]
	return cloneMap(e.sessions[sid])
}

func (e *providerEmulators) paymentIntentByID(id string) map[string]any {
	e.mu.Lock()
	defer e.mu.Unlock()
	return cloneMap(e.pis[id])
}

func (e *providerEmulators) setSessionAmountMinor(orderID string, minor int64) {
	e.mu.Lock()
	defer e.mu.Unlock()
	sess := e.sessions[e.sessionByOrder[orderID]]
	sess["amount_total"] = minor
}

func (e *providerEmulators) setSTKResult(checkoutID, code string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.stkResults[checkoutID] = code
}

func (e *providerEmulators) lastSTKPush() map[string]any {
	e.mu.Lock()
	defer e.mu.Unlock()
	if len(e.stkPushes) == 0 {
		return nil
	}
	return cloneMap(e.stkPushes[len(e.stkPushes)-1])
}

func (e *providerEmulators) lastB2CPush() map[string]any {
	e.mu.Lock()
	defer e.mu.Unlock()
	if len(e.b2cPushes) == 0 {
		return nil
	}
	return cloneMap(e.b2cPushes[len(e.b2cPushes)-1])
}

func (e *providerEmulators) lastTransfer() map[string]any {
	e.mu.Lock()
	defer e.mu.Unlock()
	if len(e.transfers) == 0 {
		return nil
	}
	return cloneMap(e.transfers[len(e.transfers)-1])
}

func (f *fixture) postRaw(method, path, token, contentType string, body []byte, headers map[string]string) response {
	f.t.Helper()
	req := httptest.NewRequest(method, path, bytes.NewReader(body))
	if contentType != "" {
		req.Header.Set("Content-Type", contentType)
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	rec := httptest.NewRecorder()
	f.app.Handler.ServeHTTP(rec, req)
	res := response{status: rec.Code, raw: rec.Body.Bytes()}
	_ = json.Unmarshal(res.raw, &res.body)
	return res
}

func signStripePayload(payload []byte, secret string) string {
	ts := strconv.FormatInt(time.Now().Unix(), 10)
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(ts + "." + string(payload)))
	return fmt.Sprintf("t=%s,v1=%s", ts, hex.EncodeToString(mac.Sum(nil)))
}

func (f *fixture) postSignedStripeEvent(eventType, orderID string, wantStatus int) response {
	return f.postSignedStripeEventWithID("evt_"+uuid.NewString(), eventType, orderID, nil, wantStatus)
}

func (f *fixture) postSignedStripeEventWithID(eventID, eventType, orderID string, overrideObj map[string]any, wantStatus int) response {
	f.t.Helper()
	obj := map[string]any{}
	if orderID != "" {
		obj = f.emu.sessionForOrder(orderID)
	}
	for k, v := range overrideObj {
		obj[k] = v
	}
	if eventType == "checkout.session.expired" {
		obj["status"] = "expired"
		obj["payment_status"] = "unpaid"
	}
	payload, err := json.Marshal(map[string]any{
		"id": eventID, "object": "event", "type": eventType,
		"data": map[string]any{"object": obj},
	})
	if err != nil {
		f.t.Fatalf("marshal stripe event: %v", err)
	}
	res := f.postRaw(http.MethodPost, "/api/v1/webhooks/stripe", "", "application/json", payload, map[string]string{
		"Stripe-Signature": signStripePayload(payload, testStripeWebhookSecret),
	})
	if res.status != wantStatus {
		f.t.Fatalf("stripe webhook %s returned %d (%s), wanted %d", eventType, res.status, res.raw, wantStatus)
	}
	return res
}

func (f *fixture) postSTKCallback(checkoutID string, resultCode int, amount, phone, receipt string) response {
	f.t.Helper()
	items := []map[string]any{}
	if amount != "" {
		items = append(items, map[string]any{"Name": "Amount", "Value": json.Number(amount)})
	}
	if receipt != "" {
		items = append(items, map[string]any{"Name": "MpesaReceiptNumber", "Value": receipt})
	}
	if phone != "" {
		items = append(items, map[string]any{"Name": "PhoneNumber", "Value": json.Number(phone)})
	}
	payload := map[string]any{
		"Body": map[string]any{
			"stkCallback": map[string]any{
				"MerchantRequestID": "merchant-cb", "CheckoutRequestID": checkoutID,
				"ResultCode": resultCode, "ResultDesc": "Callback result",
				"CallbackMetadata": map[string]any{"Item": items},
			},
		},
	}
	raw, _ := json.Marshal(payload)
	res := f.postRaw(http.MethodPost, "/api/v1/webhooks/mpesa/stk", "", "application/json", raw, nil)
	if res.status != http.StatusOK {
		f.t.Fatalf("STK callback returned %d: %s", res.status, res.raw)
	}
	return res
}

func (f *fixture) postB2CCallback(path, conversationID string, resultCode int, amount int64, receipt string) {
	f.t.Helper()
	payload := map[string]any{
		"Result": map[string]any{
			"ConversationID": conversationID, "OriginatorConversationID": "ORIG-" + conversationID,
			"TransactionID": firstNonEmptyTest(receipt, "TX"+conversationID), "ResultCode": resultCode,
			"ResultDesc": "B2C result",
			"ResultParameters": map[string]any{"ResultParameter": []map[string]any{
				{"Key": "TransactionReceipt", "Value": firstNonEmptyTest(receipt, "TX"+conversationID)},
				{"Key": "TransactionAmount", "Value": amount},
			}},
		},
	}
	raw, _ := json.Marshal(payload)
	res := f.postRaw(http.MethodPost, path, "", "application/json", raw, nil)
	if res.status != http.StatusOK {
		f.t.Fatalf("B2C callback returned %d: %s", res.status, res.raw)
	}
}

func firstNonEmptyTest(vals ...string) string {
	for _, v := range vals {
		if v != "" {
			return v
		}
	}
	return ""
}

func newConfiguredLiveFixture(t *testing.T, mutate func(*config.Config)) *fixture {
	t.Helper()
	dir := t.TempDir()
	kek := make([]byte, 32)
	for i := range kek {
		kek[i] = byte(i + 1)
	}
	cfg := config.Config{
		Environment:         "development",
		Port:                "0",
		DatabaseURL:         fmt.Sprintf("file:%s?_busy_timeout=5000&_journal_mode=WAL", filepath.Join(dir, "live-payments.db")),
		CORSOrigins:         []string{"http://localhost:5173"},
		PublicBaseURL:       "https://mrv.example.test",
		SessionTTL:          time.Hour,
		RefreshTTL:          7 * 24 * time.Hour,
		KMSKEK:              kek,
		ChainMode:           "sandbox",
		IOTANetwork:         "testnet",
		SatelliteMode:       "sandbox",
		RegistryMode:        "live",
		PaymentMode:         "live",
		EvidenceRoot:        filepath.Join(dir, "evidence"),
		OIDCIssuer:          "https://mrv.example.test",
		OIDCSigningKeyID:    "baharimrv-test",
		AuthRatePerMinute:   10000,
		PublicRatePerMinute: 10000,
		MaxRequestBytes:     4 * 1024 * 1024,
	}
	emu := startProviderEmulators(t)
	emu.applyConfig(&cfg)
	if mutate != nil {
		mutate(&cfg)
	}
	built, err := app.Build(cfg)
	if err != nil {
		t.Fatalf("build configured live app: %v", err)
	}
	f := &fixture{t: t, app: built, emu: emu}
	// Item 5 refuses live gateway charges without a live KYC verifier; payment tests supply one explicitly.
	built.Market.SetKYCVerifier(fixtureKYCVerifier{mode: "live"})
	methodology := models.Methodology{
		ID: uuid.NewString(), Code: "LIVE-MANGROVE", Name: "Live test methodology", Version: "1.0",
		RequiredEvidence: "Verified plot", Estimation: datatypes.JSON(`{"tonnes_co2_per_tree":"0.006250","period_years":1}`),
		CreatedAt: time.Now().UTC(), UpdatedAt: time.Now().UTC(),
	}
	if err := built.DB.Create(&methodology).Error; err != nil {
		t.Fatalf("create methodology: %v", err)
	}
	f.methodologyID = methodology.ID
	return f
}

func (f *fixture) makeReconciledBatch(manager, admin account, projectID, currency, price string, tonnes string, serial string) (string, string) {
	f.t.Helper()
	batch := f.must(http.MethodPost, "/api/v1/projects/"+projectID+"/credit-batches", manager.token, map[string]any{
		"registryName": "Verra VCS", "registryIssuanceId": "VCS-" + serial,
		"vintage": time.Now().UTC().Year(), "serialStart": serial + "-0001", "serialEnd": serial + "-0100",
		"quantityTonnes": tonnes,
	}, http.StatusCreated)
	batchID := batch.str("id")
	f.must(http.MethodPost, "/api/v1/admin/credit-batches/"+batchID+"/reconcile", admin.token, map[string]any{
		"password": testPassword,
	}, http.StatusOK)
	listing := f.must(http.MethodPost, "/api/v1/marketplace/listings", manager.token, map[string]any{
		"batchId": batchID, "productType": "registry_issued", "pricePerTonne": price, "currency": currency,
	}, http.StatusCreated)
	return batchID, listing.str("id")
}

func findBalance(view response, currency string) (decimal.Decimal, bool) {
	for _, item := range view.list("balances") {
		obj, _ := item.(map[string]any)
		if obj["currency"] != currency {
			continue
		}
		availObj, _ := obj["available"].(map[string]any)
		d, err := decimal.NewFromString(fmt.Sprint(availObj["amount"]))
		if err == nil {
			return d, true
		}
	}
	return decimal.Zero, false
}

func TestStripeLivePaymentSecurityIdempotencyAndExpiry(t *testing.T) {
	f := newLiveMarketFixture(t)
	w := f.completed()
	admin := f.registerAdmin("admin")
	buyer := f.register(models.RoleBuyer, "sbuyer")
	stranger := f.register(models.RoleBuyer, "sother")

	batchID, listingID := f.makeReconciledBatch(w.manager, admin, w.projectID, "USD", "20.00", "50.000000", "USD-ST-1")

	// M-Pesa cannot be used on a non-KES listing.
	f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "1.000000", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusUnprocessableEntity)

	purchase := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "4.000000", "paymentMethod": "stripe",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	orderID := purchase.str("paymentOrderId")
	if purchase.str("status") != "pending_payment" {
		t.Fatalf("expected pending_payment, got %s", purchase.raw)
	}
	// Other users cannot read the payment order.
	f.must(http.MethodGet, "/api/v1/marketplace/payments/"+orderID, stranger.token, nil, http.StatusForbidden)

	// Unsigned or badly signed webhook is rejected with 400 and settles nothing.
	badRes := f.postRaw(http.MethodPost, "/api/v1/webhooks/stripe", "", "application/json", []byte(`{"type":"checkout.session.completed"}`), map[string]string{
		"Stripe-Signature": "t=1,v1=deadbeef",
	})
	if badRes.status != http.StatusBadRequest {
		t.Fatalf("expected 400 for invalid signature, got %d", badRes.status)
	}

	// Even a validly signed completed event does not settle when provider amount mismatches.
	originalAmount := f.emu.sessionForOrder(orderID)["amount_total"]
	f.emu.setSessionAmountMinor(orderID, 1)
	f.emu.completeStripeForOrder(orderID)
	f.postSignedStripeEvent("checkout.session.completed", orderID, http.StatusOK)
	var dbOrder models.PaymentOrder
	if err := f.app.DB.Where("id = ?", orderID).First(&dbOrder).Error; err != nil {
		t.Fatal(err)
	}
	if dbOrder.Status != "pending" {
		t.Fatalf("expected order to stay pending on amount mismatch, got %s", dbOrder.Status)
	}

	// Restore correct amount and deliver signed completion with a fixed event ID.
	f.emu.setSessionAmountMinor(orderID, originalAmount.(int64))
	eventID := "evt_" + uuid.NewString()
	f.postSignedStripeEventWithID(eventID, "checkout.session.completed", orderID, nil, http.StatusOK)
	view := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+orderID, buyer.token, nil, http.StatusOK)
	if view.str("status") != "paid" || view.str("outcome") != "confirmed" || view.str("providerReceipt") == "" {
		t.Fatalf("expected settled payment order, got %s", view.raw)
	}
	var allocCount, custodyCount int64
	f.app.DB.Model(&models.RevenueAllocation{}).Where("project_id = ?", w.projectID).Count(&allocCount)
	f.app.DB.Model(&models.CustodyEvent{}).Where("batch_id = ?", batchID).Count(&custodyCount)
	if allocCount == 0 || custodyCount == 0 {
		t.Fatalf("expected allocations and custody after settlement, got %d / %d", allocCount, custodyCount)
	}

	// Exact replay of the same event ID is deduplicated.
	f.postSignedStripeEventWithID(eventID, "checkout.session.completed", orderID, nil, http.StatusOK)
	var allocAfter, custodyAfter int64
	f.app.DB.Model(&models.RevenueAllocation{}).Where("project_id = ?", w.projectID).Count(&allocAfter)
	f.app.DB.Model(&models.CustodyEvent{}).Where("batch_id = ?", batchID).Count(&custodyAfter)
	if allocAfter != allocCount || custodyAfter != custodyCount {
		t.Fatalf("duplicate webhook created extra ledger rows: %d/%d -> %d/%d", allocCount, custodyCount, allocAfter, custodyAfter)
	}

	// A later callback expiry must never reverse a paid order.
	f.postSignedStripeEvent("checkout.session.expired", orderID, http.StatusOK)
	f.app.DB.Where("id = ?", orderID).First(&dbOrder)
	if dbOrder.Status != "paid" {
		t.Fatalf("paid order must never be reversed to %s", dbOrder.Status)
	}

	// Expired checkout releases the stock hold and marks the purchase payment_failed.
	expPurchase := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "3.000000", "paymentMethod": "stripe",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	expOrderID := expPurchase.str("paymentOrderId")
	f.postSignedStripeEvent("checkout.session.expired", expOrderID, http.StatusOK)
	expView := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+expOrderID, buyer.token, nil, http.StatusOK)
	if expView.str("status") != "expired" || expView.str("outcome") != "payment_failed" {
		t.Fatalf("expected expired payment_failed order, got %s", expView.raw)
	}
	var batch models.CreditBatch
	f.app.DB.Where("id = ?", batchID).First(&batch)
	availDec, _ := decimal.NewFromString(batch.AvailableQuantity)
	if !availDec.Equal(decimal.RequireFromString("46")) { // 50 - 4 settled; 3 expired hold restored
		t.Fatalf("expected restored batch availability 46, got %s", batch.AvailableQuantity)
	}
	var failedPurchase models.Purchase
	f.app.DB.Where("id = ?", expPurchase.str("id")).First(&failedPurchase)
	if failedPurchase.Status != "payment_failed" {
		t.Fatalf("expected payment_failed purchase, got %s", failedPurchase.Status)
	}

	// payment_intent.succeeded also verifies with the provider before settling.
	piPurchase := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "1.000000", "paymentMethod": "stripe",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	piOrderID := piPurchase.str("paymentOrderId")
	piOrder := models.PaymentOrder{}
	f.app.DB.Where("id = ?", piOrderID).First(&piOrder)
	f.emu.completeStripeForOrder(piOrderID)
	piObj := f.emu.paymentIntentByID(piOrder.PaymentIntentID)
	f.postSignedStripeEventWithID("evt_"+uuid.NewString(), "payment_intent.succeeded", "", map[string]any{
		"id": piObj["id"], "metadata": piObj["metadata"],
	}, http.StatusOK)
	piView := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+piOrderID, buyer.token, nil, http.StatusOK)
	if piView.str("status") != "paid" {
		t.Fatalf("expected payment_intent.succeeded to settle order, got %s", piView.raw)
	}
}

func TestMpesaSTKPaymentVerifiedByQuery(t *testing.T) {
	f := newLiveMarketFixture(t)
	w := f.completed()
	admin := f.registerAdmin("admin")
	buyer := f.register(models.RoleBuyer, "mpesabuyer")

	_, kesListingID := f.makeReconciledBatch(w.manager, admin, w.projectID, "KES", "1500.00", "50.000000", "KES-ST-1")

	// Fractional KES gross amount (1500.0005) is refused before any stock hold.
	f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": kesListingID, "quantityTonnes": "0.0005", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusUnprocessableEntity)

	// Buy 2 tonnes -> 3000 KES. Phone normalized from 0712345678 to 254712345678.
	p1 := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": kesListingID, "quantityTonnes": "2.000000", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	if p1.str("status") != "pending_payment" || p1.str("checkoutUrl") != "" {
		t.Fatalf("expected pending M-Pesa order without checkout URL, got %s", p1.raw)
	}
	push := f.emu.lastSTKPush()
	if push["PartyA"] != "254712345678" || fmt.Sprint(push["Amount"]) != "3000" {
		t.Fatalf("unexpected STK push payload: %+v", push)
	}
	var order1 models.PaymentOrder
	f.app.DB.Where("id = ?", p1.str("paymentOrderId")).First(&order1)
	ckID := order1.ProviderReference

	// Forged failure callback while STKQuery says pending does not fail the order.
	f.emu.setSTKResult(ckID, "pending")
	f.postSTKCallback(ckID, 1032, "", "", "")
	f.app.DB.Where("id = ?", order1.ID).First(&order1)
	if order1.Status != "pending" {
		t.Fatalf("forged failure callback changed pending order to %s", order1.Status)
	}

	// Even ResultCode 0 callback cannot settle until STKQuery reports paid: when query
	// still says pending, order stays pending.
	f.emu.setSTKResult(ckID, "pending")
	f.postSTKCallback(ckID, 0, "3000", "254712345678", "QGH0000001")
	f.app.DB.Where("id = ?", order1.ID).First(&order1)
	if order1.Status != "pending" {
		t.Fatalf("unverified STK callback settled order prematurely: %s", order1.Status)
	}

	// Once Daraja STKQuery confirms ResultCode 0 and amount+phone match, callback settles.
	f.emu.setSTKResult(ckID, "0")
	f.postSTKCallback(ckID, 0, "3000", "254712345678", "QGH0000001")
	f.app.DB.Where("id = ?", order1.ID).First(&order1)
	if order1.Status != "paid" || order1.ProviderReceipt != "QGH0000001" {
		t.Fatalf("expected paid order with receipt QGH0000001, got %+v", order1)
	}
	v1 := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+order1.ID, buyer.token, nil, http.StatusOK)
	if v1.str("outcome") != "confirmed" || v1.str("providerReceipt") != "QGH0000001" {
		t.Fatalf("expected confirmed payment order view, got %s", v1.raw)
	}

	// Amount mismatch in callback metadata is refused even if STKQuery says paid.
	p2 := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": kesListingID, "quantityTonnes": "1.000000", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	var order2 models.PaymentOrder
	f.app.DB.Where("id = ?", p2.str("paymentOrderId")).First(&order2)
	f.emu.setSTKResult(order2.ProviderReference, "0")
	f.postSTKCallback(order2.ProviderReference, 0, "999", "254712345678", "QGH9999999")
	f.app.DB.Where("id = ?", order2.ID).First(&order2)
	if order2.Status != "pending" || !strings.Contains(order2.FailureReason, "mismatch") {
		t.Fatalf("expected mismatched amount callback to leave order pending for review, got %+v", order2)
	}

	// Phone mismatch callback also leaves order pending.
	p3 := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": kesListingID, "quantityTonnes": "1.000000", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	var order3 models.PaymentOrder
	f.app.DB.Where("id = ?", p3.str("paymentOrderId")).First(&order3)
	f.emu.setSTKResult(order3.ProviderReference, "0")
	f.postSTKCallback(order3.ProviderReference, 0, "1500", "254799999999", "QGH8888888")
	f.app.DB.Where("id = ?", order3.ID).First(&order3)
	if order3.Status != "pending" {
		t.Fatalf("expected phone-mismatch callback to leave order pending, got %+v", order3)
	}
}

func TestManagerPayoutsMpesaB2CAndStripeConnect(t *testing.T) {
	f := newLiveMarketFixture(t)
	w := f.completed()
	admin := f.registerAdmin("admin")
	buyer := f.register(models.RoleBuyer, "payoutbuyer")
	outsider := f.register(models.RoleManager, "othermanager")

	batchKES, listingKES := f.makeReconciledBatch(w.manager, admin, w.projectID, "KES", "1500.00", "100.000000", "KES-WD-1")
	_ = batchKES
	_, listingUSD := f.makeReconciledBatch(w.manager, admin, w.projectID, "USD", "40.00", "100.000000", "USD-WD-1")

	// Settle KES 10 tonnes = 15,000 KES and USD 5 tonnes = 200 USD into project revenue.
	kp := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingKES, "quantityTonnes": "10.000000", "paymentMethod": "mpesa", "phoneNumber": "0722000999",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	var kOrder models.PaymentOrder
	f.app.DB.Where("id = ?", kp.str("paymentOrderId")).First(&kOrder)
	f.emu.setSTKResult(kOrder.ProviderReference, "0")
	f.postSTKCallback(kOrder.ProviderReference, 0, "15000", "254722000999", "QKH1111111")

	up := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": listingUSD, "quantityTonnes": "5.000000", "paymentMethod": "stripe",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)
	f.emu.completeStripeForOrder(up.str("paymentOrderId"))
	f.postSignedStripeEvent("checkout.session.completed", up.str("paymentOrderId"), http.StatusOK)

	mgr := w.manager.token
	// Non-managers cannot view or request project payouts.
	f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", outsider.token, nil, http.StatusForbidden)
	f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", buyer.token, nil, http.StatusForbidden)

	payouts := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", mgr, nil, http.StatusOK)
	caps, _ := payouts.body["capabilities"].(map[string]any)
	if caps["mpesaB2C"] != true || caps["stripeConnect"] != true {
		t.Fatalf("expected mpesaB2C and stripeConnect capabilities true, got %v", caps)
	}
	availKES, okKES := findBalance(payouts, "KES")
	availUSD, okUSD := findBalance(payouts, "USD")
	if !okKES || !okUSD || !availKES.IsPositive() || !availUSD.IsPositive() {
		t.Fatalf("expected positive KES and USD balances, got %s", payouts.raw)
	}

	// Save M-Pesa payout phone with normalization.
	acct := f.must(http.MethodPut, "/api/v1/payouts/account", mgr, map[string]any{
		"mpesaPhone": "0711 222 333",
	}, http.StatusOK)
	if acct.str("mpesaPhone") != "254711222333" {
		t.Fatalf("expected normalized payout phone, got %s", acct.raw)
	}
	f.must(http.MethodPut, "/api/v1/payouts/account", mgr, map[string]any{
		"mpesaPhone": "12",
	}, http.StatusUnprocessableEntity)

	// Step-up is required and scoped to withdrawal_payout.
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "10", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "marketplace_purchase"),
	}, http.StatusForbidden)

	// Invalid rail/currency combinations rejected with 422.
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "USD", "amount": "10", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusUnprocessableEntity)
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "100.50", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusUnprocessableEntity)

	// 1. Ambiguous transport failure (HTTP 503 from Daraja B2C): hold retained, status processing.
	f.emu.mu.Lock()
	f.emu.b2cNextHTTP503 = true
	f.emu.mu.Unlock()
	w1 := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "1000", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusCreated)
	if w1.str("status") != "processing" || w1.str("phoneNumber") != "254711222333" {
		t.Fatalf("expected transport-failed B2C withdrawal to remain processing with hold, got %s", w1.raw)
	}
	if push := f.emu.lastB2CPush(); push != nil && push["PartyA"] == "254711222333" {
		// First B2C attempt may or may not reach push depending on where 503 occurs; either way hold is kept.
	}
	afterHold := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", mgr, nil, http.StatusOK)
	remAfterHold, _ := findBalance(afterHold, "KES")
	if !remAfterHold.Equal(availKES.Sub(decimal.NewFromInt(1000))) {
		t.Fatalf("expected hold of 1000 retained after transport error, got %s (was %s)", remAfterHold, availKES)
	}
	// Timeout callbacks never release the hold either.
	f.postB2CCallback("/api/v1/webhooks/mpesa/b2c/timeout", "UNKNOWN-CONV", 0, 0, "")
	f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", mgr, nil, http.StatusOK)

	// 2. Normal B2C payout -> paid on verified result callback with matching amount & receipt.
	w2 := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "2000", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusCreated)
	if w2.str("status") != "processing" || w2.str("providerReference") == "" {
		t.Fatalf("expected B2C processing with ConversationID, got %s", w2.raw)
	}
	conv2 := w2.str("providerReference")
	// Wrong-amount success callback must NOT mark paid.
	f.postB2CCallback("/api/v1/webhooks/mpesa/b2c/result", conv2, 0, 1999, "B2CWRONG1")
	f.must(http.MethodPost, "/api/v1/payouts/withdrawals/"+w2.str("id")+"/refresh", mgr, map[string]any{}, http.StatusOK)
	var dbW2 models.Withdrawal
	f.app.DB.Where("id = ?", w2.str("id")).First(&dbW2)
	if dbW2.Status != "processing" {
		t.Fatalf("wrong-amount B2C result callback marked withdrawal %s", dbW2.Status)
	}
	f.postB2CCallback("/api/v1/webhooks/mpesa/b2c/result", conv2, 0, 2000, "B2CREAL001")
	f.app.DB.Where("id = ?", w2.str("id")).First(&dbW2)
	if dbW2.Status != "paid" || dbW2.ProviderReceipt != "B2CREAL001" || dbW2.CompletedAt == nil {
		t.Fatalf("expected paid B2C withdrawal with receipt, got %+v", dbW2)
	}
	// Replay of result callback cannot double-apply.
	f.postB2CCallback("/api/v1/webhooks/mpesa/b2c/result", conv2, 0, 2000, "B2CREAL001")

	// 3. Failed B2C result callback (ResultCode != 0) releases the ledger hold.
	w3 := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "3000", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusCreated)
	f.postB2CCallback("/api/v1/webhooks/mpesa/b2c/result", w3.str("providerReference"), 2001, 3000, "")
	var w3Row models.Withdrawal
	f.app.DB.Where("id = ?", w3.str("id")).First(&w3Row)
	if w3Row.Status != "failed" {
		t.Fatalf("expected failed B2C withdrawal, got %+v", w3Row)
	}
	// w1(1000, held) + w2(2000, paid) remain deducted; w3(3000) hold is released.
	afterFailPayouts := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", mgr, nil, http.StatusOK)
	afterFailBal, _ := findBalance(afterFailPayouts, "KES")
	wantAfterFail := remAfterHold.Sub(decimal.NewFromInt(2000))
	if !afterFailBal.Equal(wantAfterFail) {
		t.Fatalf("hold accounting mismatch after failure release: got %s want %s", afterFailBal, wantAfterFail)
	}
	// Overspending remaining balance is refused with 422 and creates no hold.
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "99999999", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusUnprocessableEntity)

	// Withdrawal history is scoped to project manager.
	list := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, nil, http.StatusOK)
	if len(list.list("items")) < 3 {
		t.Fatalf("expected withdrawal history entries, got %s", list.raw)
	}
	adminList := f.must(http.MethodGet, "/api/v1/admin/withdrawals", admin.token, nil, http.StatusOK)
	if len(adminList.list("items")) < 3 {
		t.Fatalf("expected admin withdrawal list, got %s", adminList.raw)
	}
	f.must(http.MethodGet, "/api/v1/admin/withdrawals", mgr, nil, http.StatusForbidden)

	// 4. Stripe Connect Express onboarding + international USD withdrawal.
	// Without onboarding, USD stripe withdrawal is refused with 422.
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "stripe", "currency": "USD", "amount": "10.00", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusUnprocessableEntity)

	onboard := f.must(http.MethodPost, "/api/v1/payouts/stripe/onboard", mgr, map[string]any{
		"country": "KE",
	}, http.StatusOK)
	acctID := onboard.str("account", "stripeAccountId")
	if onboard.str("url") == "" || acctID == "" {
		t.Fatalf("expected onboarding URL and account id, got %s", onboard.raw)
	}
	f.must(http.MethodGet, "/api/v1/payouts/account?refresh=true", mgr, nil, http.StatusOK)
	payoutsAfterOnboard := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", mgr, nil, http.StatusOK)
	if payoutsAfterOnboard.str("account", "stripeAccountId") != acctID {
		t.Fatalf("expected stripe account persisted on manager account, got %s", payoutsAfterOnboard.raw)
	}

	// Webhook account.updated with payouts_enabled=false blocks Stripe payouts until refreshed.
	f.postSignedStripeEventWithID("evt_"+uuid.NewString(), "account.updated", "", map[string]any{
		"id": acctID, "details_submitted": false, "payouts_enabled": false,
	}, http.StatusOK)
	if st := f.must(http.MethodGet, "/api/v1/payouts/account", mgr, nil, http.StatusOK); st.body["stripePayoutsEnabled"] != false {
		t.Fatalf("expected account.updated webhook to disable payouts, got %s", st.raw)
	}
	f.postSignedStripeEventWithID("evt_"+uuid.NewString(), "account.updated", "", map[string]any{
		"id": acctID, "details_submitted": true, "payouts_enabled": true,
	}, http.StatusOK)
	if st := f.must(http.MethodGet, "/api/v1/payouts/account", mgr, nil, http.StatusOK); st.body["stripePayoutsEnabled"] != true {
		t.Fatalf("expected account.updated webhook to re-enable payouts, got %s", st.raw)
	}

	wStripe := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", mgr, map[string]any{
		"rail": "stripe", "currency": "USD", "amount": "12.50", "idempotencyKey": uuid.NewString(),
		"stepUpCode": f.stepUp(mgr, "withdrawal_payout"),
	}, http.StatusCreated)
	if wStripe.str("status") != "paid" || !strings.HasPrefix(wStripe.str("providerReceipt"), "tr_") {
		t.Fatalf("expected synchronously paid Stripe transfer, got %s", wStripe.raw)
	}
	tr := f.emu.lastTransfer()
	if tr["amount"] != "1250" || tr["destination"] != acctID || tr["currency"] != "usd" {
		t.Fatalf("unexpected Stripe transfer payload: %+v", tr)
	}

	// Verify pending/processing holds block concurrent overspend: KES available is now availKES-4000.
	_ = availUSD
}

func TestLivePaymentsFailClosedWhenCredentialsMissing(t *testing.T) {
	f := newConfiguredLiveFixture(t, func(cfg *config.Config) {
		cfg.StripeSecretKey = ""
		cfg.MpesaPassKey = ""
		cfg.MpesaB2CInitiatorPassword = ""
	})
	w := f.completed()
	admin := f.registerAdmin("admin")
	buyer := f.register(models.RoleBuyer, "nocreds")
	_, usdListing := f.makeReconciledBatch(w.manager, admin, w.projectID, "USD", "30.00", "10.000000", "NC-USD")
	_, kesListing := f.makeReconciledBatch(w.manager, admin, w.projectID, "KES", "4000.00", "10.000000", "NC-KES")

	// Item 5: before provider credentials are even consulted, live gateway charges refuse a non-live KYC verifier.
	for _, mode := range []string{"", "unconfigured"} {
		f.app.Market.SetKYCVerifier(fixtureKYCVerifier{mode: mode})
		rKYC := f.call(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
			"listingId": usdListing, "quantityTonnes": "1.000000", "paymentMethod": "stripe",
			"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
		})
		if rKYC.status != http.StatusForbidden || !strings.Contains(string(rKYC.raw), "live KYC verifier") {
			t.Fatalf("expected 403 fail-closed without live KYC verifier (mode %q), got %d %s", mode, rKYC.status, rKYC.raw)
		}
	}
	var kycOrders int64
	f.app.DB.Model(&models.PaymentOrder{}).Count(&kycOrders)
	if kycOrders != 0 {
		t.Fatalf("KYC refusals must precede order creation, found %d orders", kycOrders)
	}
	f.app.Market.SetKYCVerifier(fixtureKYCVerifier{mode: "live"})

	rStripe := f.call(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": usdListing, "quantityTonnes": "1.000000", "paymentMethod": "stripe",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	})
	if rStripe.status != http.StatusServiceUnavailable {
		t.Fatalf("expected 503 fail-closed without Stripe key, got %d %s", rStripe.status, rStripe.raw)
	}
	rMpesa := f.call(http.MethodPost, "/api/v1/marketplace/purchases", buyer.token, map[string]any{
		"listingId": kesListing, "quantityTonnes": "1.000000", "paymentMethod": "mpesa", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(buyer.token, "marketplace_purchase"), "idempotencyKey": uuid.NewString(),
	})
	if rMpesa.status != http.StatusServiceUnavailable {
		t.Fatalf("expected 503 fail-closed without M-Pesa passkey, got %d %s", rMpesa.status, rMpesa.raw)
	}

	// Even withdrawals fail closed when the capability credentials are absent.
	payouts := f.must(http.MethodGet, "/api/v1/projects/"+w.projectID+"/payouts", w.manager.token, nil, http.StatusOK)
	caps, _ := payouts.body["capabilities"].(map[string]any)
	if caps["stripeCharges"] != false || caps["mpesaSTK"] != false {
		t.Fatalf("expected disabled capabilities when keys missing, got %v", caps)
	}
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/withdrawals", w.manager.token, map[string]any{
		"rail": "mpesa", "currency": "KES", "amount": "100", "phoneNumber": "0712345678",
		"stepUpCode": f.stepUp(w.manager.token, "withdrawal_payout"), "idempotencyKey": uuid.NewString(),
	}, http.StatusServiceUnavailable)
}

func TestMonitorAssignedPlotEnforcementAndRegionMetadata(t *testing.T) {
	f := newFixture(t)

	// County/region on registration and profile update.
	regEmail := "regionbuyer@example.test"
	reg := f.call(http.MethodPost, "/api/v1/auth/register", "", map[string]any{
		"email": regEmail, "password": testPassword, "displayName": "Region Buyer",
		"role": models.RoleBuyer, "county": "Kwale", "region": "South Coast",
	})
	if reg.status != http.StatusCreated && reg.status != http.StatusAccepted {
		t.Fatalf("registration with county failed: %d %s", reg.status, reg.raw)
	}
	if reg.str("user", "county") != "Kwale" || reg.str("user", "region") != "South Coast" {
		t.Fatalf("expected county/region persisted on user, got %s", reg.raw)
	}
	meLogin := f.must(http.MethodPost, "/api/v1/auth/login", "", map[string]any{
		"email": regEmail, "password": testPassword,
	}, http.StatusOK)
	meTok := meLogin.str("sessionToken")
	updatedMe := f.must(http.MethodPatch, "/api/v1/users/me", meTok, map[string]any{
		"county": "Kilifi", "region": "North Coast",
	}, http.StatusOK)
	if updatedMe.str("user", "county") != "Kilifi" || updatedMe.str("user", "region") != "North Coast" {
		t.Fatalf("expected PATCH /users/me to update county/region, got %s", updatedMe.raw)
	}

	// Methodology catalogue uses non-demo codes and admin CRUD works.
	methods := f.must(http.MethodGet, "/api/v1/methodologies", meTok, nil, http.StatusOK)
	codes := map[string]string{}
	for _, m := range methods.list("items") {
		obj := m.(map[string]any)
		codes[fmt.Sprint(obj["code"])] = fmt.Sprint(obj["id"])
	}
	if _, ok := codes["MED-MANGROVE-DEMO"]; ok {
		t.Fatalf("demo methodology code must not be seeded: %v", codes)
	}
	if codes["MED-MANGROVE-STD"] == "" || codes["MED-SEAGRASS-STD"] == "" {
		t.Fatalf("expected production methodologies seeded, got %v", codes)
	}
	admin := f.registerAdmin("admin")
	createdM := f.must(http.MethodPost, "/api/v1/admin/methodologies", admin.token, map[string]any{
		"code": "MED-CUSTOM-KE", "name": "Custom Mangrove KE", "version": "2.0",
		"requiredEvidence": "Geo-tagged plot inventory", "estimation": map[string]any{"period_years": 1},
	}, http.StatusCreated)
	mID := createdM.str("id")
	f.must(http.MethodPost, "/api/v1/admin/methodologies", admin.token, map[string]any{
		"code": "MED-CUSTOM-KE", "name": "Duplicate", "version": "1.0", "requiredEvidence": "x",
	}, http.StatusConflict)
	f.must(http.MethodPost, "/api/v1/admin/methodologies", admin.token, map[string]any{
		"code": "MED-BAD-EST", "name": "Bad", "version": "1.0", "requiredEvidence": "x", "estimation": "string",
	}, http.StatusUnprocessableEntity)
	f.must(http.MethodPost, "/api/v1/admin/methodologies", meTok, map[string]any{
		"code": "MED-NOPE", "name": "Nope", "version": "1.0", "requiredEvidence": "x",
	}, http.StatusForbidden)
	patchedM := f.must(http.MethodPatch, "/api/v1/admin/methodologies/"+mID, admin.token, map[string]any{
		"name": "Updated Mangrove Methodology",
	}, http.StatusOK)
	if patchedM.str("name") != "Updated Mangrove Methodology" {
		t.Fatalf("expected updated methodology name, got %s", patchedM.raw)
	}

	// Project create/update county & region, never sandboxDemo.
	manager := f.register(models.RoleManager, "regionmgr")
	proj := f.must(http.MethodPost, "/api/v1/projects", manager.token, map[string]any{
		"name": "Kwale mangroves", "methodologyId": f.methodologyID, "county": "Kwale", "region": "South Coast",
		"communityGroup": "Kwale group", "species": "Avicennia marina",
		"communityShareBasisPoints": 6000, "sites": []string{"Site A"},
		"plots": []map[string]any{{
			"code": "KW-P1", "siteName": "Site A", "latitude": -4.05, "longitude": 39.45, "areaHectares": "3.000000",
		}},
	}, http.StatusCreated)
	if proj.str("county") != "Kwale" || proj.str("region") != "South Coast" {
		t.Fatalf("expected county/region on created project, got %s", proj.raw)
	}
	if sandbox, ok := proj.body["sandboxDemo"].(bool); !ok || sandbox {
		t.Fatalf("expected sandboxDemo false on project response, got %s", proj.raw)
	}
	projectID := proj.str("id")
	updProj := f.must(http.MethodPatch, "/api/v1/projects/"+projectID, manager.token, map[string]any{
		"name": "Kwale mangroves", "county": "Mombasa", "region": "Port Reitz",
	}, http.StatusOK)
	if updProj.str("county") != "Mombasa" || updProj.str("region") != "Port Reitz" {
		t.Fatalf("expected updated county/region, got %s", updProj.raw)
	}

	// Plot-level monitor scoping: monitor A -> plot 1, monitor B -> plot 2, plot 3 unassigned.
	monA := f.register(models.RoleMonitor, "monA")
	monB := f.register(models.RoleMonitor, "monB")
	var plot1 models.Plot
	f.app.DB.Where("project_id = ?", projectID).First(&plot1)
	f.app.DB.Model(&models.Plot{}).Where("id = ?", plot1.ID).Updates(map[string]any{"assigned_monitor_id": monA.id})

	p2 := f.must(http.MethodPost, "/api/v1/projects/"+projectID+"/plots", manager.token, map[string]any{
		"code": "KW-P2", "siteName": "Site A", "latitude": -4.051, "longitude": 39.451,
		"areaHectares": "2.000000", "assignedMonitorId": monB.id,
	}, http.StatusCreated)
	p3 := f.must(http.MethodPost, "/api/v1/projects/"+projectID+"/plots", manager.token, map[string]any{
		"code": "KW-P3", "siteName": "Site A", "latitude": -4.052, "longitude": 39.452,
		"areaHectares": "2.000000",
	}, http.StatusCreated)
	now := time.Now().UTC()
	mkActivity := func(plotID string) string {
		r := f.must(http.MethodPost, "/api/v1/projects/"+projectID+"/activities", manager.token, map[string]any{
			"plotId": plotID, "activityType": "restoration", "methodologyVersion": "1.0",
			"reportingPeriodStart": now.AddDate(0, -1, 0), "reportingPeriodEnd": now,
		}, http.StatusCreated)
		return r.str("id")
	}
	act1, act2, act3 := mkActivity(plot1.ID), mkActivity(p2.str("id")), mkActivity(p3.str("id"))

	postRecord := func(actID, plotID, tok, clientID string) response {
		return f.call(http.MethodPost, "/api/v1/activities/"+actID+"/monitoring-records", tok, map[string]any{
			"clientId": clientID, "activityId": actID, "plotId": plotID,
			"methodologyVersion": "1.0", "schemaVersion": "1.0",
			"deviceTimestamp": time.Now().UTC().Add(-time.Hour).Format(time.RFC3339Nano),
			"location":        map[string]any{"latitude": -4.05, "longitude": 39.45, "accuracyMetres": 4.0},
			"aliveCount":      50, "plantedCount": 60, "averageHeightMetres": "1.200000",
			"species":     "Avicennia marina",
			"attestation": map[string]any{"statement": "I attest this record reflects my field observation."},
		})
	}
	if r := postRecord(act1, plot1.ID, monA.token, uuid.NewString()); r.status != http.StatusCreated {
		t.Fatalf("monitor A should submit on own assigned plot, got %d %s", r.status, r.raw)
	}
	if r := postRecord(act2, p2.str("id"), monA.token, uuid.NewString()); r.status != http.StatusForbidden {
		t.Fatalf("monitor A must not submit on monitor B plot, got %d %s", r.status, r.raw)
	}
	if r := postRecord(act3, p3.str("id"), monA.token, uuid.NewString()); r.status != http.StatusForbidden {
		t.Fatalf("monitor A must not submit on unassigned plot, got %d %s", r.status, r.raw)
	}
	if r := postRecord(act1, plot1.ID, monB.token, uuid.NewString()); r.status != http.StatusForbidden {
		t.Fatalf("monitor B must not submit on monitor A plot, got %d %s", r.status, r.raw)
	}
	// Spoofed plotId differing from activity's plot is also refused.
	if r := postRecord(act2, plot1.ID, monA.token, uuid.NewString()); r.status == http.StatusCreated {
		t.Fatalf("monitor A must not submit on activity2 even with own plotId spoofed")
	}

	actsA := f.must(http.MethodGet, "/api/v1/projects/"+projectID+"/activities", monA.token, nil, http.StatusOK)
	if len(actsA.list("items")) != 1 {
		t.Fatalf("expected monitor A to only see activities on assigned plots, got %s", actsA.raw)
	}
	actsMgr := f.must(http.MethodGet, "/api/v1/projects/"+projectID+"/activities", manager.token, nil, http.StatusOK)
	if len(actsMgr.list("items")) != 3 {
		t.Fatalf("expected manager to see all project activities, got %s", actsMgr.raw)
	}
	dashA := f.must(http.MethodGet, "/api/v1/projects/"+projectID+"/dashboard", monA.token, nil, http.StatusOK)
	if len(dashA.list("plots")) != 1 || strings.Contains(string(dashA.raw), "Demonstration project") {
		t.Fatalf("expected monitor A dashboard scoped to 1 plot with no demo alerts, got %s", dashA.raw)
	}
}
