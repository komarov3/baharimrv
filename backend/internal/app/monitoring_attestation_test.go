package app_test

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/auth"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
)

func TestMonitorAttestationSigningAndSync(t *testing.T) {
	f := newFixture(t)
	w := f.newWork()

	payload := w.record(uuid.NewString(), 42)
	payload["observations"] = "Healthy canopy after signing"
	payload["location"].(map[string]any)["source"] = "GPS"

	signed := f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", w.monitor.token, payload, http.StatusOK)
	did := signed.str("identityDid")
	sig := signed.str("signature")
	if did == "" || sig == "" {
		t.Fatalf("expected DID and signature, got %s", signed.raw)
	}

	payload["attestation"] = map[string]any{
		"statement":   payload["attestation"].(map[string]any)["statement"],
		"identityDid": did, "signature": sig,
	}
	first := firstResult(t, f.sync(w, payload))
	if first["status"] != models.SyncSubmitted || first["signed"] != true {
		t.Fatalf("expected signed record to be submitted, got %v", first)
	}
	receiptTime, _ := first["serverReceiptTime"].(string)
	if receiptTime == "" {
		t.Fatalf("expected serverReceiptTime on sync result, got %v", first)
	}
	recordID, _ := first["monitoringRecordId"].(string)
	if recordID == "" {
		t.Fatalf("expected monitoringRecordId, got %v", first)
	}

	// Idempotent replay reports stored receipt time and does not duplicate.
	replay := firstResult(t, f.sync(w, payload))
	if replay["monitoringRecordId"] != recordID || replay["serverReceiptTime"] != receiptTime || replay["signed"] != true {
		t.Fatalf("idempotent replay mismatch: %v vs %v", replay, first)
	}

	var stored models.MonitoringRecord
	if err := f.app.DB.First(&stored, "id = ?", recordID).Error; err != nil {
		t.Fatalf("load stored record: %v", err)
	}
	if !stored.Signed || stored.Observations != "Healthy canopy after signing" || stored.CoordinateSource != "gps" {
		t.Fatalf("stored fields mismatch: signed=%v obs=%q source=%q", stored.Signed, stored.Observations, stored.CoordinateSource)
	}
	if stored.ServerReceiptTime.IsZero() {
		t.Fatal("stored ServerReceiptTime is zero")
	}

	// Tampering aliveCount after signing must fail verification.
	tamperedCount := w.record(uuid.NewString(), 40)
	signRes := f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", w.monitor.token, tamperedCount, http.StatusOK)
	tamperedCount["attestation"] = map[string]any{
		"statement":   tamperedCount["attestation"].(map[string]any)["statement"],
		"identityDid": signRes.str("identityDid"), "signature": signRes.str("signature"),
	}
	tamperedCount["aliveCount"] = 99
	badCount := firstResult(t, f.sync(w, tamperedCount))
	if badCount["signed"] == true || badCount["status"] == models.SyncSubmitted {
		t.Fatalf("tampered aliveCount must not sync as signed: %v", badCount)
	}

	// Tampering deviceTimestamp after signing must fail verification.
	tamperedTime := w.record(uuid.NewString(), 41)
	signRes2 := f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", w.monitor.token, tamperedTime, http.StatusOK)
	originalTS := tamperedTime["deviceTimestamp"].(string)
	parsedTS, err := time.Parse(time.RFC3339Nano, originalTS)
	if err != nil {
		t.Fatal(err)
	}
	tamperedTime["deviceTimestamp"] = parsedTS.Add(5 * time.Minute).Format(time.RFC3339Nano)
	tamperedTime["attestation"] = map[string]any{
		"statement":   tamperedTime["attestation"].(map[string]any)["statement"],
		"identityDid": signRes2.str("identityDid"), "signature": signRes2.str("signature"),
	}
	badTime := firstResult(t, f.sync(w, tamperedTime))
	if badTime["signed"] == true || badTime["status"] == models.SyncSubmitted {
		t.Fatalf("tampered deviceTimestamp must not sync as signed: %v", badTime)
	}

	// Non-monitor role cannot sign a monitor attestation.
	buyer := f.register(models.RoleBuyer, "buyer-signer")
	f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", buyer.token, w.record(uuid.NewString(), 10), http.StatusForbidden)

	// Monitor not assigned to the plot cannot sign for it.
	otherMonitor := f.register(models.RoleMonitor, "other-monitor")
	f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", otherMonitor.token, w.record(uuid.NewString(), 10), http.StatusForbidden)

	// Invalid shape is rejected with 4xx, never an opaque 500.
	invalid := w.record("not-a-uuid", 10)
	f.must(http.MethodPost, "/api/v1/monitoring-records/sign-attestation", w.monitor.token, invalid, http.StatusUnprocessableEntity)
}

