package provenance

import (
	"context"
	"errors"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/notifications"
	"github.com/google/uuid"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

// stubChain answers only the calls this feature makes. Embedding the interface means a
// future method added to chain.Adapter does not silently make every fixture here a
// revoker: plainChain below is the "cannot publish" case and stays that way.
type stubChain struct {
	chain.Adapter
	network     string
	revokes     []chain.RevokeRequest
	revokeErr   error
	revokeTxRef string
	readResults map[string]chain.Revocation
	readErr     error
	readCalls   int
}

func (s *stubChain) Mode() string    { return "iota" }
func (s *stubChain) Network() string { return s.network }

func (s *stubChain) RevokeAnchor(_ context.Context, req chain.RevokeRequest) (chain.RevokeResult, error) {
	if s.revokeErr != nil {
		return chain.RevokeResult{}, s.revokeErr
	}
	s.revokes = append(s.revokes, req)
	return chain.RevokeResult{
		ObjectID: req.ObjectID, TransactionRef: s.revokeTxRef, Network: s.network,
	}, nil
}

func (s *stubChain) ReadRevocation(_ context.Context, objectID string) (chain.Revocation, error) {
	s.readCalls++
	if s.readErr != nil {
		return chain.Revocation{}, s.readErr
	}
	return s.readResults[objectID], nil
}

// plainChain has no revocation capability at all, which is the sandbox case.
type plainChain struct{ chain.Adapter }

func (plainChain) Mode() string    { return "sandbox" }
func (plainChain) Network() string { return "sandbox" }

type revokeFixture struct {
	db         *gorm.DB
	svc        *Service
	stub       *stubChain
	managerID  string
	activityID string
	projectID  string
}

func newRevokeFixture(t *testing.T, adapter chain.Adapter) *revokeFixture {
	t.Helper()
	dsn := "file:" + filepath.Join(t.TempDir(), "revoke.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	stub, _ := adapter.(*stubChain)
	if stub == nil {
		stub = &stubChain{network: "testnet", readResults: map[string]chain.Revocation{}}
	}
	if stub.readResults == nil {
		stub.readResults = map[string]chain.Revocation{}
	}
	if stub.network == "" {
		stub.network = "testnet"
	}
	svc := NewService(db, adapter, "")
	svc.SetNotifier(notifications.NewService(db))

	now := time.Now().UTC()
	f := &revokeFixture{db: db, svc: svc, stub: stub, managerID: uuid.NewString(),
		activityID: uuid.NewString(), projectID: uuid.NewString()}
	if err := db.Create(&models.User{ID: f.managerID, Email: "pm@example.co.ke", PasswordHash: "x",
		DisplayName: "Manager", Role: "project_manager", Status: "active",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("manager: %v", err)
	}
	if err := db.Create(&models.ConservationProject{ID: f.projectID, Name: "Mnarani Flats",
		ManagerID: f.managerID, MethodologyID: uuid.NewString(), Status: "active",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("project: %v", err)
	}
	if err := db.Create(&models.ConservationActivity{ID: f.activityID, ProjectID: f.projectID,
		PlotID: uuid.NewString(), ManagerID: f.managerID, ActivityType: "planting",
		Title: "Long rains planting", Status: "verified", ReportingPeriodStart: now.Add(-72 * time.Hour),
		ReportingPeriodEnd: now, MethodologyVersion: "1.0", Measurements: datatypes.JSON([]byte("{}")),
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("activity: %v", err)
	}
	return f
}

func (f *revokeFixture) event(t *testing.T, status, objectID string) models.ProvenanceEvent {
	t.Helper()
	event := models.ProvenanceEvent{ID: uuid.NewString(), ActivityID: f.activityID,
		ClaimType: models.ClaimCompletion, Version: 1, Commitment: uuid.NewString(),
		CanonicalJSON: datatypes.JSON([]byte("{}")), IssuerDID: "did:iota:tester",
		Status: status, Network: "testnet", ObjectID: objectID,
		TransactionRef: "0xtx" + objectID, CreatedAt: time.Now().UTC()}
	if status == StatusAnchored {
		now := time.Now().UTC()
		event.ConfirmedAt = &now
	}
	if err := f.db.Create(&event).Error; err != nil {
		t.Fatalf("event: %v", err)
	}
	return event
}

func (f *revokeFixture) reload(t *testing.T, id string) models.ProvenanceEvent {
	t.Helper()
	var event models.ProvenanceEvent
	if err := f.db.First(&event, "id = ?", id).Error; err != nil {
		t.Fatalf("read event: %v", err)
	}
	return event
}

func (f *revokeFixture) notes(t *testing.T, kind string) []models.Notification {
	t.Helper()
	var items []models.Notification
	if err := f.db.Where("user_id = ? AND type = ?", f.managerID, kind).Find(&items).Error; err != nil {
		t.Fatalf("read notifications: %v", err)
	}
	return items
}

func TestRevokePublishesToTheLedger(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeTxRef: "0xrevoke123"}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject1")

	out, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "the plot ledger contradicts the count")
	if err != nil {
		t.Fatalf("revoke: %v", err)
	}
	if out.Status != StatusRevoked || out.RevokedAt == nil {
		t.Fatalf("unexpected revoked row: %+v", out)
	}
	if out.RevokeTxRef != "0xrevoke123" || out.RevokeError != "" {
		t.Fatalf("publication outcome wrong: %+v", out)
	}
	if RevocationState(out) != RevocationPublished {
		t.Fatalf("expected published, got %q", RevocationState(out))
	}
	if len(stub.revokes) != 1 || stub.revokes[0].ObjectID != "0xobject1" || stub.revokes[0].EventID != event.ID {
		t.Fatalf("the adapter was called with %+v", stub.revokes)
	}
	if stub.revokes[0].Reason != "the plot ledger contradicts the count" {
		t.Fatalf("the reason did not reach the adapter: %+v", stub.revokes[0])
	}
	notes := f.notes(t, "anchor_revoked")
	if len(notes) != 1 || notes[0].Data == "" {
		t.Fatalf("expected one revocation notification, got %+v", notes)
	}
	view := f.svc.View(out, "manager")
	if view.Revocation != RevocationPublished || view.RevokedAt == nil {
		t.Fatalf("the feed projection hides the revocation: %+v", view)
	}
	if !strings.Contains(view.Detail, "testnet") {
		t.Fatalf("a published revocation should name the ledger, got %q", view.Detail)
	}
}

func TestRevokeWithoutChainSupportStaysUnpublished(t *testing.T) {
	f := newRevokeFixture(t, plainChain{})
	event := f.event(t, StatusAnchored, "sandbox-anchor-1")

	out, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "duplicate submission")
	if err != nil {
		t.Fatalf("revoke: %v", err)
	}
	if out.Status != StatusRevoked {
		t.Fatalf("the local retraction must still apply, got %q", out.Status)
	}
	if out.RevokeTxRef != "" || !strings.Contains(out.RevokeError, "cannot publish") {
		t.Fatalf("an unsupported adapter was reported as published: %+v", out)
	}
	if RevocationState(out) != RevocationUnpublished {
		t.Fatalf("expected unpublished, got %q", RevocationState(out))
	}
	// The detail must not imply the ledger knows.
	detail := detailFor(out, "sandbox")
	if !strings.Contains(detail, "has not been told") {
		t.Fatalf("misleading revocation detail: %q", detail)
	}
	status, err := f.svc.AnchorStatus(event.ID)
	if err != nil {
		t.Fatalf("status: %v", err)
	}
	if status.Revocation != RevocationUnpublished || status.RevokedAt == "" {
		t.Fatalf("the anchor status omits the revocation: %+v", status)
	}
}

func TestRevokePublicationFailureIsRecordedNotHidden(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeErr: errors.New("admin cap object not owned by this address")}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject2")

	out, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "counts were inflated")
	if err != nil {
		t.Fatalf("a failed publication must not fail the retraction: %v", err)
	}
	if out.Status != StatusRevoked || out.RevokeTxRef != "" {
		t.Fatalf("unexpected row: %+v", out)
	}
	if !strings.Contains(out.RevokeError, "admin cap") {
		t.Fatalf("the adapter error was swallowed: %q", out.RevokeError)
	}
}

