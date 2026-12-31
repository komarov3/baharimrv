package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/auth"
	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/identity"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	"gorm.io/datatypes"
	"gorm.io/gorm"
	"net/http/httptest"
)

const accountTestPassword = "correct-horse-battery"

func accountFixture(t *testing.T) (*router, *gorm.DB, *auth.Service) {
	t.Helper()
	dir := t.TempDir()
	dsn := "file:" + filepath.Join(dir, "api_account.db") + "?_busy_timeout=5000&_journal_mode=WAL"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	kek := make([]byte, 32)
	custody, err := identity.NewEnvelopeCustody(kek)
	if err != nil {
		t.Fatalf("custody: %v", err)
	}
	identities := identity.NewService(db, chain.NewSandbox(), custody)
	sessions := auth.NewService(db, identities, time.Hour, 7*24*time.Hour)
	return &router{db: db, auth: sessions}, db, sessions
}

// registerAccount goes through the real registration path so the account owns the
// same rows a live one does: an identity provision with a DID, a key reference, a
// session and a refresh grant.
func registerAccount(t *testing.T, sessions *auth.Service, email, name, role string) auth.Result {
	t.Helper()
	result, err := sessions.Register(context.Background(), email, accountTestPassword, name, "+254700000001", role)
	if err != nil {
		t.Fatalf("register %s: %v", email, err)
	}
	return result
}

func insert(t *testing.T, db *gorm.DB, value any) {
	t.Helper()
	if err := db.Create(value).Error; err != nil {
		t.Fatalf("insert %T: %v", value, err)
	}
}

