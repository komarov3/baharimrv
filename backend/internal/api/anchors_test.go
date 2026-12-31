package api

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/auth"
	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/notifications"
	"github.com/baharilink/baharimrv/internal/provenance"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	"golang.org/x/crypto/bcrypt"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

// anchorChain is the revocation-capable adapter: enough of chain.Revoker for the
// handler path, with the rest of chain.Adapter left embedded so an unimplemented
// call panics loudly instead of answering with a zero value.
var _ chain.Revoker = (*anchorChain)(nil)

type anchorChain struct {
	chain.Adapter
	calls []chain.RevokeRequest
	err   error
}

func (a *anchorChain) Mode() string    { return "iota" }
func (a *anchorChain) Network() string { return "testnet" }

func (a *anchorChain) RevokeAnchor(_ context.Context, req chain.RevokeRequest) (chain.RevokeResult, error) {
	if a.err != nil {
		return chain.RevokeResult{}, a.err
	}
	a.calls = append(a.calls, req)
	return chain.RevokeResult{ObjectID: req.ObjectID, TransactionRef: "0xrevoke-api", Network: "testnet"}, nil
}

func (a *anchorChain) ReadRevocation(_ context.Context, _ string) (chain.Revocation, error) {
	return chain.Revocation{}, nil
}

type anchorFixture struct {
	r     *router
	db    *gorm.DB
	chain *anchorChain
	admin models.User
	event models.ProvenanceEvent
}

