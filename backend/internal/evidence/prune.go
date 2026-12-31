package evidence

import (
	"context"
	"errors"
	"io/fs"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"gorm.io/gorm"
)

// scratchPrefix is what Put names an in-flight upload. A process killed between
// the write and the rename leaves one behind, and nothing can read it back.
const scratchPrefix = ".upload-"

const (
	// defaultRetention floors the grace window: sweeping with no retention would
	// race an upload that has written its bytes but not yet its row.
	defaultRetention = 24 * time.Hour
	// defaultPruneInterval is how often RunLoop sweeps when the caller has no
	// opinion.
	defaultPruneInterval = 6 * time.Hour

	// One pass looks at at most pruneEntryBudget stored entries and unlinks at
	// most pruneDeleteBudget of them. The walk bound keeps the loop responsive on
	// a large root; the unlink bound means a wrong reference query cannot empty the
	// evidence store in one tick — whatever is left waits for the next pass.
	pruneEntryBudget  = 20000
	pruneDeleteBudget = 500
)

// PruneCounts is what one sweep did, in the shape the loop logs and a test pins.
type PruneCounts struct {
	Referenced  int   `json:"referenced"`  // objects a live row still points at
	Scratch     int   `json:"scratch"`     // abandoned uploads removed
	Blobs       int   `json:"blobs"`       // objects no row points at, removed
	Directories int   `json:"directories"` // scope directories left empty and removed
	Rows        int64 `json:"rows"`        // evidence rows removed together with their owner
	StaleRows   int64 `json:"staleRows"`   // rows whose owner is gone but which a proof still resolves
	Bytes       int64 `json:"bytes"`       // bytes reclaimed
	Deferred    int   `json:"deferred"`    // orphans inside the grace window or past the unlink budget
}

// Pruner removes blobs no row references any more. It reads the same tables the
// API reads, so "referenced" means reachable by a client, not recent.
type Pruner struct {
	store     *Store
	db        *gorm.DB
	retention time.Duration
	now       func() time.Time
}

// NewPruner sweeps store against db. retention is how long an object with no row
// may survive a sweep, and it has to stay comfortably above the gap between
// Put writing the bytes and the caller inserting the row.
func NewPruner(store *Store, db *gorm.DB, retention time.Duration) *Pruner {
	if retention <= 0 {
		retention = defaultRetention
	}
	return &Pruner{store: store, db: db, retention: retention, now: func() time.Time { return time.Now().UTC() }}
}

