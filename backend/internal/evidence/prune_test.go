package evidence

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"gorm.io/driver/sqlite"
	"gorm.io/gorm"
	"gorm.io/gorm/logger"
)

type sweepFixture struct {
	t      *testing.T
	store  *Store
	db     *gorm.DB
	pruner *Pruner
	root   string
}

func newSweepFixture(t *testing.T) *sweepFixture {
	t.Helper()
	root := t.TempDir()
	store, err := NewStore(root, 1<<20)
	if err != nil {
		t.Fatalf("new store: %v", err)
	}
	name := "file:evidence_prune_" + strings.ReplaceAll(t.Name(), "/", "_") + "?mode=memory&cache=shared"
	db, err := gorm.Open(sqlite.Open(name), &gorm.Config{Logger: logger.Discard, TranslateError: true})
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	if err := db.AutoMigrate(&models.ConservationActivity{}, &models.ActivityEvidence{},
		&models.MonitoringRecord{}, &models.EvidenceObject{}, &models.ProjectDocument{},
		&models.CreditBatch{}); err != nil {
		t.Fatalf("migrate: %v", err)
	}
	t.Cleanup(func() {
		if handle, err := db.DB(); err == nil {
			_ = handle.Close()
		}
	})
	return &sweepFixture{t: t, store: store, db: db, pruner: NewPruner(store, db, time.Hour), root: store.Root()}
}

// put stores payload the same way an upload does, so the URI under test is the one a
// row would really carry.
func (f *sweepFixture) put(scope, fileID, payload string) string {
	f.t.Helper()
	digest := sha256.Sum256([]byte(payload))
	uri, _, _, err := f.store.Put(scope, fileID, hex.EncodeToString(digest[:]), strings.NewReader(payload))
	if err != nil {
		f.t.Fatalf("put %s/%s: %v", scope, fileID, err)
	}
	return uri
}

// age moves a stored file back so it falls outside the retention window. Files the
// sweep could remove are the ones a crash or a replacement abandoned long ago.
func (f *sweepFixture) age(uri string, age time.Duration) {
	f.t.Helper()
	path, ok := f.store.resolve(uri)
	if !ok {
		f.t.Fatalf("%q is not a stored file", uri)
	}
	stamp := time.Now().Add(-age)
	if err := os.Chtimes(path, stamp, stamp); err != nil {
		f.t.Fatalf("age %s: %v", path, err)
	}
}

func (f *sweepFixture) path(uri string) string {
	f.t.Helper()
	path, _ := f.store.resolve(uri)
	return path
}

func (f *sweepFixture) exists(path string) bool {
	f.t.Helper()
	_, err := os.Stat(path)
	return err == nil
}

func (f *sweepFixture) monitor(id, uri string) {
	f.t.Helper()
	if err := f.db.Create(&models.EvidenceObject{
		ID: id, MonitoringRecordID: "record-of-" + id, Kind: "photo", StorageURI: uri,
		SHA256: id, MediaType: "image/jpeg", AccessClass: "restricted",
		CapturedAt: time.Now().UTC(), CreatedAt: time.Now().UTC().Add(-48 * time.Hour),
	}).Error; err != nil {
		f.t.Fatalf("store evidence object %s: %v", id, err)
	}
}

func TestSweepKeepsReferencedObjectsAndDropsUnreferencedOnes(t *testing.T) {
	f := newSweepFixture(t)
	kept := f.put("record-1", "kept.png", "bytes a row still names")
	f.age(kept, 2*time.Hour)
	f.monitor("kept-row", kept)

	orphan := f.put("record-1", "orphan.png", "bytes whose row never landed")
	f.age(orphan, 2*time.Hour)

	// An upload that has written its file but not yet committed its row is inside the
	// grace window and must survive the pass that runs during it.
	young := f.put("record-1", "young.png", "bytes still being committed")

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Referenced != 1 || counts.Blobs != 1 || counts.Deferred != 1 {
		t.Fatalf("unexpected counts: %+v", counts)
	}
	if counts.Bytes != int64(len("bytes whose row never landed")) {
		t.Fatalf("bytes reclaimed %d, want the orphan alone", counts.Bytes)
	}
	if !f.exists(f.path(kept)) {
		t.Error("referenced object was removed")
	}
	if f.exists(f.path(orphan)) {
		t.Error("unreferenced object survived the sweep")
	}
	if !f.exists(f.path(young)) {
		t.Error("object inside the retention window was removed")
	}
}