func newAnchorFixture(t *testing.T) *anchorFixture {
	t.Helper()
	gin.SetMode(gin.TestMode)
	dsn := "file:" + filepath.Join(t.TempDir(), "api_anchors.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	adapter := &anchorChain{}
	anchors := provenance.NewService(db, adapter, "")
	anchors.SetNotifier(notifications.NewService(db))
	now := time.Now().UTC()
	hash, err := bcrypt.GenerateFromPassword([]byte("field-passphrase-1"), bcrypt.DefaultCost)
	if err != nil {
		t.Fatalf("hash: %v", err)
	}
	f := &anchorFixture{
		db:    db,
		chain: adapter,
		admin: models.User{ID: uuid.NewString(), Email: "anchor-admin@example.co.ke",
			PasswordHash: string(hash), DisplayName: "Admin", Role: models.RoleAdmin,
			Status: "active", CreatedAt: now, UpdatedAt: now},
	}
	f.r = &router{db: db, auth: auth.NewService(db, nil, time.Hour, time.Hour), anchors: anchors,
		notifications: notifications.NewService(db)}

	if err := db.Create(&f.admin).Error; err != nil {
		t.Fatalf("admin: %v", err)
	}
	managerID := uuid.NewString()
	if err := db.Create(&models.User{ID: managerID, Email: "anchor-manager@example.co.ke",
		PasswordHash: "x", DisplayName: "Manager", Role: models.RoleManager, Status: "active",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("manager: %v", err)
	}
	activityID := uuid.NewString()
	if err := db.Create(&models.ConservationActivity{ID: activityID, ProjectID: uuid.NewString(),
		PlotID: uuid.NewString(), ManagerID: managerID, ActivityType: "planting", Title: "Mnarani mangroves",
		Status: "verified", ReportingPeriodStart: now.Add(-48 * time.Hour), ReportingPeriodEnd: now,
		MethodologyVersion: "1.0", Measurements: datatypes.JSON([]byte("{}")),
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("activity: %v", err)
	}
	event := models.ProvenanceEvent{ID: uuid.NewString(), ActivityID: activityID,
		ClaimType: models.ClaimCompletion, Version: 1, Commitment: uuid.NewString(),
		CanonicalJSON: datatypes.JSON([]byte("{}")), IssuerDID: "did:iota:tester",
		Status: "anchored", Network: "testnet", ObjectID: "0xanchor-api",
		TransactionRef: "0xanchor", ConfirmedAt: &now, CreatedAt: now}
	if err := db.Create(&event).Error; err != nil {
		t.Fatalf("event: %v", err)
	}
	f.event = event
	return f
}

// revoke posts to the route exactly as router.go registers it, so the admin gate and
// the body limit sit on the path under test rather than beside it.
func (f *anchorFixture) revoke(t *testing.T, id string, body any, role string) *httptest.ResponseRecorder {
	t.Helper()
	raw, _ := json.Marshal(body)
	engine := gin.New()
	engine.POST("/api/v1/admin/anchors/:id/revoke", func(c *gin.Context) {
		c.Set("user_id", f.admin.ID)
		c.Set("user_role", role)
		f.r.requireAdmin(c)
	}, f.r.adminRevokeAnchor)
	recorder := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/v1/admin/anchors/"+id+"/revoke", strings.NewReader(string(raw)))
	req.Header.Set("Content-Type", "application/json")
	engine.ServeHTTP(recorder, req)
	return recorder
}

func errorCode(t *testing.T, payload map[string]any) any {
	t.Helper()
	inner, ok := payload["error"].(map[string]any)
	if !ok {
		t.Fatalf("response has no error envelope: %+v", payload)
	}
	return inner["code"]
}

func decodeRevoke(t *testing.T, recorder *httptest.ResponseRecorder) map[string]any {
	t.Helper()
	var payload map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode %q: %v", recorder.Body.String(), err)
	}
	return payload
}

func TestRevokeAnchorPublishesAndReportsTheOutcome(t *testing.T) {
	f := newAnchorFixture(t)
	recorder := f.revoke(t, f.event.ID, map[string]any{
		"password": "field-passphrase-1", "reason": "the plot ledger contradicts the counted area"},
		models.RoleAdmin)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeRevoke(t, recorder)
	if payload["status"] != "revoked" || payload["revocation"] != "published" {
		t.Fatalf("unexpected outcome: %+v", payload)
	}
	if payload["transactionRef"] != "0xrevoke-api" || payload["revocationError"] != "" {
		t.Fatalf("publication state wrong: %+v", payload)
	}
	if payload["revokedAt"] == "" || payload["revokedAt"] == nil {
		t.Fatalf("the retraction time is missing: %+v", payload)
	}
	if !strings.Contains(payload["explorerUrl"].(string), "0xanchor-api") {
		t.Fatalf("explorer link does not point at the anchor object: %+v", payload)
	}
	if len(f.chain.calls) != 1 || f.chain.calls[0].EventID != f.event.ID {
		t.Fatalf("adapter calls: %+v", f.chain.calls)
	}
	// The reason stays out of the response body: it is free text that may name people,
	// and this endpoint's payload is surfaced in shared admin views.
	if strings.Contains(recorder.Body.String(), "contradicts the counted area") {
		t.Fatalf("the revocation reason leaked into the response: %s", recorder.Body.String())
	}
	var notes []models.Notification
	if err := f.db.Where("type = ?", "anchor_revoked").Find(&notes).Error; err != nil || len(notes) != 1 {
		t.Fatalf("expected one revocation notification, got %d err=%v", len(notes), err)
	}
}

func TestRevokeAnchorRejectsANonAdminBeforeTouchingTheLedger(t *testing.T) {
	f := newAnchorFixture(t)
	recorder := f.revoke(t, f.event.ID, map[string]any{
		"password": "field-passphrase-1", "reason": "not for you to decide"}, models.RoleManager)
	if recorder.Code != http.StatusForbidden {
		t.Fatalf("expected 403, got %d %s", recorder.Code, recorder.Body.String())
	}
	if len(f.chain.calls) != 0 {
		t.Fatalf("a non-admin published a revocation: %+v", f.chain.calls)
	}
	var event models.ProvenanceEvent
	if err := f.db.First(&event, "id = ?", f.event.ID).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}
	if event.Status != "anchored" || event.RevokedAt != nil {
		t.Fatalf("the row was rewritten: %+v", event)
	}
}

func TestRevokeAnchorRequiresPasswordConfirmation(t *testing.T) {
	f := newAnchorFixture(t)
	recorder := f.revoke(t, f.event.ID, map[string]any{
		"password": "wrong-passphrase", "reason": "guessing"}, models.RoleAdmin)
	if recorder.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for a bad step-up, got %d %s", recorder.Code, recorder.Body.String())
	}
	if code := errorCode(t, decodeRevoke(t, recorder)); code != "step_up_failed" {
		t.Fatalf("unexpected error code: %v", code)
	}
	if len(f.chain.calls) != 0 {
		t.Fatalf("an unconfirmed admin reached the ledger: %+v", f.chain.calls)
	}
}