func uploadWithFields(t *testing.T, f *fixture, token, recordID string, content []byte, fields map[string]string) response {
	t.Helper()
	digest := sha256.Sum256(content)
	var buffer bytes.Buffer
	writer := multipart.NewWriter(&buffer)
	part, err := writer.CreateFormFile("file", "plot-photo.jpg")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := part.Write(content); err != nil {
		t.Fatal(err)
	}
	_ = writer.WriteField("kind", "photo")
	_ = writer.WriteField("sha256", hex.EncodeToString(digest[:]))
	for k, v := range fields {
		_ = writer.WriteField(k, v)
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	req := httptest.NewRequest(http.MethodPost, "/api/v1/monitoring-records/"+recordID+"/evidence", &buffer)
	req.Header.Set("Content-Type", writer.FormDataContentType())
	req.Header.Set("Authorization", "Bearer "+token)
	recorder := httptest.NewRecorder()
	f.app.Handler.ServeHTTP(recorder, req)
	result := response{status: recorder.Code, raw: recorder.Body.Bytes()}
	_ = json.Unmarshal(result.raw, &result.body)
	return result
}

func TestMonitoringRecordsListEvidenceMetadataAndVerifierAccess(t *testing.T) {
	f := newFixture(t)
	w := f.newWork()

	content := []byte("evidence-bytes-for-idempotency")
	digest := sha256.Sum256(content)
	sha := hex.EncodeToString(digest[:])

	p1 := w.record(uuid.NewString(), 70)
	p1["observations"] = "First visit observations"
	p1["location"].(map[string]any)["source"] = "network"
	p1["evidenceManifest"] = []map[string]any{{
		"name": "plot-photo.jpg", "kind": "photo", "mediaType": "image/jpeg",
		"size": len(content), "sha256": sha,
	}}
	r1 := firstResult(t, f.sync(w, p1))
	record1ID := r1["monitoringRecordId"].(string)
	if r1["serverReceiptTime"] == nil || r1["serverReceiptTime"] == "" {
		t.Fatalf("missing serverReceiptTime on sync result: %v", r1)
	}

	// Second record with unrecognised source -> coordinateSource unrecorded.
	p2 := w.record(uuid.NewString(), 75)
	p2["observations"] = "Second visit observations"
	p2["location"].(map[string]any)["source"] = "lidar-unknown"
	r2 := firstResult(t, f.sync(w, p2))
	record2ID := r2["monitoringRecordId"].(string)
	if record2ID == record1ID {
		t.Fatal("expected two distinct monitoring records")
	}

	// Invalid multipart metadata must return 400 before storing anything.
	badTime := uploadWithFields(t, f, w.manager.token, record1ID, content, map[string]string{"capturedAt": "not-a-date"})
	if badTime.status != http.StatusBadRequest {
		t.Fatalf("invalid capturedAt expected 400, got %d: %s", badTime.status, badTime.raw)
	}
	badLat := uploadWithFields(t, f, w.manager.token, record1ID, content, map[string]string{"latitude": "91.5"})
	if badLat.status != http.StatusBadRequest {
		t.Fatalf("out-of-range latitude expected 400, got %d", badLat.status)
	}

	captured := "2026-12-20T08:30:00Z"
	fields := map[string]string{
		"capturedAt": captured, "latitude": "-4.0512", "longitude": "39.6751",
		"transcription": "Tete naungan mangrove",
	}
	up1 := uploadWithFields(t, f, w.manager.token, record1ID, content, fields)
	if up1.status != http.StatusCreated {
		t.Fatalf("first evidence upload failed: %d %s", up1.status, up1.raw)
	}
	up2 := uploadWithFields(t, f, w.manager.token, record1ID, content, fields)
	if up2.status != http.StatusCreated || up2.str("id") != up1.str("id") {
		t.Fatalf("deduped upload must return same evidence id: %s vs %s", up1.raw, up2.raw)
	}
	var evCount int64
	if err := f.app.DB.Model(&models.EvidenceObject{}).Where("monitoring_record_id = ?", record1ID).Count(&evCount).Error; err != nil {
		t.Fatal(err)
	}
	if evCount != 1 {
		t.Fatalf("expected exactly 1 evidence row after duplicate upload, got %d", evCount)
	}

	// Unrelated monitor and unrelated verifier are denied.
	otherMonitor := f.register(models.RoleMonitor, "unrelated-monitor")
	f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/monitoring-records", otherMonitor.token, nil, http.StatusForbidden)
	unrelatedVerifier := f.register(models.RoleVerifier, "unrelated-verifier")
	f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/monitoring-records", unrelatedVerifier.token, nil, http.StatusForbidden)
	f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/detail", unrelatedVerifier.token, nil, http.StatusForbidden)

	// Assigned verifier for a verification request on this activity can read.
	now := time.Now().UTC()
	assignedRequest := models.VerificationRequest{
		ID: uuid.NewString(), ActivityID: w.activity, VerifierID: w.verifier.id,
		Status: "requested", RequestedAt: now, CreatedAt: now, UpdatedAt: now,
	}
	if err := f.app.DB.Create(&assignedRequest).Error; err != nil {
		t.Fatalf("create verification request: %v", err)
	}

	listRes := f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/monitoring-records", w.verifier.token, nil, http.StatusOK)
	var views []map[string]any
	if err := json.Unmarshal(listRes.raw, &views); err != nil {
		t.Fatalf("parse monitoring-records array: %v (%s)", err, listRes.raw)
	}
	if len(views) != 2 {
		t.Fatalf("expected all 2 monitoring records, got %d: %s", len(views), listRes.raw)
	}
	byID := map[string]map[string]any{}
	for _, v := range views {
		byID[v["id"].(string)] = v
	}
	v1 := byID[record1ID]
	if v1 == nil || v1["observations"] != "First visit observations" || v1["coordinateSource"] != "network" {
		t.Fatalf("record1 fields wrong: %v", v1)
	}
	if v1["clientId"] != p1["clientId"] || v1["monitorId"] != w.monitor.id || v1["contentCommitment"] == "" || v1["syncStatus"] == "" {
		t.Fatalf("record1 extra fields incomplete: %v", v1)
	}
	v2 := byID[record2ID]
	if v2 == nil || v2["coordinateSource"] != "unrecorded" {
		t.Fatalf("record2 coordinateSource expected unrecorded, got %v", v2)
	}
	evList, ok := v1["evidence"].([]any)
	if !ok || len(evList) != 1 {
		t.Fatalf("expected 1 evidence item on record1, got %v", v1["evidence"])
	}
	evItem := evList[0].(map[string]any)
	if evItem["transcription"] != "Tete naungan mangrove" || evItem["capturedAt"] == nil {
		t.Fatalf("evidence metadata missing: %v", evItem)
	}
	lat, _ := evItem["latitude"].(float64)
	lon, _ := evItem["longitude"].(float64)
	if lat < -4.0513 || lat > -4.0511 || lon < 39.675 || lon > 39.676 {
		t.Fatalf("evidence coordinates not persisted: lat=%v lon=%v", lat, lon)
	}
	capturedParsed, err := time.Parse(time.RFC3339, evItem["capturedAt"].(string))
	if err != nil || !capturedParsed.Equal(time.Date(2026, 12, 20, 8, 30, 0, 0, time.UTC)) {
		t.Fatalf("capturedAt mismatch: %v (%v)", evItem["capturedAt"], err)
	}
	urlPath := "/" + evItem["url"].(string)
	req := httptest.NewRequest(http.MethodGet, urlPath, nil)
	req.Header.Set("Authorization", "Bearer "+w.verifier.token)
	rec := httptest.NewRecorder()
	f.app.Handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || rec.Body.String() != string(content) {
		t.Fatalf("verifier could not read evidence media: %d %s", rec.Code, rec.Body.String())
	}

	// activityDetail still populates record (backwards compatible) with new fields.
	detail := f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/detail", w.verifier.token, nil, http.StatusOK)
	drec := detail.body["record"].(map[string]any)
	if drec["observations"] != "First visit observations" || drec["coordinateSource"] != "network" || drec["id"] != record1ID {
		t.Fatalf("activityDetail.record mismatch: %v", drec)
	}

	// Default coordinateSource on legacy payload without source is unrecorded.
	p3 := w.record(uuid.NewString(), 80)
	r3 := firstResult(t, f.sync(w, p3))
	if r3["monitoringRecordId"] == nil {
		t.Fatal("expected third record")
	}
	var legacyRecord models.MonitoringRecord
	if err := f.app.DB.First(&legacyRecord, "id = ?", r3["monitoringRecordId"]).Error; err != nil {
		t.Fatal(err)
	}
	if legacyRecord.CoordinateSource != "unrecorded" {
		t.Fatalf("expected unrecorded default, got %q", legacyRecord.CoordinateSource)
	}
}

func TestSetPasswordEndpointAndLinkedPlatformID(t *testing.T) {
	f := newFixture(t)
	now := time.Now().UTC()

	// Federated-only account with an active provision + local session.
	fed := models.User{
		ID: uuid.NewString(), Email: "fed-sso@example.test", PasswordHash: auth.FederatedOnlyPasswordHash,
		DisplayName: "SSO User", Role: models.RoleBuyer, Status: models.IdentityActive,
		CreatedAt: now, UpdatedAt: now,
	}
	prov := models.IdentityProvision{
		ID: uuid.NewString(), UserID: fed.ID, State: models.IdentityActive, DID: "did:iota:sandbox:fed",
		Network: "sandbox", CreatedAt: now, UpdatedAt: now,
	}
	if err := f.app.DB.Create(&fed).Error; err != nil {
		t.Fatal(err)
	}
	if err := f.app.DB.Create(&prov).Error; err != nil {
		t.Fatal(err)
	}
	link := models.ExternalIdentity{
		ID: uuid.NewString(), UserID: fed.ID, Issuer: "https://jahazi.example.test",
		Subject: "subject-123", CreatedAt: now, UpdatedAt: now,
	}
	if err := f.app.DB.Create(&link).Error; err != nil {
		t.Fatal(err)
	}
	sessions := auth.NewService(f.app.DB, nil, time.Hour, 24*time.Hour)
	token, _, err := sessions.NewSession(fed.ID)
	if err != nil {
		t.Fatalf("new session for federated user: %v", err)
	}

	// Passwordless current password is rejected for local accounts, but allowed for SSO.
	const newPass = "Brand-New-Federated-42"
	changed := f.must(http.MethodPost, "/api/v1/auth/password", token, map[string]any{
		"currentPassword": "", "newPassword": newPass,
	}, http.StatusOK)
	if changed.body["ok"] != true {
		t.Fatalf("expected ok=true, got %s", changed.raw)
	}
	// Step-up with the new password works over HTTP.
	f.must(http.MethodPost, "/api/v1/auth/step-up", token, map[string]any{
		"password": newPass, "action": "credit_transfer",
	}, http.StatusCreated)

	// profile returns linkedPlatforms with id, and DELETE link works.
	prof := f.must(http.MethodGet, "/api/v1/users/me/identity", token, nil, http.StatusOK)
	linksList := prof.list("linkedPlatforms")
	if len(linksList) != 1 || linksList[0].(map[string]any)["id"] != link.ID {
		t.Fatalf("expected linkedPlatforms entry with id %s, got %s", link.ID, prof.raw)
	}
	f.must(http.MethodDelete, "/api/v1/auth/links/"+link.ID, token, nil, http.StatusNoContent)

	// Local user with wrong current password gets 403 invalid_current_password and hash unchanged.
	w := f.newWork()
	var before models.User
	if err := f.app.DB.First(&before, "id = ?", w.monitor.id).Error; err != nil {
		t.Fatal(err)
	}
	bad := f.call(http.MethodPost, "/api/v1/auth/password", w.monitor.token, map[string]any{
		"currentPassword": "Wrong-password-123", "newPassword": "Another-New-Pass-999",
	})
	if bad.status != http.StatusForbidden || bad.str("error", "code") != "invalid_current_password" {
		t.Fatalf("expected 403 invalid_current_password, got %d %s", bad.status, bad.raw)
	}
	var after models.User
	if err := f.app.DB.First(&after, "id = ?", w.monitor.id).Error; err != nil {
		t.Fatal(err)
	}
	if after.PasswordHash != before.PasswordHash {
		t.Fatal("hash changed after rejected password change")
	}
}