func TestMyDataExportCarriesOwnedRowsAndNotAnotherAccount(t *testing.T) {
	r, db, sessions := accountFixture(t)
	mine := registerAccount(t, sessions, "export-mine@example.co.ke", "Amina Manager", models.RoleManager)
	theirs := registerAccount(t, sessions, "export-theirs@example.co.ke", "Other Manager", models.RoleManager)
	now := time.Now().UTC()

	myProject := models.ConservationProject{
		ID: uuid.NewString(), Name: "Mida Creek Mangroves", ManagerID: mine.User.ID,
		MethodologyID: uuid.NewString(), Status: "active", CreatedAt: now, UpdatedAt: now,
	}
	theirProject := models.ConservationProject{
		ID: uuid.NewString(), Name: "Gazi Project", ManagerID: theirs.User.ID,
		MethodologyID: uuid.NewString(), Status: "active", CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &myProject)
	insert(t, db, &theirProject)
	myActivity := models.ConservationActivity{
		ID: uuid.NewString(), ProjectID: myProject.ID, PlotID: uuid.NewString(), ManagerID: mine.User.ID,
		ActivityType: "planting", Status: models.ActivityMonitoring, ReportingPeriodStart: now,
		ReportingPeriodEnd: now, MethodologyVersion: "v1", Measurements: datatypes.JSON("{}"),
		CreatedAt: now, UpdatedAt: now,
	}
	theirActivity := models.ConservationActivity{
		ID: uuid.NewString(), ProjectID: theirProject.ID, PlotID: uuid.NewString(), ManagerID: theirs.User.ID,
		ActivityType: "planting", Status: models.ActivityMonitoring, ReportingPeriodStart: now,
		ReportingPeriodEnd: now, MethodologyVersion: "v1", Measurements: datatypes.JSON("{}"),
		CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &myActivity)
	insert(t, db, &theirActivity)
	insert(t, db, &models.MonitoringRecord{
		ID: uuid.NewString(), ActivityID: myActivity.ID, MonitorID: mine.User.ID, ClientID: "client-1",
		DeviceTimestamp: now, ServerReceiptTime: now, MethodologyVersion: "v1", SchemaVersion: "v1",
		SyncStatus: "synced", Species: datatypes.JSON("[]"), EvidenceManifest: datatypes.JSON("[]"),
		CreatedAt: now, UpdatedAt: now,
	})
	insert(t, db, &models.Notification{
		ID: uuid.NewString(), UserID: mine.User.ID, Title: "Anchor confirmed", Body: "confirmed",
		Type: "planting_anchored", CreatedAt: now,
	})
	// A monitor's assignment is theirs even though the project belongs to someone else.
	monitorAssigned := models.Plot{
		ID: uuid.NewString(), ProjectID: theirProject.ID, SiteID: uuid.NewString(), Code: "P-1",
		AssignedMonitorID: mine.User.ID, CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &monitorAssigned)

	recorder := invoke(r.myDataExport, http.MethodGet, "/api/v1/users/me/export", mine.User.ID, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	var out accountExport
	if err := json.Unmarshal(recorder.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if out.Schema != accountExportSchema {
		t.Fatalf("missing schema stamp: %q", out.Schema)
	}
	if len(out.Failed) > 0 {
		t.Fatalf("sections failed: %v", out.Failed)
	}
	if len(out.Projects) != 1 || out.Projects[0].ID != myProject.ID {
		t.Fatalf("projects leaked: %+v", out.Projects)
	}
	if len(out.Activities) != 1 || out.Activities[0].ID != myActivity.ID {
		t.Fatalf("activities leaked: %+v", out.Activities)
	}
	if len(out.MonitoringRecords) != 1 {
		t.Fatalf("expected the monitor's own record, got %d", len(out.MonitoringRecords))
	}
	if len(out.Notifications) != 1 {
		t.Fatalf("feed missing: %d", len(out.Notifications))
	}
	// Registration itself writes no audit row; the API middleware does. Seed one so the
	// section is exercised rather than asserted empty.
	insert(t, db, &models.AuditEvent{
		ID: uuid.NewString(), UserID: mine.User.ID, Action: "api_write", Resource: "projects",
		RequestID: "req-1", Status: 200, IPAddress: "41.90.0.1", CreatedAt: now,
	})
	if len(out.Plots) != 1 || out.Plots[0].ID != monitorAssigned.ID {
		t.Fatalf("assigned plot missing: %+v", out.Plots)
	}
	if len(out.Sessions) < 1 || len(out.RefreshGrants) < 1 {
		t.Fatalf("registration issued no credentials to report: %+v %+v", out.Sessions, out.RefreshGrants)
	}
	if len(out.SigningKeys) < 1 || out.SigningKeys[0].KeySHA256 == "" {
		t.Fatalf("signing key not reported: %+v", out.SigningKeys)
	}
	if len(out.Identity) < 1 || out.Identity[0].DID == "" {
		t.Fatalf("identity not exported: %+v", out.Identity)
	}
	// The caller's own account row is present, including the fields a profile screen
	// would not show them.
	if out.Account.Email != "export-mine@example.co.ke" {
		t.Fatalf("account row wrong: %+v", out.Account)
	}
}

func TestMyDataExportNeverSerialisesCredentialOrStorageMaterial(t *testing.T) {
	r, db, sessions := accountFixture(t)
	user := registerAccount(t, sessions, "secrets@example.co.ke", "Secret Tester", models.RoleManager)
	now := time.Now().UTC()
	project := models.ConservationProject{
		ID: uuid.NewString(), Name: "Secret Project", ManagerID: user.User.ID,
		MethodologyID: uuid.NewString(), Status: "active", CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &project)
	activity := models.ConservationActivity{
		ID: uuid.NewString(), ProjectID: project.ID, PlotID: uuid.NewString(), ManagerID: user.User.ID,
		ActivityType: "planting", Status: models.ActivityMonitoring, ReportingPeriodStart: now,
		ReportingPeriodEnd: now, MethodologyVersion: "v1", Measurements: datatypes.JSON("{}"),
		CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &activity)
	record := models.MonitoringRecord{
		ID: uuid.NewString(), ActivityID: activity.ID, MonitorID: user.User.ID, ClientID: "client-2",
		DeviceTimestamp: now, ServerReceiptTime: now, MethodologyVersion: "v1", SchemaVersion: "v1",
		SyncStatus: "synced", Species: datatypes.JSON("[]"), EvidenceManifest: datatypes.JSON("[]"),
		CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &record)
	batch := models.CreditBatch{
		ID: uuid.NewString(), ProjectID: project.ID, ActivityID: &activity.ID,
		RegistryIssuanceID: "reg-1", RegistryName: "sandbox", Vintage: 2026, SerialStart: "A",
		SerialEnd: "B", Quantity: "10", AvailableQuantity: "10", Status: "issued", AdapterMode: "sandbox",
		CertificateURI: "file:///SENTINEL-CERTIFICATE-URI", CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &batch)
	// Sentinels stand in for every column that must not cross the wire. They are
	// written with raw SQL because GORM honours json:"-" only when serialising.
	for _, statement := range []struct {
		sql  string
		args []any
	}{
		{"UPDATE users SET password_hash = ? WHERE id = ?", []any{"$2a$12$SENTINEL-PASSWORD-HASH", user.User.ID}},
		{"UPDATE key_references SET wrapped_key = ?, nonce = ? WHERE user_id = ?", []any{[]byte("SENTINEL-WRAPPED-KEY"), []byte("SENTINEL-NONCE"), user.User.ID}},
		{"INSERT INTO local_sessions (id, user_id, token_hash, expires_at, created_at) VALUES (?,?,?,?,?)",
			[]any{uuid.NewString(), user.User.ID, "SENTINEL-SESSION-TOKEN-HASH", now.Add(time.Hour), now}},
		{"INSERT INTO refresh_grants (id, user_id, token_hash, expires_at, created_at) VALUES (?,?,?,?,?)",
			[]any{uuid.NewString(), user.User.ID, "SENTINEL-REFRESH-TOKEN-HASH", now.Add(time.Hour), now}},
		{"INSERT INTO access_tokens (id, token_hash, grant_id, user_id, client_id, scope, expires_at, created_at) VALUES (?,?,?,?,?,?,?,?)",
			[]any{uuid.NewString(), "SENTINEL-ACCESS-TOKEN-HASH", uuid.NewString(), user.User.ID, "client", "openid", now.Add(time.Hour), now}},
		{"INSERT INTO authorization_codes (id, code_hash, user_id, client_id, grant_id, redirect_uri, scope, nonce, code_challenge, expires_at, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
			[]any{uuid.NewString(), "SENTINEL-CODE-HASH", user.User.ID, "client", uuid.NewString(), "https://x.test/cb", "openid", "n", "c", now.Add(time.Minute), now}},
		{"INSERT INTO evidence_objects (id, monitoring_record_id, kind, storage_uri, sha256, media_type, access_class, captured_at, created_at) VALUES (?,?,?,?,?,?,?,?,?)",
			[]any{uuid.NewString(), record.ID, "photo", "s3://bucket/SENTINEL-STORAGE-URI", "abc", "image/jpeg", "restricted", now, now}},
		{"INSERT INTO project_documents (id, project_id, kind, name, status, version, sha256, stored_uri, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
			[]any{uuid.NewString(), project.ID, "plan", "plan.pdf", "uploaded", "1", "abc", "s3://bucket/SENTINEL-DOC-URI", now, now}},
		{"INSERT INTO activity_evidence (id, activity_id, kind, storage_uri, sha256, media_type, size_bytes, created_at) VALUES (?,?,?,?,?,?,?,?)",
			[]any{uuid.NewString(), activity.ID, "photo", "s3://bucket/SENTINEL-ACTIVITY-URI", "abc", "image/jpeg", 10, now}},
	} {
		if err := db.Exec(statement.sql, statement.args...).Error; err != nil {
			t.Fatalf("seed %q: %v", statement.sql, err)
		}
	}

	recorder := invoke(r.myDataExport, http.MethodGet, "/api/v1/users/me/export", user.User.ID, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	body := recorder.Body.String()
	// Prove the assertions are not vacuous: the rows those sentinels sit on must be in
	// the export at all, otherwise "the secret is absent" would pass on an empty file.
	var out accountExport
	if err := json.Unmarshal([]byte(body), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(out.Sessions) < 2 || len(out.RefreshGrants) < 2 || len(out.SigningKeys) < 1 {
		// Registration issues a session, a refresh grant and a key of its own, so those
		// sections start above zero before the seeded rows.
		t.Fatalf("credential sections missing: %+v", out)
	}
	if len(out.AccessTokens) != 1 || len(out.AuthCodes) != 1 || len(out.Evidence) != 1 ||
		len(out.ProjectDocuments) != 1 || len(out.ActivityEvidence) != 1 || len(out.CreditBatches) != 1 {
		t.Fatalf("expected every seeded section, got %+v", out)
	}
	for _, sentinel := range []string{
		"SENTINEL-PASSWORD-HASH", "SENTINEL-WRAPPED-KEY", "SENTINEL-NONCE", "SENTINEL-SESSION-TOKEN-HASH",
		"SENTINEL-REFRESH-TOKEN-HASH", "SENTINEL-ACCESS-TOKEN-HASH", "SENTINEL-CODE-HASH",
		"SENTINEL-STORAGE-URI", "SENTINEL-DOC-URI", "SENTINEL-ACTIVITY-URI", "SENTINEL-CERTIFICATE-URI",
	} {
		if strings.Contains(body, sentinel) {
			t.Errorf("export leaked %s", sentinel)
		}
	}
	for _, key := range []string{"tokenHash", "codeHash", "wrappedKey", "storageUri", "storedUri", "certificateUri", "passwordHash", "publicKey"} {
		if strings.Contains(body, `"`+key+`"`) {
			t.Errorf("export serialised the %q field", key)
		}
	}
}

func TestMyDataExportWithholdsOtherContributorsFromRestorationClaims(t *testing.T) {
	r, db, sessions := accountFixture(t)
	user := registerAccount(t, sessions, "tourist@example.co.ke", "Buyer", models.RoleBuyer)
	now := time.Now().UTC()
	project := models.ConservationProject{
		ID: uuid.NewString(), Name: "Jahazi Linked", ManagerID: uuid.NewString(),
		MethodologyID: uuid.NewString(), Status: "active", JahaziEnabled: true, CreatedAt: now, UpdatedAt: now,
	}
	// The buyer manages nothing, so the claim is reached the way a tourist would:
	// through their own DID appearing in the breakdown.
	project.ManagerID = user.User.ID
	insert(t, db, &project)
	entries := []models.JahaziContribution{
		{JahaziContributionID: "c-1", TouristDID: user.Identity.DID, AmountUsd: "40", SeedlingsEquivalent: 4},
		{JahaziContributionID: "c-2", TouristDID: "did:bahari:someone-else", AmountUsd: "90", SeedlingsEquivalent: 9},
	}
	raw, err := json.Marshal(entries)
	if err != nil {
		t.Fatalf("encode breakdown: %v", err)
	}
	insert(t, db, &models.RestorationRequest{
		ID: uuid.NewString(), ProjectID: project.ID, JahaziClaimID: "claim-1", JahaziProjectID: "jp-1",
		PeriodStart: now.AddDate(0, -1, 0), PeriodEnd: now, TotalCostUsd: "130", TotalUnits: 13,
		Species: "Rhizophora mucronata", ContributorCount: 2,
		ContributorJSON: raw, Status: models.RestorationClaimOpen, CreatedAt: now, UpdatedAt: now,
	})

	recorder := invoke(r.myDataExport, http.MethodGet, "/api/v1/users/me/export", user.User.ID, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	var out accountExport
	if err := json.Unmarshal(recorder.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(out.Restoration) != 1 {
		t.Fatalf("expected the one claim on the buyer's project, got %d", len(out.Restoration))
	}
	section := out.Restoration[0]
	if len(section.MyContributions) != 1 || section.MyContributions[0].JahaziContributionID != "c-1" {
		t.Fatalf("own contribution wrong: %+v", section.MyContributions)
	}
	if section.WithheldEntries != 1 {
		t.Fatalf("expected one withheld entry, got %d", section.WithheldEntries)
	}
	// The embedded model keeps a contributorBreakdown field, so the stored column has
	// to have been replaced rather than merely accompanied.
	if strings.Contains(recorder.Body.String(), "someone-else") {
		t.Fatalf("another tourist's DID reached the export: %s", recorder.Body.String())
	}
}

func TestCloseMyAccountRejectsWithoutStepUpAndFederatedOnly(t *testing.T) {
	r, db, sessions := accountFixture(t)
	local := registerAccount(t, sessions, "close-local@example.co.ke", "Local Only", models.RoleManager)
	recorder := invoke(r.closeMyAccount, http.MethodPost, "/api/v1/users/me/close", local.User.ID,
		map[string]any{"password": "wrong-password-here"})
	if recorder.Code != http.StatusForbidden {
		t.Fatalf("expected 403, got %d %s", recorder.Code, recorder.Body.String())
	}
	if !strings.Contains(recorder.Body.String(), "step_up_failed") {
		t.Fatalf("expected step_up_failed, got %s", recorder.Body.String())
	}

	fed := apiUser(t, db, "close-fed@example.co.ke")
	if err := db.Model(&models.User{}).Where("id = ?", fed.ID).
		Update("password_hash", auth.FederatedOnlyPasswordHash).Error; err != nil {
		t.Fatalf("mark federated: %v", err)
	}
	recorder = invoke(r.closeMyAccount, http.MethodPost, "/api/v1/users/me/close", fed.ID,
		map[string]any{"password": "anything-at-all-here"})
	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 password_required, got %d %s", recorder.Code, recorder.Body.String())
	}
	if !strings.Contains(recorder.Body.String(), "password_required") {
		t.Fatalf("expected password_required, got %s", recorder.Body.String())
	}
	// The message has to name the way out, or a federated account is simply trapped.
	if !strings.Contains(recorder.Body.String(), "/api/v1/auth/password") {
		t.Fatalf("no recovery path offered: %s", recorder.Body.String())
	}
}

func TestCloseMyAccountBlocksWhileWorkIsOutstanding(t *testing.T) {
	r, db, sessions := accountFixture(t)
	user := registerAccount(t, sessions, "close-open@example.co.ke", "Still Planting", models.RoleManager)
	now := time.Now().UTC()
	insert(t, db, &models.ConservationProject{
		ID: uuid.NewString(), Name: "Live Project", ManagerID: user.User.ID,
		MethodologyID: uuid.NewString(), Status: "active", CreatedAt: now, UpdatedAt: now,
	})
	recorder := invoke(r.closeMyAccount, http.MethodPost, "/api/v1/users/me/close", user.User.ID,
		map[string]any{"password": accountTestPassword})
	if recorder.Code != http.StatusConflict {
		t.Fatalf("expected 409, got %d %s", recorder.Code, recorder.Body.String())
	}
	if !strings.Contains(recorder.Body.String(), "closure_blocked") ||
		!strings.Contains(recorder.Body.String(), "project that is not archived") {
		t.Fatalf("unhelpful refusal: %s", recorder.Body.String())
	}
	var status string
	if err := db.Model(&models.User{}).Where("id = ?", user.User.ID).Pluck("status", &status).Error; err != nil {
		t.Fatalf("read status: %v", err)
	}
	if status != models.IdentityActive {
		t.Fatalf("a blocked close touched the account: %q", status)
	}
}

func TestCloseMyAccountPseudonymisesAndSignsOut(t *testing.T) {
	r, db, sessions := accountFixture(t)
	user := registerAccount(t, sessions, "close-me@example.co.ke", "Leaving Soon", models.RoleManager)
	admin := registerAccount(t, sessions, "close-witness@example.co.ke", "Witness Admin", models.RoleManager)
	now := time.Now().UTC()
	project := models.ConservationProject{
		ID: uuid.NewString(), Name: "Finished Project", ManagerID: user.User.ID,
		MethodologyID: uuid.NewString(), Status: "archived", CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &project)
	activity := models.ConservationActivity{
		ID: uuid.NewString(), ProjectID: project.ID, PlotID: uuid.NewString(), ManagerID: user.User.ID,
		ActivityType: "planting", Status: models.ActivityVerified, ReportingPeriodStart: now,
		ReportingPeriodEnd: now, MethodologyVersion: "v1", Measurements: datatypes.JSON("{}"),
		CreatedAt: now, UpdatedAt: now,
	}
	insert(t, db, &activity)
	if err := db.Model(&models.User{}).Where("id = ?", user.User.ID).
		Updates(map[string]any{"phone": "+254700000001", "county": "Kilifi"}).Error; err != nil {
		t.Fatalf("seed contact: %v", err)
	}
	insert(t, db, &models.PaymentAccount{
		ID: uuid.NewString(), UserID: user.User.ID, MpesaPhone: "+254700000001", CreatedAt: now, UpdatedAt: now,
	})
	insert(t, db, &models.AccessToken{
		ID: uuid.NewString(), TokenHash: "still-live-access-token", GrantID: uuid.NewString(),
		UserID: user.User.ID, ClientID: "web", Scope: "openid", ExpiresAt: now.Add(time.Hour), CreatedAt: now,
	})
	if err := db.Create(&models.AuditEvent{
		ID: uuid.NewString(), UserID: user.User.ID, Action: "api_write", Resource: "projects",
		RequestID: "req-1", Status: 200, IPAddress: "41.90.0.1", CreatedAt: now,
	}).Error; err != nil {
		t.Fatalf("seed audit: %v", err)
	}
	// The credential under test has to be the one the session middleware would accept.
	if _, err := sessions.Authenticate(user.SessionToken); err != nil {
		t.Fatalf("the fixture token does not authenticate: %v", err)
	}

	recorder := invoke(r.closeMyAccount, http.MethodPost, "/api/v1/users/me/close", user.User.ID,
		map[string]any{"password": accountTestPassword})
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	var closed closeAccountResponse
	if err := json.Unmarshal(recorder.Body.Bytes(), &closed); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if closed.Status != "closed" || closed.Revoked["local_sessions"] < 1 || closed.Revoked["access_tokens"] != 1 {
		t.Fatalf("closure reported nothing useful: %+v", closed)
	}
	if closed.Preserved["conservation_activities"] != 1 {
		t.Fatalf("content rows not counted as preserved: %+v", closed.Preserved)
	}

	// The point of the whole handler: the token that worked one request ago is dead.
	if _, err := sessions.Authenticate(user.SessionToken); err == nil {
		t.Fatal("the session still authenticates after closure")
	}
	if _, err := sessions.Refresh(user.RefreshToken); err == nil {
		t.Fatal("the refresh grant still mints sessions after closure")
	}

	var after models.User
	if err := db.First(&after, "id = ?", user.User.ID).Error; err != nil {
		t.Fatalf("re-read user: %v", err)
	}
	if after.Email != closedEmailPrefix+user.User.ID+"@"+closedEmailDomain {
		t.Fatalf("email still identifies the holder: %q", after.Email)
	}
	if after.DisplayName != "Closed account" || after.Phone != "" || after.County != "" || after.Region != "" {
		t.Fatalf("identity fields survived: %+v", after)
	}
	if after.Status != models.UserStatusClosed || after.ClosedAt == nil {
		t.Fatalf("closure not recorded: %+v", after)
	}
	if !strings.HasPrefix(after.PasswordHash, "!") {
		t.Fatalf("password hash still usable-looking: %q", after.PasswordHash)
	}
	// Rows the ledger depends on stay, and the trail of what this account did stays
	// too, minus its network identifiers.
	var activityCount int64
	if err := db.Model(&models.ConservationActivity{}).Where("id = ?", activity.ID).Count(&activityCount).Error; err != nil {
		t.Fatalf("count activity: %v", err)
	}
	if activityCount != 1 {
		t.Fatal("closure deleted a claimed activity")
	}
	var audit models.AuditEvent
	if err := db.Where("user_id = ? AND action = ?", user.User.ID, "api_write").First(&audit).Error; err != nil {
		t.Fatalf("audit row vanished: %v", err)
	}
	if audit.IPAddress != "" {
		t.Fatalf("ip address retained after erasure: %q", audit.IPAddress)
	}
	var phone string
	if err := db.Model(&models.PaymentAccount{}).Where("user_id = ?", user.User.ID).
		Pluck("mpesa_phone", &phone).Error; err != nil {
		t.Fatalf("read payout account: %v", err)
	}
	if phone != "" {
		t.Fatalf("reusable payout handle retained: %q", phone)
	}
	// An administrator cannot undo it either, which is what the console has to be told
	// rather than discovering through a 200 that changed nothing.
	enable := invokeNamed(r.adminEnableUser, "/api/v1/admin/users/reopen/enable", admin.User.ID,
		map[string]any{"password": accountTestPassword}, gin.Params{{Key: "id", Value: user.User.ID}})
	if enable.Code != http.StatusConflict || !strings.Contains(enable.Body.String(), "account_closed") {
		t.Fatalf("a closed account could be re-enabled: %d %s", enable.Code, enable.Body.String())
	}

	var tokens int64
	if err := db.Model(&models.AccessToken{}).Where("user_id = ?", user.User.ID).Count(&tokens).Error; err != nil {
		t.Fatalf("count tokens: %v", err)
	}
	if tokens != 0 {
		t.Fatalf("bearer material survived: %d rows", tokens)
	}

	// Second attempt says so rather than quietly re-anonymising, and it says so before
	// asking for a password the account no longer has.
	again := invoke(r.closeMyAccount, http.MethodPost, "/api/v1/users/me/close", user.User.ID,
		map[string]any{"password": accountTestPassword})
	if again.Code != http.StatusConflict || !strings.Contains(again.Body.String(), "already_closed") {
		t.Fatalf("a closed account answered %d %s", again.Code, again.Body.String())
	}
}

func TestAdminDisableEndsTheSessionAndRefusesUnknownAccounts(t *testing.T) {
	r, db, sessions := accountFixture(t)
	admin := registerAccount(t, sessions, "admin-disable@example.co.ke", "Platform Admin", models.RoleManager)
	target := registerAccount(t, sessions, "target-disable@example.co.ke", "Suspended Manager", models.RoleManager)
	if _, err := sessions.Authenticate(target.SessionToken); err != nil {
		t.Fatalf("fixture token does not authenticate: %v", err)
	}

	// An unknown id used to answer 200 because the UPDATE simply matched nothing.
	missing := invokeNamed(r.adminDisableUser, "/api/v1/admin/users/unknown/disable", admin.User.ID,
		map[string]any{"password": accountTestPassword}, gin.Params{{Key: "id", Value: uuid.NewString()}})
	if missing.Code != http.StatusNotFound {
		t.Fatalf("expected 404 for an unknown account, got %d %s", missing.Code, missing.Body.String())
	}
	self := invokeNamed(r.adminDisableUser, "/api/v1/admin/users/self/disable", admin.User.ID,
		map[string]any{"password": accountTestPassword}, gin.Params{{Key: "id", Value: admin.User.ID}})
	if self.Code != http.StatusConflict || !strings.Contains(self.Body.String(), "self_disable") {
		t.Fatalf("an admin can lock themselves out: %d %s", self.Code, self.Body.String())
	}

	recorder := invokeNamed(r.adminDisableUser, "/api/v1/admin/users/target/disable", admin.User.ID,
		map[string]any{"password": accountTestPassword}, gin.Params{{Key: "id", Value: target.User.ID}})
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	if _, err := sessions.Authenticate(target.SessionToken); err == nil {
		t.Fatal("a disabled account still presents a live session")
	}
	if _, err := sessions.Refresh(target.RefreshToken); err == nil {
		t.Fatal("a disabled account can still mint a new session")
	}
	var status string
	if err := db.Model(&models.User{}).Where("id = ?", target.User.ID).Pluck("status", &status).Error; err != nil {
		t.Fatalf("read status: %v", err)
	}
	if status != models.UserStatusDisabled {
		t.Fatalf("status %q", status)
	}

	// Re-enable still works, and the suspended account has to sign in again rather than
	// resume the session it held when it was cut off.
	reenabled := invokeNamed(r.adminEnableUser, "/api/v1/admin/users/target/enable", admin.User.ID,
		map[string]any{"password": accountTestPassword}, gin.Params{{Key: "id", Value: target.User.ID}})
	if reenabled.Code != http.StatusOK {
		t.Fatalf("re-enable refused: %d %s", reenabled.Code, reenabled.Body.String())
	}
	var revived models.User
	if err := db.First(&revived, "id = ?", target.User.ID).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}
	if revived.Status != models.IdentityActive {
		t.Fatalf("re-enable did not restore the account: %+v", revived)
	}
	if _, err := sessions.Authenticate(target.SessionToken); err == nil {
		t.Fatal("the old session came back to life when the account was re-enabled")
	}
}

// invokeNamed is invoke for a handler that reads a path parameter.
func invokeNamed(handler gin.HandlerFunc, path, userID string, body any, params gin.Params) *httptest.ResponseRecorder {
	raw, _ := json.Marshal(body)
	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(http.MethodPost, path, bytes.NewReader(raw))
	c.Request.Header.Set("Content-Type", "application/json")
	c.Set("user_id", userID)
	c.Params = params
	handler(c)
	return recorder
}