func TestRevokeValidationAndLifecycle(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeTxRef: "0xrevoke"}
	f := newRevokeFixture(t, stub)

	if _, err := f.svc.Revoke(context.Background(), uuid.NewString(), f.managerID, "x"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected ErrNotFound, got %v", err)
	}
	if _, err := f.svc.Revoke(context.Background(), f.event(t, StatusPending, "").ID, f.managerID, "x"); !errors.Is(err, ErrNotRevocable) {
		t.Fatalf("a pending event was never anchored and must not be revocable, got %v", err)
	}
	if _, err := f.svc.Revoke(context.Background(), f.event(t, StatusFailed, "").ID, f.managerID, "x"); !errors.Is(err, ErrNotRevocable) {
		t.Fatalf("a failed event must not be revocable, got %v", err)
	}
	var invalid *domain.Error
	if _, err := f.svc.Revoke(context.Background(), f.event(t, StatusAnchored, "0xobject3").ID, f.managerID, "   "); !errors.As(err, &invalid) {
		t.Fatalf("an empty reason must be a validation error, got %v", err)
	}

	revocable := f.event(t, StatusSuperseded, "0xobject4")
	if _, err := f.svc.Revoke(context.Background(), revocable.ID, f.managerID, "superseded version also retracted"); err != nil {
		t.Fatalf("a superseded anchor stays citable and must be revocable: %v", err)
	}
	if _, err := f.svc.Revoke(context.Background(), revocable.ID, f.managerID, "again"); !errors.Is(err, ErrAlreadyRevoked) {
		t.Fatalf("expected ErrAlreadyRevoked on a second pass, got %v", err)
	}
	// One publication for the successful retraction; the rejected attempts above and the
	// duplicate here must never reach the ledger.
	if len(stub.revokes) != 1 {
		t.Fatalf("unexpected chain calls: %+v", stub.revokes)
	}
}

