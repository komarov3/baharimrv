package app_test

import (
	"context"
	"fmt"
	"net/http"
	"path/filepath"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/app"
	"github.com/baharilink/baharimrv/internal/config"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/datatypes"
)

type fixtureKYCVerifier struct{ mode string }

func (v fixtureKYCVerifier) Mode() string { return v.mode }
func (v fixtureKYCVerifier) CheckAccount(_ context.Context, _, _ string) (bool, string, error) {
	return true, "fixture KYC approval", nil
}

func newLiveMarketFixture(t *testing.T) *fixture {
	t.Helper()
	dir := t.TempDir()
	kek := make([]byte, 32)
	for i := range kek {
		kek[i] = byte(i + 1)
	}
	cfg := config.Config{
		Environment:         "development",
		Port:                "0",
		DatabaseURL:         fmt.Sprintf("file:%s?_busy_timeout=5000&_journal_mode=WAL", filepath.Join(dir, "live-market.db")),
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
	built, err := app.Build(cfg)
	if err != nil {
		t.Fatalf("build live market app: %v", err)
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

func TestMarketplaceEndToEndSupplyAndPortfolioFlow(t *testing.T) {
	f := newLiveMarketFixture(t)
	w := f.completed()
	admin := f.registerAdmin("admin")
	buyer1 := f.register(models.RoleBuyer, "buyer1")
	buyer2 := f.register(models.RoleBuyer, "buyer2")

	// Unauthorized buyer cannot register a credit batch for someone else's project.
	f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/credit-batches", buyer1.token, map[string]any{
		"registryName": "Verra VCS", "registryIssuanceId": "VCS-UNAUTH-1",
		"vintage": time.Now().UTC().Year(), "serialStart": "VCS-0001", "serialEnd": "VCS-0010",
		"quantityTonnes": "10.000000",
	}, http.StatusForbidden)

	// Project manager registers a credit batch.
	batch := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/credit-batches", w.manager.token, map[string]any{
		"registryName": "Verra VCS", "registryIssuanceId": "VCS-KE-2026-001",
		"vintage": time.Now().UTC().Year(), "serialStart": "VCS-000001", "serialEnd": "VCS-000050",
		"quantityTonnes": "50.000000",
	}, http.StatusCreated)
	batchID := batch.str("id")
	if batch.str("status") != "pending_reconciliation" {
		t.Fatalf("expected pending_reconciliation, got %s", batch.str("status"))
	}

	// Manager creates a marketplace listing for that batch.
	listing := f.must(http.MethodPost, "/api/v1/marketplace/listings", w.manager.token, map[string]any{
		"batchId": batchID, "productType": "registry_issued", "pricePerTonne": "30.00", "currency": "USD",
	}, http.StatusCreated)
	listingID := listing.str("id")

	// Purchase before reconciliation must be refused.
	preCode := f.stepUp(buyer1.token, "marketplace_purchase")
	unreconciled := f.call(http.MethodPost, "/api/v1/marketplace/purchases", buyer1.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "10.000000",
		"stepUpCode": preCode, "idempotencyKey": uuid.NewString(),
	})
	if unreconciled.status != http.StatusUnprocessableEntity {
		t.Fatalf("expected unreconciled batch purchase to fail with 422, got %d %s", unreconciled.status, unreconciled.raw)
	}

	// Pause and reactivate listing as project manager.
	paused := f.must(http.MethodPatch, "/api/v1/marketplace/listings/"+listingID, w.manager.token, map[string]any{
		"status": "paused",
	}, http.StatusOK)
	if paused.str("status") != "paused" {
		t.Fatalf("expected paused status, got %s", paused.str("status"))
	}
	f.must(http.MethodPatch, "/api/v1/marketplace/listings/"+listingID, w.manager.token, map[string]any{
		"status": "active",
	}, http.StatusOK)

	// Admin reconciliation requires valid password.
	f.must(http.MethodPost, "/api/v1/admin/credit-batches/"+batchID+"/reconcile", admin.token, map[string]any{
		"password": "wrong-password",
	}, http.StatusForbidden)
	reconciled := f.must(http.MethodPost, "/api/v1/admin/credit-batches/"+batchID+"/reconcile", admin.token, map[string]any{
		"password": testPassword,
	}, http.StatusOK)
	if reconciled.str("status") != "issued" {
		t.Fatalf("expected issued status after reconcile, got %s", reconciled.str("status"))
	}

	// Filter listings by search query.
	filtered := f.must(http.MethodGet, "/api/v1/marketplace/listings?search=Verra&productType=registry_issued", buyer1.token, nil, http.StatusOK)
	if len(filtered.list("listings")) != 1 {
		t.Fatalf("expected 1 filtered listing, got %d", len(filtered.list("listings")))
	}

	// Buyer 1 initiates a live card purchase: no holdings exist until payment settles.
	buyCode := f.stepUp(buyer1.token, "marketplace_purchase")
	purchase := f.must(http.MethodPost, "/api/v1/marketplace/purchases", buyer1.token, map[string]any{
		"listingId": listingID, "quantityTonnes": "10.000000",
		"stepUpCode": buyCode, "idempotencyKey": uuid.NewString(), "paymentMethod": "stripe",
	}, http.StatusOK)
	if purchase.str("status") != "pending_payment" {
		t.Fatalf("expected pending_payment purchase, got %s (%s)", purchase.str("status"), purchase.raw)
	}
	if purchase.str("paymentOrderId") == "" || purchase.str("checkoutUrl") == "" {
		t.Fatalf("expected payment order and checkout URL, got %s", purchase.raw)
	}
	preHoldings := f.must(http.MethodGet, "/api/v1/marketplace/holdings", buyer1.token, nil, http.StatusOK)
	if len(preHoldings.list("holdings")) != 0 {
		t.Fatalf("expected zero holdings before payment settlement, got %s", preHoldings.raw)
	}
	f.emu.completeStripeForOrder(purchase.str("paymentOrderId"))
	f.postSignedStripeEvent("checkout.session.completed", purchase.str("paymentOrderId"), http.StatusOK)
	paidStatus := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+purchase.str("paymentOrderId"), buyer1.token, nil, http.StatusOK)
	if paidStatus.str("status") != "paid" || paidStatus.str("outcome") != "confirmed" {
		t.Fatalf("expected paid payment order after webhook, got %s", paidStatus.raw)
	}

	// Holdings and orders reflect the confirmed purchase.
	orders := f.must(http.MethodGet, "/api/v1/marketplace/orders", buyer1.token, nil, http.StatusOK)
	if len(orders.list("orders")) != 1 {
		t.Fatalf("expected 1 order, got %d", len(orders.list("orders")))
	}
	holdings := f.must(http.MethodGet, "/api/v1/marketplace/holdings", buyer1.token, nil, http.StatusOK)
	if len(holdings.list("holdings")) != 1 {
		t.Fatalf("expected 1 holding, got %d", len(holdings.list("holdings")))
	}

	// Secondary transfer: buyer1 transfers 4 tonnes to buyer2.
	txCode := f.stepUp(buyer1.token, "credit_transfer")
	f.must(http.MethodPost, "/api/v1/credit-batches/"+batchID+"/transfer", buyer1.token, map[string]any{
		"recipientEmail": buyer2.email, "quantityTonnes": "4.000000",
		"stepUpCode": txCode, "idempotencyKey": uuid.NewString(),
	}, http.StatusOK)

	b1Holdings := f.must(http.MethodGet, "/api/v1/marketplace/holdings", buyer1.token, nil, http.StatusOK)
	b1Item := b1Holdings.list("holdings")[0].(map[string]any)
	if b1Item["ownedTonnes"] != "6.000000" {
		t.Fatalf("expected buyer1 holding 6.000000, got %v", b1Item["ownedTonnes"])
	}
	b2Holdings := f.must(http.MethodGet, "/api/v1/marketplace/holdings", buyer2.token, nil, http.StatusOK)
	b2Item := b2Holdings.list("holdings")[0].(map[string]any)
	if b2Item["ownedTonnes"] != "4.000000" {
		t.Fatalf("expected buyer2 holding 4.000000, got %v", b2Item["ownedTonnes"])
	}

	// Purchase receipt JSON check.
	purchaseID := purchase.str("id")
	receipt := f.must(http.MethodGet, "/api/v1/marketplace/purchases/"+purchaseID+"/receipt?format=json", buyer1.token, nil, http.StatusOK)
	if receipt.str("purchaseId") != purchaseID {
		t.Fatalf("unexpected receipt purchaseId: %s", receipt.str("purchaseId"))
	}

	// Resale listing over-commitment protection: buyer1 holds 6.000000 tonnes.
	resale := f.must(http.MethodPost, "/api/v1/marketplace/resales", buyer1.token, map[string]any{
		"batchId": batchID, "quantityTonnes": "4.000000", "pricePerTonne": "32.00", "currency": "USD",
	}, http.StatusCreated)
	resaleID := resale.str("id")
	if dup := f.call(http.MethodPost, "/api/v1/marketplace/resales", buyer1.token, map[string]any{
		"batchId": batchID, "quantityTonnes": "3.000000", "pricePerTonne": "32.00", "currency": "USD",
	}); dup.status != http.StatusUnprocessableEntity {
		t.Fatalf("expected over-committed resale listing to fail with 422, got %d %s", dup.status, dup.raw)
	}
	// Transfer exceeding unlocked balance (6 - 4 = 2) must fail.
	lockTxCode := f.stepUp(buyer1.token, "credit_transfer")
	if lockedTx := f.call(http.MethodPost, "/api/v1/credit-batches/"+batchID+"/transfer", buyer1.token, map[string]any{
		"recipientEmail": buyer2.email, "quantityTonnes": "3.000000",
		"stepUpCode": lockTxCode, "idempotencyKey": uuid.NewString(),
	}); lockedTx.status != http.StatusUnprocessableEntity {
		t.Fatalf("expected transfer of locked resale tonnes to fail with 422, got %d %s", lockedTx.status, lockedTx.raw)
	}
	// Buyer2 buys 2 tonnes from buyer1's resale listing.
	rBuyCode := f.stepUp(buyer2.token, "marketplace_purchase")
	rBuy := f.must(http.MethodPost, "/api/v1/marketplace/resales/"+resaleID+"/purchases", buyer2.token, map[string]any{
		"quantityTonnes": "2.000000", "stepUpCode": rBuyCode, "idempotencyKey": uuid.NewString(), "paymentMethod": "stripe",
	}, http.StatusOK)
	if rBuy.str("status") != "pending_payment" {
		t.Fatalf("expected pending_payment resale order, got %s", rBuy.raw)
	}
	rOrderID := rBuy.str("paymentOrderId")
	f.emu.completeStripeForOrder(rOrderID)
	f.postSignedStripeEvent("checkout.session.completed", rOrderID, http.StatusOK)
	rPaid := f.must(http.MethodGet, "/api/v1/marketplace/payments/"+rOrderID, buyer2.token, nil, http.StatusOK)
	if rPaid.str("status") != "paid" || rPaid.str("outcome") != "transferred" {
		t.Fatalf("expected paid resale payment order, got %s", rPaid.raw)
	}

	// Forward batch & reservation lifecycle (reserve -> cancel, reserve -> reconcile -> fulfill).
	fwdBatch := f.must(http.MethodPost, "/api/v1/projects/"+w.projectID+"/credit-batches", w.manager.token, map[string]any{
		"registryName": "Plan Vivo", "registryIssuanceId": "PV-KE-2026-FWD",
		"vintage": time.Now().UTC().Year(), "serialStart": "PV-0001", "serialEnd": "PV-0020",
		"quantityTonnes": "20.000000",
	}, http.StatusCreated)
	fwdBatchID := fwdBatch.str("id")
	fwdListing := f.must(http.MethodPost, "/api/v1/marketplace/listings", w.manager.token, map[string]any{
		"batchId": fwdBatchID, "productType": "forward", "pricePerTonne": "25.00", "currency": "USD",
	}, http.StatusCreated)
	fwdCode1 := f.stepUp(buyer1.token, "forward_reservation")
	fo1 := f.must(http.MethodPost, "/api/v1/marketplace/forward-orders", buyer1.token, map[string]any{
		"listingId": fwdListing.str("id"), "quantityTonnes": "5.000000",
		"stepUpCode": fwdCode1, "idempotencyKey": uuid.NewString(),
	}, http.StatusCreated)
	f.must(http.MethodPost, "/api/v1/marketplace/forward-orders/"+fo1.str("id")+"/cancel", buyer1.token, map[string]any{}, http.StatusOK)

	fwdCode2 := f.stepUp(buyer2.token, "forward_reservation")
	fo2 := f.must(http.MethodPost, "/api/v1/marketplace/forward-orders", buyer2.token, map[string]any{
		"listingId": fwdListing.str("id"), "quantityTonnes": "5.000000",
		"stepUpCode": fwdCode2, "idempotencyKey": uuid.NewString(),
	}, http.StatusCreated)
	// Cannot fulfill before batch reconciliation.
	if premature := f.call(http.MethodPost, "/api/v1/marketplace/forward-orders/"+fo2.str("id")+"/fulfill", w.manager.token, map[string]any{}); premature.status != http.StatusUnprocessableEntity {
		t.Fatalf("expected premature fulfill to fail with 422, got %d %s", premature.status, premature.raw)
	}
	f.must(http.MethodPost, "/api/v1/admin/credit-batches/"+fwdBatchID+"/reconcile", admin.token, map[string]any{
		"password": testPassword,
	}, http.StatusOK)
	fulfilled := f.must(http.MethodPost, "/api/v1/marketplace/forward-orders/"+fo2.str("id")+"/fulfill", w.manager.token, map[string]any{}, http.StatusOK)
	if fulfilled.str("status") != "fulfilled" {
		t.Fatalf("expected fulfilled status, got %s", fulfilled.str("status"))
	}
}
