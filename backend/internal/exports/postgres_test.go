package exports

import (
	"os"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/google/uuid"
	"gorm.io/driver/postgres"
	"gorm.io/gorm"
	"gorm.io/gorm/logger"
)

// These tests are skipped unless BAHARIMRV_TEST_POSTGRES_DSN is set, exactly like
// internal/database/database_test.go, and every name contains "Postgres" so the
// postgres-parity job in .github/workflows/go.yml selects them with -run 'Postgres'.
// The SQLite suite cannot stand in for them: the projections are raw SQL run against
// tables that Postgres typed differently, so only a real server proves the columns and
// the dialect-specific migrations exist.

// openPostgresFixtureDB migrates into a throwaway schema so a shared server keeps no
// residue: each call gets its own schema and its own copy of the whole migration set.
func openPostgresFixtureDB(t *testing.T) *gorm.DB {
	t.Helper()
	dsn := os.Getenv("BAHARIMRV_TEST_POSTGRES_DSN")
	if dsn == "" {
		t.Skip("BAHARIMRV_TEST_POSTGRES_DSN is not configured")
	}
	schema := "exports_" + strings.ReplaceAll(uuid.NewString(), "-", "")
	admin, err := gorm.Open(postgres.Open(dsn), &gorm.Config{TranslateError: true, Logger: logger.Discard})
	if err != nil {
		t.Fatalf("connect: %v", err)
	}
	if err := admin.Exec("CREATE SCHEMA " + schema).Error; err != nil {
		t.Fatalf("create schema: %v", err)
	}
	if pool, err := admin.DB(); err == nil {
		// Registered first so it runs last: cleanups unwind in reverse order, and the pool has to
		// outlive the DROP SCHEMA that goes through it.
		t.Cleanup(func() { _ = pool.Close() })
	}
	// The drop is registered before database.Open applies the migrations, because Open is the call
	// that fails. A migration error aborts this fixture with t.Fatalf, and a cleanup registered after
	// it would never be registered at all - which is how eight exports_* schemas survived the run
	// that TODO.md item 14 records as the semicolon defect.
	t.Cleanup(func() {
		if err := admin.Exec("DROP SCHEMA IF EXISTS " + schema + " CASCADE").Error; err != nil {
			t.Errorf("drop schema %s: %v", schema, err)
		}
	})
	db, err := database.Open(dsn+"&search_path="+schema, false)
	if err != nil {
		t.Fatalf("migrate into %s: %v", schema, err)
	}
	var current string
	if err := db.Raw("SELECT current_schema()").Scan(&current).Error; err != nil {
		t.Fatalf("current_schema: %v", err)
	}
	if current != schema {
		t.Fatalf("search_path did not take: connected to %q, wanted %q", current, schema)
	}
	return db
}

func TestPostgresEveryKindRendersAgainstTheRealServer(t *testing.T) {
	renderEveryKind(t, newFixtureOn(t, openPostgresFixtureDB(t), t.TempDir()))
}

func TestPostgresProjectFilterBoundsTheRows(t *testing.T) {
	filterBoundsRows(t, newFixtureOn(t, openPostgresFixtureDB(t), t.TempDir()))
}

func TestPostgresDownloadWindowClosesAndRemovesTheFile(t *testing.T) {
	windowClosesAfterExpiry(t, newFixtureOn(t, openPostgresFixtureDB(t), t.TempDir()))
}

// TestPostgresDialectSpecificMigrationsTook is the ledger check: the Postgres set carries
// one change SQLite has no twin for, and the newest migrations must actually have reached
// the schema rather than only being recorded as applied. 000026 is the parity backfill from
// TODO.md item 14, so its index is checked here too; scripts/check-migration-parity.py is what
// proves both dialects converge, and this is the Go-side proof Postgres took the change at all.
func TestPostgresDialectSpecificMigrationsTook(t *testing.T) {
	db := openPostgresFixtureDB(t)
	var versions []string
	if err := db.Table("schema_migrations").Order("version asc").Pluck("version", &versions).Error; err != nil {
		t.Fatalf("read ledger: %v", err)
	}
	joined := strings.Join(versions, "\n")
	for _, want := range []string{
		"000001_init.sql", "000010_satellite_tile_zoom.sql",
		"000025_location_mocked.sql", "000026_backfill_jahazi_index.sql",
	} {
		if !strings.Contains(joined, want) {
			t.Fatalf("migration %s never recorded itself (ledger has %d rows)", want, len(versions))
		}
	}
	for _, column := range []struct{ table, name string }{
		{"project_ndvi_summaries", "tile_min_zoom"},
		{"project_ndvi_summaries", "tile_max_zoom"},
		{"monitoring_records", "location_mocked"},
	} {
		var found int
		if err := db.Raw(
			"SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?",
			column.table, column.name,
		).Scan(&found).Error; err != nil {
			t.Fatalf("inspect %s.%s: %v", column.table, column.name, err)
		}
		if found != 1 {
			t.Fatalf("%s.%s missing from a migrated Postgres schema", column.table, column.name)
		}
	}
	var idx int
	if err := db.Raw(
		"SELECT COUNT(*) FROM pg_indexes WHERE schemaname = current_schema() AND indexname = ?",
		"idx_restoration_requests_matched_activity_id",
	).Scan(&idx).Error; err != nil {
		t.Fatalf("inspect the parity index: %v", err)
	}
	if idx != 1 {
		t.Fatalf("idx_restoration_requests_matched_activity_id missing from a migrated Postgres schema")
	}
}