// RunLoop sweeps until ctx ends. One pass runs at once so orphans left by a crash
// do not wait out a whole interval after a restart.
func (p *Pruner) RunLoop(ctx context.Context, interval time.Duration) {
	if interval <= 0 {
		interval = defaultPruneInterval
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for {
		counts, err := p.PruneOrphans(ctx, p.now().UTC().Add(-p.retention))
		switch {
		case err != nil && ctx.Err() == nil:
			slog.Error("evidence prune pass failed", "error", err)
		case counts.Blobs+counts.Scratch > 0 || counts.Rows > 0:
			slog.Info("evidence pruned", "blobs", counts.Blobs, "scratch", counts.Scratch,
				"rows", counts.Rows, "directories", counts.Directories, "bytes", counts.Bytes,
				"deferred", counts.Deferred)
		}
		if counts.StaleRows > 0 {
			slog.Warn("evidence rows outlived their monitoring records", "rows", counts.StaleRows)
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

// PruneOrphans drops evidence rows whose activity is gone, then removes every
// file under the root that no row references and that predates olderThan. It is
// bounded by the budgets above and returns what it managed to do.
func (p *Pruner) PruneOrphans(ctx context.Context, olderThan time.Time) (PruneCounts, error) {
	var counts PruneCounts
	rows, stale, err := p.dropOrphanedRows(ctx, olderThan)
	if err != nil {
		return counts, err
	}
	counts.Rows, counts.StaleRows = rows, stale

	referenced, err := p.references(ctx)
	if err != nil {
		return counts, err
	}
	scopes, err := os.ReadDir(p.store.root)
	if err != nil {
		return counts, err
	}
	budget, unlinks := pruneEntryBudget, pruneDeleteBudget
	for _, scope := range scopes {
		if ctx.Err() != nil {
			return counts, ctx.Err()
		}
		if budget <= 0 {
			return counts, nil
		}
		if !scope.IsDir() {
			continue
		}
		dir := filepath.Join(p.store.root, scope.Name())
		// A scope name comes from a record or activity ID, or from an operator
		// placing a directory by hand. Anything that could not have been written
		// by Put is left alone rather than walked.
		if !isSafeSegment(scope.Name()) {
			continue
		}
		entries, readErr := os.ReadDir(dir)
		if readErr != nil {
			if errors.Is(readErr, fs.ErrNotExist) {
				continue
			}
			return counts, readErr
		}
		budget -= len(entries)
		for _, entry := range entries {
			if entry.IsDir() || !isSafeSegment(entry.Name()) {
				continue
			}
			info, infoErr := entry.Info()
			if infoErr != nil || !info.Mode().IsRegular() {
				continue
			}
			uri := p.store.uri(filepath.Join(dir, entry.Name()))
			scratch := strings.HasPrefix(entry.Name(), scratchPrefix)
			if !scratch && referenced[uri] {
				counts.Referenced++
				continue
			}
			if info.ModTime().After(olderThan) {
				counts.Deferred++
				continue
			}
			// The budget is spent on candidates that actually qualify, so a
			// directory full of referenced objects cannot consume it.
			if unlinks <= 0 {
				counts.Deferred++
				continue
			}
			if removeErr := p.store.Delete(uri); removeErr != nil {
				if !errors.Is(removeErr, fs.ErrNotExist) {
					return counts, removeErr
				}
				continue
			}
			unlinks--
			counts.Bytes += info.Size()
			if scratch {
				counts.Scratch++
			} else {
				counts.Blobs++
			}
		}
		if remaining, statErr := os.ReadDir(dir); statErr == nil && len(remaining) == 0 {
			if removeErr := os.Remove(dir); removeErr == nil {
				counts.Directories++
			}
		}
	}
	return counts, nil
}

// Release removes a blob the caller has just stopped referencing, but only while
// no row still names the same path. It belongs on the code path that overwrites a
// storage URI; without it a replaced object is unreachable bytes forever.
func (p *Pruner) Release(ctx context.Context, uri string) error {
	path, ok := p.store.resolve(uri)
	if !ok {
		return nil
	}
	referenced, err := p.references(ctx)
	if err != nil {
		return err
	}
	if referenced[p.store.uri(path)] {
		return nil
	}
	return p.store.Delete(uri)
}

// references is every URI the live rows point at, normalised the way Put writes
// them so a hand-edited row still protects its file.
func (p *Pruner) references(ctx context.Context) (map[string]bool, error) {
	referenced := make(map[string]bool)
	for _, source := range referenceSources {
		var uris []string
		if err := p.db.WithContext(ctx).Model(source.model).Where(source.column+" <> ''").
			Pluck(source.column, &uris).Error; err != nil {
			return nil, err
		}
		for _, uri := range uris {
			if path, ok := p.store.resolve(uri); ok {
				referenced[p.store.uri(path)] = true
			}
		}
	}
	return referenced, nil
}

// referenceSources are the columns whose values keep a stored object reachable.
// A new column that stores an evidence URI has to be listed here, or the sweep
// deletes live files.
var referenceSources = []struct {
	model  any
	column string
}{
	{&models.EvidenceObject{}, "storage_uri"},
	{&models.ActivityEvidence{}, "storage_uri"},
	{&models.ProjectDocument{}, "stored_uri"},
	{&models.CreditBatch{}, "certificate_uri"},
}

// dropOrphanedRows removes activity photos whose activity is gone: they are
// reachable only through that activity, so nothing can ask for them again.
//
// Monitoring evidence rows are counted and left in place even when their record
// is gone. A proof bundle resolves public manifest entries against
// evidence_objects by sha256 rather than by record, so the row is what keeps an
// already-issued proof renderable, and no application path deletes monitoring
// records — a row outliving its record means someone edited the database, which
// is a thing an operator should see rather than have swept away.
func (p *Pruner) dropOrphanedRows(ctx context.Context, olderThan time.Time) (removed, stale int64, err error) {
	activities := p.db.WithContext(ctx).Model(&models.ConservationActivity{}).Select("id")
	var orphans []models.ActivityEvidence
	if err := p.db.WithContext(ctx).Where("created_at < ?", olderThan).
		Where("activity_id NOT IN (?)", activities).Find(&orphans).Error; err != nil {
		return 0, 0, err
	}
	for _, object := range orphans {
		if err := p.db.WithContext(ctx).Delete(&models.ActivityEvidence{}, "id = ?", object.ID).Error; err != nil {
			return removed, stale, err
		}
		removed++
	}
	records := p.db.WithContext(ctx).Model(&models.MonitoringRecord{}).Select("id")
	if err := p.db.WithContext(ctx).Model(&models.EvidenceObject{}).Where("created_at < ?", olderThan).
		Where("monitoring_record_id NOT IN (?)", records).Count(&stale).Error; err != nil {
		return removed, 0, err
	}
	return removed, stale, nil
}