func TestRevokeAnchorStatuses(t *testing.T) {
	f := newAnchorFixture(t)
	now := time.Now().UTC()
	missingReason := f.revoke(t, f.event.ID, map[string]any{"password": "field-passphrase-1"}, models.RoleAdmin)
	if missingReason.Code != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 for an empty reason, got %d %s", missingReason.Code, missingReason.Body.String())
	}
	unknown := f.revoke(t, uuid.NewString(), map[string]any{
		"password": "field-passphrase-1", "reason": "nothing here"}, models.RoleAdmin)
	if unknown.Code != http.StatusNotFound {
		t.Fatalf("expected 404, got %d %s", unknown.Code, unknown.Body.String())
	}
	neverAnchored := models.ProvenanceEvent{ID: uuid.NewString(), ActivityID: f.event.ActivityID,
		ClaimType: models.ClaimCompletion, Version: 1, Commitment: uuid.NewString(),
		CanonicalJSON: datatypes.JSON([]byte("{}")), IssuerDID: "did:iota:tester",
		Status: "pending", CreatedAt: now}
	if err := f.db.Create(&neverAnchored).Error; err != nil {
		t.Fatalf("pending event: %v", err)
	}
	pending := f.revoke(t, neverAnchored.ID, map[string]any{
		"password": "field-passphrase-1", "reason": "no anchor exists"}, models.RoleAdmin)
	if pending.Code != http.StatusConflict {
		t.Fatalf("expected 409 for an unanchored claim, got %d %s", pending.Code, pending.Body.String())
	}
	if code := errorCode(t, decodeRevoke(t, pending)); code != "not_anchored" {
		t.Fatalf("unexpected error code: %+v", code)
	}
	if len(f.chain.calls) != 0 {
		t.Fatalf("a rejected request reached the ledger: %+v", f.chain.calls)
	}

	if _, err := f.r.anchors.Revoke(context.Background(), f.event.ID, f.admin.ID, "retracted"); err != nil {
		t.Fatalf("first revoke: %v", err)
	}
	second := f.revoke(t, f.event.ID, map[string]any{
		"password": "field-passphrase-1", "reason": "again"}, models.RoleAdmin)
	if second.Code != http.StatusConflict {
		t.Fatalf("expected 409 on a second revocation, got %d %s", second.Code, second.Body.String())
	}
	if code := errorCode(t, decodeRevoke(t, second)); code != "already_revoked" {
		t.Fatalf("unexpected error code: %+v", code)
	}
	if len(f.chain.calls) != 1 {
		t.Fatalf("the duplicate published again: %+v", f.chain.calls)
	}
}

func TestRevokeAnchorReportsAnUnpublishedRetraction(t *testing.T) {
	f := newAnchorFixture(t)
	f.chain.err = errors.New("executor unreachable: no AdminCap in this wallet")
	recorder := f.revoke(t, f.event.ID, map[string]any{
		"password": "field-passphrase-1", "reason": "the executor is offline"}, models.RoleAdmin)
	if recorder.Code != http.StatusOK {
		t.Fatalf("a failed publication must not lose the retraction, got %d %s",
			recorder.Code, recorder.Body.String())
	}
	payload := decodeRevoke(t, recorder)
	if payload["revocation"] != "unpublished" || payload["transactionRef"] != "" {
		t.Fatalf("the response claims a publication that did not happen: %+v", payload)
	}
	if payload["revocationError"] == "" {
		t.Fatalf("the failure reason is hidden from the operator: %+v", payload)
	}
	var event models.ProvenanceEvent
	if err := f.db.First(&event, "id = ?", f.event.ID).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}
	if event.Status != "revoked" || !strings.Contains(event.RevokeError, "executor unreachable") {
		t.Fatalf("unexpected stored row: %+v", event)
	}
}
