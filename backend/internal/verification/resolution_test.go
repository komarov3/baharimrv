package verification

import (
	"context"
	"errors"
	"path/filepath"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/notifications"
	"github.com/baharilink/baharimrv/internal/provenance"
	"github.com/google/uuid"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

type resolutionFixture struct {
	db         *gorm.DB
	svc        *Service
	projectID  string
	managerID  string
	activityID string
}

func newResolutionFixture(t *testing.T) *resolutionFixture {
	t.Helper()
	dsn := "file:" + filepath.Join(t.TempDir(), "resolution.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	svc := NewService(db, nil, nil, nil, nil)
	notifier := notifications.NewService(db)
	svc.SetNotifier(notifier)

	now := time.Now().UTC()
	f := &resolutionFixture{db: db, svc: svc, projectID: uuid.NewString(), managerID: uuid.NewString(), activityID: uuid.NewString()}
	for _, user := range []struct{ id, role string }{
		{f.managerID, "project_manager"}, {uuid.NewString(), "field_monitor"},
	} {
		if err := db.Create(&models.User{ID: user.id, Email: user.id[:8] + "@example.co.ke", PasswordHash: "x",
			DisplayName: "User", Role: user.role, Status: "active", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
			t.Fatalf("user: %v", err)
		}
	}
	if err := db.Create(&models.ConservationProject{ID: f.projectID, Name: "Mnarani Flats", ManagerID: f.managerID,
		MethodologyID: uuid.NewString(), Status: "active", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("project: %v", err)
	}
	if err := db.Create(&models.ConservationActivity{ID: f.activityID, ProjectID: f.projectID,
		PlotID: uuid.NewString(), ManagerID: f.managerID, ActivityType: "planting", Title: "Long rains planting",
		Status: models.ActivityCompletionClaimed, ReportingPeriodStart: now.Add(-48 * time.Hour),
		ReportingPeriodEnd: now, MethodologyVersion: "1.0", Measurements: datatypes.JSON([]byte("{}")),
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("activity: %v", err)
	}
	return f
}

func (f *resolutionFixture) event(t *testing.T, status string, confirmed bool) string {
	t.Helper()
	var confirmedAt *time.Time
	if confirmed {
		now := time.Now().UTC()
		confirmedAt = &now
	}
	event := models.ProvenanceEvent{ID: uuid.NewString(), ActivityID: f.activityID, ClaimType: models.ClaimCompletion,
		Version: 1, Commitment: uuid.NewString(), CanonicalJSON: datatypes.JSON([]byte("{}")),
		IssuerDID: "did:iota:x", Status: status, Network: "testnet", CreatedAt: time.Now().UTC(),
		ConfirmedAt: confirmedAt}
	if err := f.db.Create(&event).Error; err != nil {
		t.Fatalf("event: %v", err)
	}
	return event.ID
}

func (f *resolutionFixture) dispute(t *testing.T, previous string) string {
	t.Helper()
	dispute := models.Dispute{ID: uuid.NewString(), ActivityID: f.activityID, Status: "open",
		Reason: "counts overstated", PreviousStatus: previous, CreatedAt: time.Now().UTC()}
	if err := f.db.Create(&dispute).Error; err != nil {
		t.Fatalf("dispute: %v", err)
	}
	return dispute.ID
}

func (f *resolutionFixture) activityStatus(t *testing.T) string {
	t.Helper()
	var activity models.ConservationActivity
	if err := f.db.Select("status").First(&activity, "id = ?", f.activityID).Error; err != nil {
		t.Fatalf("read activity: %v", err)
	}
	return activity.Status
}

func (f *resolutionFixture) eventStatus(t *testing.T, id string) string {
	t.Helper()
	var event models.ProvenanceEvent
	if err := f.db.Select("status").First(&event, "id = ?", id).Error; err != nil {
		t.Fatalf("read event: %v", err)
	}
	return event.Status
}

func (f *resolutionFixture) notificationsFor(t *testing.T, userID string, kind string) []models.Notification {
	t.Helper()
	var items []models.Notification
	if err := f.db.Where("user_id = ? AND type = ?", userID, kind).Find(&items).Error; err != nil {
		t.Fatalf("read notifications: %v", err)
	}
	return items
}

func TestDismissedDisputeRestoresThePriorState(t *testing.T) {
	f := newResolutionFixture(t)
	anchored := f.event(t, provenance.StatusDisputed, true)
	pending := f.event(t, provenance.StatusDisputed, false)
	superseded := f.event(t, provenance.StatusSuperseded, true)
	id := f.dispute(t, models.ActivityCompletionClaimed)
	if err := f.db.Model(&models.ConservationActivity{}).Where("id = ?", f.activityID).
		Update("status", models.ActivityDisputed).Error; err != nil {
		t.Fatalf("dispute the activity: %v", err)
	}

	out, err := f.svc.ResolveDispute(context.Background(), id, f.managerID, "dismissed", "records reconciled against the plot ledger")
	if err != nil {
		t.Fatalf("resolve: %v", err)
	}
	if out.Status != "resolved" || out.ResolvedAt == nil || out.ResolvedBy != f.managerID {
		t.Fatalf("unexpected resolved row: %+v", out)
	}
	if got := f.eventStatus(t, anchored); got != provenance.StatusAnchored {
		t.Fatalf("a confirmed disputed event became %q", got)
	}
	if got := f.eventStatus(t, pending); got != provenance.StatusPending {
		t.Fatalf("an unconfirmed disputed event became %q", got)
	}
	if got := f.eventStatus(t, superseded); got != provenance.StatusSuperseded {
		t.Fatalf("a superseded event was rewritten to %q", got)
	}
	if got := f.activityStatus(t); got != models.ActivityCompletionClaimed {
		t.Fatalf("expected the prior status back, got %q", got)
	}
	notes := f.notificationsFor(t, f.managerID, "dispute_resolved")
	if len(notes) != 1 || notes[0].Data == "" {
		t.Fatalf("expected one resolution notification, got %+v", notes)
	}
}

func TestUpheldDisputeLeavesTheRecordDisputed(t *testing.T) {
	f := newResolutionFixture(t)
	event := f.event(t, provenance.StatusDisputed, true)
	id := f.dispute(t, models.ActivityCompletionClaimed)
	if _, err := f.svc.ResolveDispute(context.Background(), id, f.managerID, "upheld", "the monitor count could not be corroborated"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	if got := f.eventStatus(t, event); got != provenance.StatusDisputed {
		t.Fatalf("an upheld dispute must not restore the event, got %q", got)
	}
	if got := f.activityStatus(t); got != models.ActivityCompletionClaimed {
		t.Fatalf("an upheld dispute must not restore the activity, got %q", got)
	}
}

func TestDisputeIsResolvedOnce(t *testing.T) {
	f := newResolutionFixture(t)
	id := f.dispute(t, models.ActivityMonitoring)
	if _, err := f.svc.ResolveDispute(context.Background(), id, f.managerID, "upheld", "x"); err != nil {
		t.Fatalf("first resolve: %v", err)
	}
	if _, err := f.svc.ResolveDispute(context.Background(), id, f.managerID, "dismissed", "y"); !errors.Is(err, ErrClosed) {
		t.Fatalf("expected ErrClosed on a second resolution, got %v", err)
	}
	if _, err := f.svc.ResolveDispute(context.Background(), uuid.NewString(), f.managerID, "upheld", "y"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected ErrNotFound for an unknown dispute, got %v", err)
	}
	if _, err := f.svc.ResolveDispute(context.Background(), f.dispute(t, ""), f.managerID, "accepted", "y"); err == nil {
		t.Fatal("an outcome outside upheld/dismissed must be rejected")
	}
	if _, err := f.svc.ResolveDispute(context.Background(), f.dispute(t, ""), f.managerID, "upheld", "  "); err == nil {
		t.Fatal("an empty resolution must be rejected")
	}
}

func TestLegacyDisputeWithoutCapturedStatusFallsBackToTheEvents(t *testing.T) {
	f := newResolutionFixture(t)
	f.event(t, provenance.StatusDisputed, true)
	id := f.dispute(t, "")
	if _, err := f.svc.ResolveDispute(context.Background(), id, f.managerID, "dismissed", "restored from the anchored event"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	if got := f.activityStatus(t); got != models.ActivityCompletionClaimed {
		t.Fatalf("an anchored event should restore completion_claimed, got %q", got)
	}

	f2 := newResolutionFixture(t)
	id2 := f2.dispute(t, "")
	if _, err := f2.svc.ResolveDispute(context.Background(), id2, f2.managerID, "dismissed", "nothing was ever anchored"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	// Nothing was ever anchored, so the only defensible fallback is the field stage.
	if got := f2.activityStatus(t); got != models.ActivityMonitoring {
		t.Fatalf("expected the monitoring fallback, got %q", got)
	}
}

func (f *resolutionFixture) correction(t *testing.T) string {
	t.Helper()
	correction := models.Correction{ID: uuid.NewString(), ActivityID: f.activityID,
		PreviousEventID: uuid.NewString(), Reason: "missing geo-tagged photos", RequestedBy: f.managerID,
		Status: "open", CreatedAt: time.Now().UTC()}
	if err := f.db.Create(&correction).Error; err != nil {
		t.Fatalf("correction: %v", err)
	}
	return correction.ID
}

func (f *resolutionFixture) request(t *testing.T, status string) string {
	t.Helper()
	request := models.VerificationRequest{ID: uuid.NewString(), ActivityID: f.activityID,
		VerifierID: uuid.NewString(), Status: status, RequestedAt: time.Now().UTC(), UpdatedAt: time.Now().UTC()}
	if err := f.db.Create(&request).Error; err != nil {
		t.Fatalf("request: %v", err)
	}
	return request.ID
}

func TestSatisfiedCorrectionReopensTheRequest(t *testing.T) {
	f := newResolutionFixture(t)
	requestID := f.request(t, "corrections_requested")
	id := f.correction(t)

	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "satisfied", "photos resubmitted with geo-tags"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	var request models.VerificationRequest
	if err := f.db.First(&request, "id = ?", requestID).Error; err != nil {
		t.Fatalf("read request: %v", err)
	}
	// in_review keeps the same verifier on the item, which is who asked for the fix.
	if request.Status != "in_review" || request.DecidedAt != nil {
		t.Fatalf("expected the request back in review with no decision, got %+v", request)
	}
	if got := f.activityStatus(t); got != models.ActivityAwaitingVerification {
		t.Fatalf("expected awaiting_verification, got %q", got)
	}
	if notes := f.notificationsFor(t, f.managerID, "correction_resolved"); len(notes) != 1 {
		t.Fatalf("expected one correction notification, got %+v", notes)
	}
}

func TestWithdrawnCorrectionLeavesTheQueueAlone(t *testing.T) {
	f := newResolutionFixture(t)
	requestID := f.request(t, "corrections_requested")
	id := f.correction(t)
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "withdrawn", "the verifier duplicated the request"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	var request models.VerificationRequest
	if err := f.db.First(&request, "id = ?", requestID).Error; err != nil {
		t.Fatalf("read request: %v", err)
	}
	if request.Status != "corrections_requested" {
		t.Fatalf("a withdrawn correction moved the request to %q", request.Status)
	}
	var correction models.Correction
	if err := f.db.First(&correction, "id = ?", id).Error; err != nil {
		t.Fatalf("read correction: %v", err)
	}
	if correction.Status != "withdrawn" || correction.Resolution == "" {
		t.Fatalf("unexpected correction row: %+v", correction)
	}
}

func TestSatisfiedCorrectionWithoutAnOpenRequestRollsBack(t *testing.T) {
	f := newResolutionFixture(t)
	id := f.correction(t)
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "satisfied", "resubmitted"); err == nil {
		t.Fatal("expected a rejection when nothing is waiting on the corrections")
	}
	var correction models.Correction
	if err := f.db.First(&correction, "id = ?", id).Error; err != nil {
		t.Fatalf("read correction: %v", err)
	}
	if correction.Status != "open" {
		t.Fatalf("the correction was closed even though the transaction failed: %+v", correction)
	}
	if got := f.activityStatus(t); got != models.ActivityCompletionClaimed {
		t.Fatalf("a failed resolution moved the activity to %q", got)
	}
}

func TestCorrectionResolutionValidation(t *testing.T) {
	f := newResolutionFixture(t)
	id := f.correction(t)
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "satisfied", ""); err == nil {
		t.Fatal("an empty resolution must be rejected")
	}
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "upheld", "x"); err == nil {
		t.Fatal("a dispute outcome must not resolve a correction")
	}
	if _, err := f.svc.ResolveCorrection(context.Background(), uuid.NewString(), f.managerID, "withdrawn", "x"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected ErrNotFound, got %v", err)
	}
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "withdrawn", "duplicate"); err != nil {
		t.Fatalf("resolve: %v", err)
	}
	if _, err := f.svc.ResolveCorrection(context.Background(), id, f.managerID, "withdrawn", "again"); !errors.Is(err, ErrClosed) {
		t.Fatalf("expected ErrClosed on a second resolution, got %v", err)
	}
}