func TestReconcileRetriesAnUnpublishedRevocation(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeErr: errors.New("rpc timeout")}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject5")
	if _, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "retracted"); err != nil {
		t.Fatalf("revoke: %v", err)
	}

	stub.revokeErr = nil
	stub.revokeTxRef = "0xreconciled"
	handled, err := f.svc.ReconcileRevocations(context.Background())
	if err != nil {
		t.Fatalf("reconcile: %v", err)
	}
	if handled != 1 {
		t.Fatalf("expected the stuck revocation to be retried, got %d", handled)
	}
	out := f.reload(t, event.ID)
	if out.RevokeTxRef != "0xreconciled" || out.RevokeError != "" {
		t.Fatalf("the retry did not clear the failure: %+v", out)
	}
	if RevocationState(out) != RevocationPublished {
		t.Fatalf("expected published after the retry, got %q", RevocationState(out))
	}
}

func TestReconcileKeepsFailingRevocationVisible(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeErr: errors.New("executor offline")}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject6")
	if _, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "retracted"); err != nil {
		t.Fatalf("revoke: %v", err)
	}

	handled, err := f.svc.ReconcileRevocations(context.Background())
	if err != nil {
		t.Fatalf("reconcile: %v", err)
	}
	if handled != 0 {
		t.Fatalf("a still-failing publication was counted as handled")
	}
	out := f.reload(t, event.ID)
	if !strings.Contains(out.RevokeError, "executor offline") || out.RevokeTxRef != "" {
		t.Fatalf("the retry error was lost: %+v", out)
	}
}

