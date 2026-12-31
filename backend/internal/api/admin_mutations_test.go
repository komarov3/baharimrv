package api

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
)

// The actors register as managers because self-registration refuses the admin role; these
// handlers are invoked directly, so requireAdmin is not on the path under test.
//
// Every admin mutation in this package is an UPDATE whose WHERE clause is built from a
// path parameter. A bare UPDATE reports success when it matches nothing, so a typo'd id
// or a key that was never seeded answered 200 and the console reported the change as
// applied. These tests hold the three mutations that had no existence check.

func TestAdminConfigPatchRefusesUnknownKeys(t *testing.T) {
	r, db, sessions := accountFixture(t)
	admin := registerAccount(t, sessions, "config-admin@baharimrv.test", "Config Admin", models.RoleManager)

	// Nothing in this package inserts a system_configs row, so an unknown key can only be
	// a mistyped one. It must not look like a value that was set.
	missing := invokeNamedMethod(r.adminPatchConfig, http.MethodPatch,
		"/api/v1/admin/config/feature.unknown", admin.User.ID,
		map[string]any{"password": accountTestPassword, "value": "true"},
		gin.Params{{Key: "key", Value: "feature.unknown"}})
	if missing.Code != http.StatusNotFound {
		t.Fatalf("a patch for a key that does not exist answered %d: %s", missing.Code, missing.Body.String())
	}

	seededAt := time.Now().UTC().Add(-time.Hour)
	seed := models.SystemConfig{
		ID: uuid.NewString(), Key: "feature.payouts", Value: "off", Type: "string",
		Description: "Enable payout release", UpdatedAt: seededAt, CreatedAt: seededAt,
	}
	insert(t, db, &seed)

	refused := invokeNamedMethod(r.adminPatchConfig, http.MethodPatch,
		"/api/v1/admin/config/feature.payouts", admin.User.ID,
		map[string]any{"password": "not-the-admin-password", "value": "on"},
		gin.Params{{Key: "key", Value: "feature.payouts"}})
	if refused.Code != http.StatusForbidden {
		t.Fatalf("status %d body %s", refused.Code, refused.Body.String())
	}
	var untouched models.SystemConfig
	if err := db.First(&untouched, "key = ?", seed.Key).Error; err != nil {
		t.Fatalf("read the refused config row: %v", err)
	}
	if untouched.Value != "off" || untouched.UpdatedBy != "" {
		t.Fatalf("a refused step-up still changed the setting: %+v", untouched)
	}

	applied := invokeNamedMethod(r.adminPatchConfig, http.MethodPatch,
		"/api/v1/admin/config/feature.payouts", admin.User.ID,
		map[string]any{"password": accountTestPassword, "value": "on"},
		gin.Params{{Key: "key", Value: "feature.payouts"}})
	if applied.Code != http.StatusOK {
		t.Fatalf("status %d body %s", applied.Code, applied.Body.String())
	}
	// previousValue is in the response so an operator can undo a slip without another
	// query, and updatedBy names the account that made it.
	var out struct {
		Key           string `json:"key"`
		Value         string `json:"value"`
		PreviousValue string `json:"previousValue"`
		UpdatedBy     string `json:"updatedBy"`
		Status        string `json:"status"`
	}
	if err := json.Unmarshal(applied.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode the patch response: %v (%s)", err, applied.Body.String())
	}
	if out.Key != seed.Key || out.Value != "on" || out.PreviousValue != "off" {
		t.Fatalf("patch response does not describe the change: %+v", out)
	}
	if out.UpdatedBy != admin.User.ID || out.Status != "updated" {
		t.Fatalf("patch response attributes the change to %q with status %q", out.UpdatedBy, out.Status)
	}

	var stored models.SystemConfig
	if err := db.First(&stored, "key = ?", seed.Key).Error; err != nil {
		t.Fatalf("read the applied config row: %v", err)
	}
	if stored.Value != "on" {
		t.Fatalf("value %q after a successful patch", stored.Value)
	}
	if stored.UpdatedBy != admin.User.ID {
		t.Fatalf("updated_by %q after a successful patch", stored.UpdatedBy)
	}
	if !stored.UpdatedAt.After(seededAt) {
		t.Fatalf("updated_at still %s; the write did not date itself", stored.UpdatedAt)
	}
}