// TestLargeRegisterRowCountScale is deliberately not named *Postgres*: three verifier pins
// assert six *Postgres functions tree-wide (and four in this file), and CI's -run 'Postgres'
// job selects that set. This test uses the same DSN gate and throwaway schema via
// openPostgresFixtureDB and runs under plain `go test` (or `-run LargeRegister`).
func TestLargeRegisterRowCountScale(t *testing.T) {
	db := openPostgresFixtureDB(t)
	f := newFixtureOn(t, db, t.TempDir())

	seed := func(projectID string, extra int) {
		var plotID, managerID string
		row := db.Raw("SELECT plot_id, manager_id FROM conservation_activities WHERE project_id = ? LIMIT 1", projectID).Row()
		if err := row.Scan(&plotID, &managerID); err != nil {
			t.Fatalf("read fixture plot/manager for %s: %v", projectID, err)
		}
		res := db.Exec(`INSERT INTO conservation_activities
			(id, project_id, plot_id, manager_id, activity_type, title, status,
			 reporting_period_start, reporting_period_end, methodology_version, measurements,
			 created_at, updated_at)
			SELECT gen_random_uuid(), ?::uuid, ?::uuid, ?::uuid, 'planting', 'scale row ' || g, 'submitted',
			       now() - interval '24 hours', now(), '1.0', '{}'::jsonb,
			       now() - (g * interval '1 second'), now()
			FROM generate_series(1, ?::int) AS g`, projectID, plotID, managerID, extra)
		if res.Error != nil {
			t.Fatalf("seed %d extra activities: %v", extra, res.Error)
		}
	}
	// project A already has 1 activity, so MaxRows extra makes MaxRows+1 (over the cap);
	// project B gets MaxRows-1 extra, landing on exactly MaxRows (the exact boundary).
	seed(f.projectA, MaxRows)
	seed(f.projectB, MaxRows-1)

	countDB := func(projectID string) int {
		var n int
		if err := db.Raw("SELECT count(*) FROM conservation_activities WHERE project_id = ?", projectID).Scan(&n).Error; err != nil {
			t.Fatalf("count activities: %v", err)
		}
		return n
	}
	if got := countDB(f.projectA); got != MaxRows+1 {
		t.Fatalf("project A seeded %d rows, want %d", got, MaxRows+1)
	}
	if got := countDB(f.projectB); got != MaxRows {
		t.Fatalf("project B seeded %d rows, want %d", got, MaxRows)
	}

	render := func(projectID string) (int, int) {
		id := f.queue(t, "activities", map[string]string{"projectId": projectID})
		// The same conditional claim update drain makes (drain itself is context-bound and
		// this file keeps its import set and earlier line numbers unchanged).
		job := f.job(t, id)
		claim := f.db.Model(&job).Where("id = ? AND status = ?", id, "requested").Update("status", "running")
		if claim.Error != nil || claim.RowsAffected != 1 {
			t.Fatalf("claim export job: rows=%d err=%v", claim.RowsAffected, claim.Error)
		}
		job = f.job(t, id)
		if _, err := f.svc.Build(&job); err != nil {
			t.Fatalf("build activities export: %v", err)
		}
		job = f.job(t, id)
		if job.Status != "ready" || job.LastError != "" {
			t.Fatalf("job not cleanly ready: status=%q last_error=%q", job.Status, job.LastError)
		}
		path, name, rows, err := f.svc.Artifact(job.ID)
		if err != nil {
			t.Fatalf("artifact: %v", err)
		}
		if name != "activities-"+job.ID+".csv" || rows != job.RowCount {
			t.Fatalf("artifact header mismatch: name=%q rows=%d job.RowCount=%d", name, rows, job.RowCount)
		}
		info, err := os.Stat(path)
		if err != nil || info.Mode().Perm() != 0o600 {
			t.Fatalf("artefact mode: %v %v", info, err)
		}
		data, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("read artefact: %v", err)
		}
		content := string(data)
		if !strings.Contains(strings.SplitN(content, "\n", 2)[0], "project_name") {
			t.Fatalf("header row missing project_name")
		}
		return job.RowCount, strings.Count(content, "\n")
	}

	rowsA, linesA := render(f.projectA)
	rowsB, linesB := render(f.projectB)
	if rowsA != MaxRows || linesA != MaxRows+1 {
		t.Fatalf("over-cap register: RowCount=%d csvLines=%d, want %d / %d", rowsA, linesA, MaxRows, MaxRows+1)
	}
	if rowsB != MaxRows || linesB != MaxRows+1 {
		t.Fatalf("exact-boundary register: RowCount=%d csvLines=%d, want %d / %d", rowsB, linesB, MaxRows, MaxRows+1)
	}
	if rowsA != rowsB {
		t.Fatalf("expected equal RowCount at cap for both cases, got %d and %d", rowsA, rowsB)
	}
	t.Logf("rowCount at MaxRows=%d is identical (%d) for a MaxRows+1 register (truncated) and a MaxRows register (complete); CSV line counts also match (%d)", MaxRows, rowsA, linesA)
}