func TestSweepRemovesAbandonedUploadsAndTheScopeLeftBehind(t *testing.T) {
	f := newSweepFixture(t)
	directory := filepath.Join(f.root, "activity-crashed")
	if err := os.MkdirAll(directory, 0o750); err != nil {
		t.Fatalf("prepare scope: %v", err)
	}
	scratch := filepath.Join(directory, ".upload-abandoned")
	if err := os.WriteFile(scratch, []byte("half an upload"), 0o600); err != nil {
		t.Fatalf("write scratch: %v", err)
	}
	stamp := time.Now().Add(-2 * time.Hour)
	if err := os.Chtimes(scratch, stamp, stamp); err != nil {
		t.Fatalf("age scratch: %v", err)
	}
	// A scratch file being written right now has a fresh mtime; removing it would
	// corrupt a live upload.
	live := filepath.Join(directory, ".upload-in-flight")
	if err := os.WriteFile(live, []byte("half an upload"), 0o600); err != nil {
		t.Fatalf("create scratch: %v", err)
	}

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Scratch != 1 || counts.Deferred != 1 || counts.Directories != 0 {
		t.Fatalf("unexpected counts: %+v", counts)
	}
	if _, err := os.Stat(scratch); !errors.Is(err, fs.ErrNotExist) {
		t.Error("abandoned upload survived the sweep")
	}
	if !f.exists(live) {
		t.Error("in-flight upload was removed")
	}
	if !f.exists(directory) {
		t.Error("scope directory removed while it still held a file")
	}

	// Once the last file in a scope goes, the empty directory goes with it.
	if err := os.Remove(live); err != nil {
		t.Fatalf("remove scratch: %v", err)
	}
	counts, err = f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("second prune: %v", err)
	}
	if counts.Directories != 1 {
		t.Fatalf("expected the empty scope to be removed, counts %+v", counts)
	}
	if f.exists(directory) {
		t.Error("empty scope directory remained")
	}
}

func TestSweepDeletesPhotosWhoseActivityIsGoneAndCountsStaleEvidence(t *testing.T) {
	f := newSweepFixture(t)
	if err := f.db.Create(&models.ConservationActivity{
		ID: "act-1", ProjectID: "project-1", PlotID: "plot-1", ManagerID: "user-1",
		ActivityType: "planting", Status: "completed", MethodologyVersion: "v1",
	}).Error; err != nil {
		t.Fatalf("store activity: %v", err)
	}
	served := f.put("activity-act-1", "photo.jpg", "a photo on a live activity")
	f.age(served, 2*time.Hour)
	if err := f.db.Create(&models.ActivityEvidence{
		ID: "ae-1", ActivityID: "act-1", Kind: "photo", StorageURI: served, SHA256: "ae-1",
		MediaType: "image/jpeg", SizeBytes: 21, CreatedAt: time.Now().UTC().Add(-2 * time.Hour),
	}).Error; err != nil {
		t.Fatalf("store photo: %v", err)
	}
	lost := f.put("activity-act-2", "orphan.jpg", "a photo whose activity was deleted")
	f.age(lost, 2*time.Hour)
	if err := f.db.Create(&models.ActivityEvidence{
		ID: "ae-2", ActivityID: "act-2", Kind: "photo", StorageURI: lost, SHA256: "ae-2",
		MediaType: "image/jpeg", SizeBytes: 23, CreatedAt: time.Now().UTC().Add(-2 * time.Hour),
	}).Error; err != nil {
		t.Fatalf("store orphan photo: %v", err)
	}
	stale := f.put("record-9", "public.jpg", "public evidence an issued proof still resolves")
	f.age(stale, 2*time.Hour)
	if err := f.db.Create(&models.EvidenceObject{
		ID: "eo-1", MonitoringRecordID: "record-deleted", Kind: "photo", StorageURI: stale,
		SHA256: "eo-1", MediaType: "image/jpeg", AccessClass: "public",
		CapturedAt: time.Now().UTC(), CreatedAt: time.Now().UTC().Add(-2 * time.Hour),
	}).Error; err != nil {
		t.Fatalf("store monitoring evidence: %v", err)
	}

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Rows != 1 || counts.StaleRows != 1 || counts.Blobs != 1 {
		t.Fatalf("unexpected counts: %+v", counts)
	}
	if f.exists(f.path(lost)) {
		t.Error("photo of a deleted activity kept its bytes")
	}
	if !f.exists(f.path(served)) || !f.exists(f.path(stale)) {
		t.Error("reachable evidence was removed")
	}
	var photos []models.ActivityEvidence
	if err := f.db.Find(&photos).Error; err != nil {
		t.Fatalf("read photos: %v", err)
	}
	if len(photos) != 1 || photos[0].ID != "ae-1" {
		t.Fatalf("orphaned photo rows survived: %+v", photos)
	}
	var reachable int64
	if err := f.db.Model(&models.EvidenceObject{}).Where("id = ?", "eo-1").Count(&reachable).Error; err != nil {
		t.Fatalf("count evidence: %v", err)
	}
	if reachable != 1 {
		t.Error("monitoring evidence was deleted even though a proof resolves it by hash")
	}
}

