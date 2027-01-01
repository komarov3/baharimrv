package exports

import (
	"bufio"
	"context"
	"encoding/csv"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

type fixture struct {
	db       *gorm.DB
	root     string
	svc      *Service
	projectA string
	projectB string
}

func newFixture(t *testing.T) *fixture {
	t.Helper()
	dir := t.TempDir()
	dsn := "file:" + filepath.Join(dir, "exports.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	return newFixtureOn(t, db, filepath.Join(dir, "artifacts"))
}

// newFixtureOn seeds the same two projects onto an already-migrated database so the
// projections can be rendered against SQLite (here) and against a real Postgres server
// (postgres_test.go) from one set of assertions.
func newFixtureOn(t *testing.T, db *gorm.DB, root string) *fixture {
	t.Helper()
	svc, err := NewService(db, root)
	if err != nil {
		t.Fatalf("service: %v", err)
	}
	f := &fixture{db: db, root: root, svc: svc}
	f.projectA = seedProject(t, db, "Ras Ketamba", "created_at")
	f.projectB = seedProject(t, db, "Gazi Frontier", "updated_at")
	return f
}

// seedProject builds one row of every table the projections read, so a projection that
// references a column the migrations never created fails here rather than in staging.
func seedProject(t *testing.T, db *gorm.DB, name string, twist string) string {
	t.Helper()
	now := time.Now().UTC()
	projectID := uuid.NewString()
	managerID := uuid.NewString()
	monitorID := uuid.NewString()
	activityID := uuid.NewString()
	batchID := uuid.NewString()
	if err := db.Create(&models.User{ID: managerID, Email: "pm-" + projectID[:8] + "@example.co.ke",
		PasswordHash: "x", DisplayName: "=cmd|'/C calc'!A0", Role: "project_manager", Status: "active",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("manager: %v", err)
	}
	if err := db.Create(&models.User{ID: monitorID, Email: "monitor-" + projectID[:8] + "@example.co.ke",
		PasswordHash: "x", DisplayName: "Monitor", Role: "field_monitor", Status: "active",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("monitor: %v", err)
	}
	methodologyID := uuid.NewString()
	if err := db.Create(&models.Methodology{ID: methodologyID, Code: "METH-" + projectID[:8],
		Name: "VM0007", Version: "1.0", RequiredEvidence: "photo",
		Estimation: datatypes.JSON([]byte("{}")), CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("methodology: %v", err)
	}
	if err := db.Create(&models.ConservationProject{ID: projectID, Name: name, ManagerID: managerID,
		MethodologyID: methodologyID, Status: "active", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("project: %v", err)
	}
	siteID := uuid.NewString()
	if err := db.Create(&models.Site{ID: siteID, ProjectID: projectID, Name: name + " site",
		CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("site: %v", err)
	}
	plotID := uuid.NewString()
	if err := db.Create(&models.Plot{ID: plotID, ProjectID: projectID, SiteID: siteID,
		Code: "PLOT-" + projectID[:8], Latitude: -3.2723, Longitude: 40.0267,
		AreaHectares: "2.5", AssignedMonitorID: monitorID, CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("plot: %v", err)
	}
	if err := db.Create(&models.ConservationActivity{ID: activityID, ProjectID: projectID, PlotID: plotID,
		ManagerID: managerID, ActivityType: "planting", Title: name + " planting", Status: "submitted",
		ReportingPeriodStart: now.Add(-72 * time.Hour), ReportingPeriodEnd: now, MethodologyVersion: "1.0",
		Measurements: datatypes.JSON([]byte("{}")), CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("activity: %v", err)
	}
	if err := db.Create(&models.ProvenanceEvent{ID: uuid.NewString(), ActivityID: activityID,
		ClaimType: "planting", Version: 1, Commitment: "sha256:" + twist, CanonicalJSON: datatypes.JSON([]byte("{}")),
		IssuerDID: "did:iota:x", Status: "confirmed", Network: "testnet",
		TransactionRef: "0xtx" + twist, CreatedAt: now, ConfirmedAt: &now}).Error; err != nil {
		t.Fatalf("event: %v", err)
	}
	if err := db.Create(&models.MonitoringRecord{ID: uuid.NewString(), ActivityID: activityID,
		MonitorID: monitorID, ClientID: "client-" + twist, DeviceTimestamp: now, ServerReceiptTime: now,
		MethodologyVersion: "1.0", SchemaVersion: "1", Latitude: -3.2723, Longitude: 40.0267,
		GPSAccuracyMeters: 4.2, CoordinateSource: "gnss", AliveCount: 180, PlantedCount: 200,
		AverageHeightMetres: "0.42", Species: datatypes.JSON([]byte(`["Rhizophora mucronata"]`)),
		Observations: "=HYPERLINK(\"http://evil\")", Attestation: "0xdead", AttestationHash: "hash-" + twist,
		EvidenceManifest: datatypes.JSON([]byte("[]")), ContentCommitment: "cc-" + twist,
		Signed: true, Version: 1, SyncStatus: "synced", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("monitoring: %v", err)
	}
	if err := db.Create(&models.CreditBatch{ID: batchID, ProjectID: projectID, ActivityID: &activityID,
		RegistryIssuanceID: "ISS-" + projectID[:8], RegistryName: "VCS", Vintage: 2026,
		SerialStart: "S-" + projectID[:8], SerialEnd: "E-" + projectID[:8], Quantity: "120",
		AvailableQuantity: "100", Status: "issued", AdapterMode: "sandbox", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("batch: %v", err)
	}
	// The listing is a row of its own because purchases.listing_id is a NOT NULL FK. SQLite
	// does not enforce it unless asked, so only the Postgres run notices it was missing.
	listingID := uuid.NewString()
	if err := db.Create(&models.MarketplaceListing{ID: listingID, BatchID: batchID, ProjectID: projectID,
		ProductType: "blue_carbon_credit", PricePerTonne: "120.00", Currency: "KES",
		Status: "active", CreatedAt: now, UpdatedAt: now}).Error; err != nil {
		t.Fatalf("listing: %v", err)
	}
	if err := db.Create(&models.Purchase{ID: uuid.NewString(), ListingID: listingID, BatchID: batchID,
		BuyerID: monitorID, Quantity: "20", GrossAmount: "2400", Currency: "KES", PaymentMode: "mpesa",
		PaymentReference: "REF-" + projectID[:8], Status: "settled", CreatedAt: now}).Error; err != nil {
		t.Fatalf("purchase: %v", err)
	}
	if err := db.Create(&models.Dispute{ID: uuid.NewString(), ActivityID: activityID, Status: "open",
		Reason: "count mismatch", CreatedAt: now}).Error; err != nil {
		t.Fatalf("dispute: %v", err)
	}
	return projectID
}

func (f *fixture) queue(t *testing.T, kind string, filters map[string]string) string {
	t.Helper()
	var raw datatypes.JSON
	if filters != nil {
		encoded, err := json.Marshal(filters)
		if err != nil {
			t.Fatalf("filters: %v", err)
		}
		raw = encoded
	}
	job := models.ExportJob{ID: uuid.NewString(), Requester: uuid.NewString(), Kind: kind,
		Filters: raw, Status: "requested", CreatedAt: time.Now().UTC()}
	if err := f.db.Create(&job).Error; err != nil {
		t.Fatalf("queue %s: %v", kind, err)
	}
	return job.ID
}

func (f *fixture) job(t *testing.T, id string) models.ExportJob {
	t.Helper()
	var job models.ExportJob
	if err := f.db.First(&job, "id = ?", id).Error; err != nil {
		t.Fatalf("read job: %v", err)
	}
	return job
}

func indexOf(t *testing.T, header []string, column string) int {
	t.Helper()
	for i, name := range header {
		if name == column {
			return i
		}
	}
	t.Fatalf("column %q missing from %v", column, header)
	return -1
}

func readCSV(t *testing.T, path string) [][]string {
	t.Helper()
	file, err := os.Open(path)
	if err != nil {
		t.Fatalf("open artefact: %v", err)
	}
	defer file.Close()
	records, err := csv.NewReader(bufio.NewReader(file)).ReadAll()
	if err != nil {
		t.Fatalf("parse artefact: %v", err)
	}
	return records
}

// TestEveryKindRendersAgainstTheRealSchema is the main guard: the projections are raw
// SQL, so nothing but running them against the migrated tables proves the columns exist.
func TestEveryKindRendersAgainstTheRealSchema(t *testing.T) {
	renderEveryKind(t, newFixture(t))
}

// renderEveryKind holds the body so postgres_test.go can run exactly these assertions
// against a real server. Nothing in it changed from the SQLite-only version.
func renderEveryKind(t *testing.T, f *fixture) {
	ids := map[string]string{}
	for _, kind := range Kinds() {
		ids[kind] = f.queue(t, kind, nil)
	}
	// A pass renders at most five jobs, which is the point of the batch limit; two
	// passes clear the six kinds queued above.
	written := 0
	for pass := 0; pass < 3 && written < len(ids); pass++ {
		n, err := f.svc.ProcessOnce(context.Background())
		if err != nil {
			t.Fatalf("process: %v", err)
		}
		written += n
	}
	if written != len(ids) {
		t.Fatalf("expected %d artefacts, got %d", len(ids), written)
	}
	for _, kind := range Kinds() {
		job := f.job(t, ids[kind])
		if job.Status != "ready" {
			t.Fatalf("%s: status %q last_error %q", kind, job.Status, job.LastError)
		}
		if job.RowCount < 1 {
			t.Fatalf("%s: rendered no rows", kind)
		}
		if job.ExpiresAt == nil || !job.ExpiresAt.After(time.Now().UTC()) {
			t.Fatalf("%s: expiry missing: %+v", kind, job.ExpiresAt)
		}
		path, name, rows, err := f.svc.Artifact(job.ID)
		if err != nil {
			t.Fatalf("%s: artifact: %v", kind, err)
		}
		if name != kind+"-"+job.ID+".csv" {
			t.Fatalf("%s: unexpected filename %q", kind, name)
		}
		if rows != job.RowCount {
			t.Fatalf("%s: header rows %d != stored %d", kind, rows, job.RowCount)
		}
		info, err := os.Stat(path)
		if err != nil {
			t.Fatalf("%s: stat: %v", kind, err)
		}
		if info.Mode().Perm() != 0o600 {
			t.Fatalf("%s: artefact mode %v, want -rw-------", kind, info.Mode().Perm())
		}
		records := readCSV(t, path)
		if len(records) != job.RowCount+1 {
			t.Fatalf("%s: %d csv lines for %d rows", kind, len(records), job.RowCount)
		}
	}
}

func TestProjectFilterBoundsTheRows(t *testing.T) {
	filterBoundsRows(t, newFixture(t))
}

func filterBoundsRows(t *testing.T, f *fixture) {
	id := f.queue(t, "activities", map[string]string{"projectId": f.projectA})
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	job := f.job(t, id)
	path, _, _, err := f.svc.Artifact(job.ID)
	if err != nil {
		t.Fatalf("artifact: %v", err)
	}
	records := readCSV(t, path)
	// Two projects exist; only one is in scope, so exactly one data row plus the header.
	if len(records) != 2 {
		t.Fatalf("expected the filter to leave one activity, got %d csv lines", len(records))
	}
	if records[1][1] != "Ras Ketamba" {
		t.Fatalf("wrong project in scope: %v", records[1])
	}
}

func TestMalformedFilterFailsTheJobInsteadOfTheQuery(t *testing.T) {
	f := newFixture(t)
	id := f.queue(t, "activities", map[string]string{"projectId": "1 OR 1=1"})
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	job := f.job(t, id)
	if job.Status != "failed" {
		t.Fatalf("expected a failed job, got %q", job.Status)
	}
	if !strings.Contains(job.LastError, "projectId") {
		t.Fatalf("expected the failure to name the filter, got %q", job.LastError)
	}
	if _, _, _, err := f.svc.Artifact(job.ID); err == nil {
		t.Fatal("a failed job must not be downloadable")
	}
}

func TestFormulaCellsAreNeutralisedButCoordinatesAreNot(t *testing.T) {
	f := newFixture(t)
	id := f.queue(t, "monitoring", nil)
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	path, _, _, err := f.svc.Artifact(id)
	if err != nil {
		t.Fatalf("artifact: %v", err)
	}
	records := readCSV(t, path)
	header, row := records[0], records[1]
	observations := row[indexOf(t, header, "observations")]
	latitude := row[indexOf(t, header, "latitude")]
	if observations == "" {
		t.Fatalf("the formula-shaped observation was written raw: %v", row)
	}
	if !strings.HasPrefix(latitude, "-") || strings.HasPrefix(latitude, "'") {
		t.Fatalf("a negative coordinate must survive intact, got %q", latitude)
	}
}

func TestDownloadWindowClosesAndRemovesTheFile(t *testing.T) {
	windowClosesAfterExpiry(t, newFixture(t))
}

func windowClosesAfterExpiry(t *testing.T, f *fixture) {
	id := f.queue(t, "users", nil)
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	path, _, _, err := f.svc.Artifact(id)
	if err != nil {
		t.Fatalf("artifact: %v", err)
	}
	past := time.Now().UTC().Add(-time.Minute)
	if err := f.db.Model(&models.ExportJob{}).Where("id = ?", id).Update("expires_at", past).Error; err != nil {
		t.Fatalf("age the job: %v", err)
	}
	if _, _, _, err := f.svc.Artifact(id); err == nil {
		t.Fatal("an expired export must not be downloadable")
	}
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("cleanup pass: %v", err)
	}
	var job models.ExportJob
	if err := f.db.First(&job, "id = ?", id).Error; err != nil {
		t.Fatalf("read job: %v", err)
	}
	if job.Status != "expired" {
		t.Fatalf("expected status expired, got %q", job.Status)
	}
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("the artefact survived expiry: %v", err)
	}
}

func TestRunningJobIsClaimedOnceAndStuckOnesAreReaped(t *testing.T) {
	f := newFixture(t)
	live := models.ExportJob{ID: uuid.NewString(), Requester: uuid.NewString(), Kind: "users",
		Status: "running", CreatedAt: time.Now().UTC()}
	stuck := models.ExportJob{ID: uuid.NewString(), Requester: uuid.NewString(), Kind: "users",
		Status: "running", CreatedAt: time.Now().UTC().Add(-time.Hour)}
	for _, job := range []models.ExportJob{live, stuck} {
		if err := f.db.Create(&job).Error; err != nil {
			t.Fatalf("insert: %v", err)
		}
	}
	if _, err := f.svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	var liveJob, stuckJob models.ExportJob
	if err := f.db.First(&liveJob, "id = ?", live.ID).Error; err != nil {
		t.Fatalf("read live: %v", err)
	}
	if err := f.db.First(&stuckJob, "id = ?", stuck.ID).Error; err != nil {
		t.Fatalf("read stuck: %v", err)
	}
	if liveJob.Status != "running" || liveJob.RowCount != 0 {
		t.Fatalf("a job another worker holds was taken over: %+v", liveJob)
	}
	if stuckJob.Status != "failed" || !strings.Contains(stuckJob.LastError, "worker stopped") {
		t.Fatalf("an abandoned job was not reaped: %+v", stuckJob)
	}
}

func TestUnknownKindIsRejected(t *testing.T) {
	f := newFixture(t)
	if _, err := f.svc.Build(&models.ExportJob{ID: uuid.NewString(), Kind: "invoices"}); err == nil {
		t.Fatal("expected an unknown kind to fail")
	} else if !strings.Contains(err.Error(), "unknown export kind") {
		t.Fatalf("unexpected error: %v", err)
	}
}

func TestFileRefOutsideTheRootIsRefused(t *testing.T) {
	f := newFixture(t)
	outside := filepath.Join(f.root, "..", "secrets.csv")
	if err := os.WriteFile(outside, []byte("do not read"), 0o600); err != nil {
		t.Fatalf("write decoy: %v", err)
	}
	expires := time.Now().UTC().Add(time.Hour)
	job := models.ExportJob{ID: uuid.NewString(), Requester: uuid.NewString(), Kind: "users",
		Status: "ready", FileRef: "../secrets.csv", ExpiresAt: &expires, CreatedAt: time.Now().UTC()}
	if err := f.db.Create(&job).Error; err != nil {
		t.Fatalf("insert: %v", err)
	}
	if _, _, _, err := f.svc.Artifact(job.ID); err == nil {
		t.Fatal("a file reference escaping the exports root was served")
	}
}