func TestAdminAlertPatchRefusesUnknownIds(t *testing.T) {
	r, db, sessions := accountFixture(t)
	admin := registerAccount(t, sessions, "alert-admin@baharimrv.test", "Alert Admin", models.RoleManager)

	missing := invokeNamedMethod(r.adminPatchAlert, http.MethodPatch,
		"/api/v1/admin/alerts/unknown", admin.User.ID,
		map[string]any{"password": accountTestPassword, "status": "acknowledged"},
		gin.Params{{Key: "id", Value: uuid.NewString()}})
	if missing.Code != http.StatusNotFound {
		t.Fatalf("acknowledging an alert that is not there answered %d: %s",
			missing.Code, missing.Body.String())
	}

	seed := models.Alert{
		ID: uuid.NewString(), Scope: "platform", Severity: "high", Type: "anchor_pending",
		Title: "Anchors waiting on the submission window", Status: "open",
		CreatedAt: time.Now().UTC(),
	}
	insert(t, db, &seed)

	applied := invokeNamedMethod(r.adminPatchAlert, http.MethodPatch,
		"/api/v1/admin/alerts/"+seed.ID, admin.User.ID,
		map[string]any{"password": accountTestPassword, "status": "acknowledged"},
		gin.Params{{Key: "id", Value: seed.ID}})
	if applied.Code != http.StatusOK {
		t.Fatalf("status %d body %s", applied.Code, applied.Body.String())
	}
	var out struct {
		ID     string `json:"id"`
		Status string `json:"status"`
	}
	if err := json.Unmarshal(applied.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode the alert response: %v (%s)", err, applied.Body.String())
	}
	if out.ID != seed.ID || out.Status != "acknowledged" {
		t.Fatalf("alert response %+v", out)
	}
	var stored models.Alert
	if err := db.First(&stored, "id = ?", seed.ID).Error; err != nil {
		t.Fatalf("read the acknowledged alert: %v", err)
	}
	if stored.Status != "acknowledged" {
		t.Fatalf("alert status %q after acknowledgement", stored.Status)
	}
}

func TestAdminAnchorRetryRefusesUnknownIds(t *testing.T) {
	r, db, sessions := accountFixture(t)
	admin := registerAccount(t, sessions, "anchor-admin@baharimrv.test", "Anchor Admin", models.RoleManager)

	missing := invokeNamedMethod(r.adminRetryAnchor, http.MethodPost,
		"/api/v1/admin/anchors/unknown/retry", admin.User.ID,
		map[string]any{"password": accountTestPassword},
		gin.Params{{Key: "id", Value: uuid.NewString()}})
	if missing.Code != http.StatusNotFound {
		t.Fatalf("retrying an attempt that does not exist answered %d: %s",
			missing.Code, missing.Body.String())
	}

	seed := models.AnchorAttempt{
		ID: uuid.NewString(), ProvenanceEventID: uuid.NewString(), Attempt: 2,
		Status: "failed", Error: "submission window closed", CreatedAt: time.Now().UTC(),
	}
	insert(t, db, &seed)

	refused := invokeNamedMethod(r.adminRetryAnchor, http.MethodPost,
		"/api/v1/admin/anchors/"+seed.ID+"/retry", admin.User.ID,
		map[string]any{"password": "not-the-admin-password"},
		gin.Params{{Key: "id", Value: seed.ID}})
	if refused.Code != http.StatusForbidden {
		t.Fatalf("status %d body %s", refused.Code, refused.Body.String())
	}
	var still models.AnchorAttempt
	if err := db.First(&still, "id = ?", seed.ID).Error; err != nil {
		t.Fatalf("read the refused attempt: %v", err)
	}
	if still.Status != "failed" {
		t.Fatalf("a refused step-up queued an anchor: %q", still.Status)
	}

	applied := invokeNamedMethod(r.adminRetryAnchor, http.MethodPost,
		"/api/v1/admin/anchors/"+seed.ID+"/retry", admin.User.ID,
		map[string]any{"password": accountTestPassword},
		gin.Params{{Key: "id", Value: seed.ID}})
	if applied.Code != http.StatusOK {
		t.Fatalf("status %d body %s", applied.Code, applied.Body.String())
	}
	if err := db.First(&still, "id = ?", seed.ID).Error; err != nil {
		t.Fatalf("read the retried attempt: %v", err)
	}
	if still.Status != "pending" {
		t.Fatalf("attempt status %q after retry", still.Status)
	}
}

// invokeNamed is hardwired to POST, which is fine for the retry route and misleading for
// the PATCH ones: a method guard added to the router would not be exercised. Same body,
// declared method.
func invokeNamedMethod(handler gin.HandlerFunc, method, path, userID string, body any, params gin.Params) *httptest.ResponseRecorder {
	raw, _ := json.Marshal(body)
	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(method, path, bytes.NewReader(raw))
	c.Request.Header.Set("Content-Type", "application/json")
	c.Set("user_id", userID)
	c.Params = params
	handler(c)
	return recorder
}