func TestSweepProtectsAFileNamedByAnyOfTheReferencingTables(t *testing.T) {
	f := newSweepFixture(t)
	shared := f.put("credit-certificates", "certificate.pdf", "one file, several owners")
	f.age(shared, 2*time.Hour)
	if err := f.db.Create(&models.CreditBatch{
		ID: "batch-1", ProjectID: "project-1", RegistryIssuanceID: "reg-1", RegistryName: "VCS",
		Vintage: 2026, SerialStart: "1", SerialEnd: "2", Quantity: "1", AvailableQuantity: "1",
		Status: "issued", AdapterMode: "sandbox", CertificateURI: shared,
	}).Error; err != nil {
		t.Fatalf("store batch: %v", err)
	}
	if err := f.db.Create(&models.ProjectDocument{
		ID: "doc-1", ProjectID: "project-1", Kind: "plan", Name: "plan.pdf", Status: "current",
		Version: "1", SHA256: "doc-1", StoredURI: shared,
	}).Error; err != nil {
		t.Fatalf("store document: %v", err)
	}

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Blobs != 0 || !f.exists(f.path(shared)) {
		t.Fatalf("a file named by a live row was removed: counts %+v", counts)
	}
}

func TestReleaseDropsAReplacedObjectOnlyOnceTheLastRowLetsGo(t *testing.T) {
	f := newSweepFixture(t)
	ctx := context.Background()
	shared := f.put("credit-certificates", "first.pdf", "a certificate uploaded twice")
	replacement := f.put("credit-certificates", "second.pdf", "the newer upload")
	for _, batch := range []struct{ id, uri string }{{"batch-1", shared}, {"batch-2", shared}} {
		if err := f.db.Create(&models.CreditBatch{
			ID: batch.id, ProjectID: "project-1", RegistryIssuanceID: "reg-" + batch.id,
			RegistryName: "VCS", Vintage: 2026, SerialStart: batch.id, SerialEnd: batch.id,
			Quantity: "1", AvailableQuantity: "1", Status: "issued", AdapterMode: "sandbox",
			CertificateURI: batch.uri,
		}).Error; err != nil {
			t.Fatalf("store batch: %v", err)
		}
	}
	if err := f.db.Model(&models.CreditBatch{}).Where("id = ?", "batch-1").
		Update("certificate_uri", replacement).Error; err != nil {
		t.Fatalf("replace certificate: %v", err)
	}
	if err := f.pruner.Release(ctx, shared); err != nil {
		t.Fatalf("release: %v", err)
	}
	if !f.exists(f.path(shared)) {
		t.Fatal("a still-referenced object was unlinked while another row named it")
	}
	if err := f.db.Model(&models.CreditBatch{}).Where("id = ?", "batch-2").
		Update("certificate_uri", "").Error; err != nil {
		t.Fatalf("clear certificate: %v", err)
	}
	if err := f.pruner.Release(ctx, shared); err != nil {
		t.Fatalf("release after the last owner: %v", err)
	}
	if f.exists(f.path(shared)) {
		t.Error("a replaced object with no row left on disk")
	}
	if !f.exists(f.path(replacement)) {
		t.Error("the replacement object was removed")
	}
}