func TestReconcileDiscoversARevocationPublishedElsewhere(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeTxRef: "0xneverused", readResults: map[string]chain.Revocation{
		"0xobject7": {Published: true, TransactionRef: "0xexternal", EventID: "event-7"},
	}}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject7")

	if _, err := f.svc.ReconcileRevocations(context.Background()); err != nil {
		t.Fatalf("reconcile: %v", err)
	}
	out := f.reload(t, event.ID)
	if out.Status != StatusRevoked || out.RevokeTxRef != "0xexternal" || out.RevokedAt == nil {
		t.Fatalf("a chain-side revocation was not picked up: %+v", out)
	}
	if len(stub.revokes) != 0 {
		t.Fatalf("discovery must not publish anything: %+v", stub.revokes)
	}
	// It is now revoked, so the next pass does not read it again as a candidate.
	before := stub.readCalls
	if _, err := f.svc.ReconcileRevocations(context.Background()); err != nil {
		t.Fatalf("second reconcile: %v", err)
	}
	if stub.readCalls != before {
		t.Fatalf("a revoked event was scanned again (%d -> %d reads)", before, stub.readCalls)
	}
}

func TestReconcileLeavesAnIntactAnchorAlone(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeTxRef: "0xrevoke"}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject8")
	// No entry in readResults means no AnchorRevoked event exists for it.

	handled, err := f.svc.ReconcileRevocations(context.Background())
	if err != nil {
		t.Fatalf("reconcile: %v", err)
	}
	if handled != 0 {
		t.Fatalf("an intact anchor was rewritten")
	}
	if got := f.reload(t, event.ID); got.Status != StatusAnchored || got.RevokedAt != nil {
		t.Fatalf("an intact anchor changed: %+v", got)
	}
}

func TestReconcileIsANoOpWithoutRevocationSupport(t *testing.T) {
	f := newRevokeFixture(t, plainChain{})
	f.event(t, StatusAnchored, "sandbox-anchor-2")
	handled, err := f.svc.ReconcileRevocations(context.Background())
	if err != nil {
		t.Fatalf("reconcile: %v", err)
	}
	if handled != 0 {
		t.Fatalf("a sandbox adapter retried a publication it cannot make: %d", handled)
	}
	// The contract this test protects: an adapter without the Revoker method set must
	// never be treated as able to publish or read a revocation.
	if _, ok := chain.Adapter(plainChain{}).(chain.Revoker); ok {
		t.Fatal("plainChain unexpectedly implements chain.Revoker")
	}
	if f.stub.readCalls != 0 {
		t.Fatalf("a sandbox adapter queried the chain: %+v", f.stub)
	}
}

func TestRevocationForObject(t *testing.T) {
	stub := &stubChain{network: "testnet", revokeTxRef: "0xrevoke9"}
	f := newRevokeFixture(t, stub)
	event := f.event(t, StatusAnchored, "0xobject9")
	if _, ok := f.svc.RevocationForObject("0xobject9"); ok {
		t.Fatal("an intact anchor reported a revocation")
	}
	if _, ok := f.svc.RevocationForObject(""); ok {
		t.Fatal("an empty object id must resolve to nothing")
	}
	if _, err := f.svc.Revoke(context.Background(), event.ID, f.managerID, "retracted"); err != nil {
		t.Fatalf("revoke: %v", err)
	}
	found, ok := f.svc.RevocationForObject("0xobject9")
	if !ok {
		t.Fatal("the published revocation is invisible to the proof report")
	}
	if !found.Published || found.TxRef != "0xrevoke9" || found.Reason != "retracted" {
		t.Fatalf("unexpected revocation record: %+v", found)
	}
}

func TestRevocationRunLoopReturnsForAnUnsupportedAdapter(t *testing.T) {
	dsn := "file:" + filepath.Join(t.TempDir(), "loop.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	svc := NewService(db, plainChain{}, "")
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		svc.RevocationRunLoop(ctx, time.Millisecond)
		close(done)
	}()
	select {
	case <-done:
		cancel()
	case <-time.After(2 * time.Second):
		cancel()
		t.Fatal("the loop kept running for an adapter that cannot publish a revocation")
	}
}