func TestSweepRefusesNamesItDidNotWriteAndPathsOutsideTheRoot(t *testing.T) {
	f := newSweepFixture(t)
	ctx := context.Background()

	// Neither of these can come out of Put, so the sweep walks past them instead of
	// guessing that an unexpected name under the root is its own.
	strangeScope := filepath.Join(f.root, "record-4")
	if err := os.MkdirAll(strangeScope, 0o750); err != nil {
		t.Fatalf("prepare scope: %v", err)
	}
	strange := filepath.Join(strangeScope, "a photo.jpg")
	if err := os.WriteFile(strange, []byte("not an evidence object"), 0o600); err != nil {
		t.Fatalf("write stranger: %v", err)
	}
	nested := filepath.Join(f.root, "record-4", "nested")
	if err := os.MkdirAll(nested, 0o750); err != nil {
		t.Fatalf("prepare nested: %v", err)
	}
	stamp := time.Now().Add(-2 * time.Hour)
	if err := os.Chtimes(strange, stamp, stamp); err != nil {
		t.Fatalf("age stranger: %v", err)
	}
	if _, err := f.pruner.PruneOrphans(ctx, time.Now().UTC().Add(-time.Hour)); err != nil {
		t.Fatalf("prune: %v", err)
	}
	if !f.exists(strange) || !f.exists(nested) {
		t.Error("the sweep removed something Put could not have written")
	}

	elsewhere := t.TempDir()
	victim := filepath.Join(elsewhere, "unrelated.png")
	if err := os.WriteFile(victim, []byte("someone else's file"), 0o600); err != nil {
		t.Fatalf("write victim: %v", err)
	}
	// A hand-edited row can name any absolute path. Resolving it must stay inside the
	// root, whether it arrives through Release or straight at the store.
	for _, uri := range []string{"file://" + victim, uriScheme + f.root + "/../escape.png"} {
		if err := f.pruner.Release(ctx, uri); err != nil {
			t.Fatalf("release %q: %v", uri, err)
		}
		if err := f.store.Delete(uri); !errors.Is(err, ErrUnknownFile) {
			t.Fatalf("store refused %q with %v, want ErrUnknownFile", uri, err)
		}
	}
	if !f.exists(victim) {
		t.Fatal("a file outside the evidence root was deleted")
	}
}

func TestReferencedURIsAreNormalisedBeforeTheyProtectAFile(t *testing.T) {
	f := newSweepFixture(t)
	uri := f.put("record-5", "blob.png", "bytes named by a sloppy row")
	f.age(uri, 2*time.Hour)
	path := f.path(uri)
	f.monitor("sloppy-row", uriScheme+filepath.Dir(path)+"/./"+filepath.Base(path))

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Referenced != 1 || counts.Blobs != 0 {
		t.Fatalf("a redundant path segment stopped the row from protecting its file: %+v", counts)
	}
	if !f.exists(path) {
		t.Fatal("the referenced file was unlinked")
	}
}

func TestPrunePassIsBoundedSoAWrongQueryCannotEmptyTheStore(t *testing.T) {
	f := newSweepFixture(t)
	// Nothing references these, so an unbounded pass would remove all of them at once.
	scope := filepath.Join(f.root, "record-6")
	if err := os.MkdirAll(scope, 0o750); err != nil {
		t.Fatalf("prepare scope: %v", err)
	}
	stamp := time.Now().Add(-2 * time.Hour)
	paths := make([]string, 0, pruneDeleteBudget+5)
	for index := range pruneDeleteBudget + 5 {
		path := filepath.Join(scope, fmt.Sprintf("blob-%04d.png", index))
		if err := os.WriteFile(path, []byte("orphan"), 0o600); err != nil {
			t.Fatalf("write %s: %v", path, err)
		}
		if err := os.Chtimes(path, stamp, stamp); err != nil {
			t.Fatalf("age %s: %v", path, err)
		}
		paths = append(paths, path)
	}

	counts, err := f.pruner.PruneOrphans(context.Background(), time.Now().UTC().Add(-time.Hour))
	if err != nil {
		t.Fatalf("prune: %v", err)
	}
	if counts.Blobs != pruneDeleteBudget {
		t.Fatalf("pass removed %d objects, want the budget of %d", counts.Blobs, pruneDeleteBudget)
	}
	if counts.Deferred != 5 {
		t.Fatalf("deferred %d, want the overflow of the budget", counts.Deferred)
	}
	remaining := 0
	for _, path := range paths {
		if f.exists(path) {
			remaining++
		}
	}
	if remaining != 5 {
		t.Fatalf("%d objects left on disk, want the 5 the budget deferred", remaining)
	}
}

func TestNewPrunerRefusesToSweepWithoutARetentionWindow(t *testing.T) {
	f := newSweepFixture(t)
	if got := NewPruner(f.store, f.db, 0).retention; got != defaultRetention {
		t.Fatalf("zero retention became %v, want the documented default %v", got, defaultRetention)
	}
	if got := NewPruner(f.store, f.db, -time.Minute).retention; got != defaultRetention {
		t.Fatalf("negative retention became %v, want the documented default", got)
	}
}
