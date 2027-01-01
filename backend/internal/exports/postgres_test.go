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
		t.Cleanup(func() { _ = pool.Close() })
	}
	db, err := database.Open(dsn+"&search_path="+schema, false)
	if err != nil {
		t.Fatalf("migrate into %s: %v", schema, err)
	}
	t.Cleanup(func() {
		if err := db.Exec("DROP SCHEMA " + schema + " CASCADE").Error; err != nil {
			t.Errorf("drop schema %s: %v", schema, err)
		}
	})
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
// one change SQLite has no twin for, and the newest migration must actually have reached
// the schema rather than only being recorded as applied.
func TestPostgresDialectSpecificMigrationsTook(t *testing.T) {
	db := openPostgresFixtureDB(t)
	var versions []string
	if err := db.Table("schema_migrations").Order("version asc").Pluck("version", &versions).Error; err != nil {
		t.Fatalf("read ledger: %v", err)
	}
	joined := strings.Join(versions, "\n")
	for _, want := range []string{"000001_init.sql", "000010_satellite_tile_zoom.sql", "000025_location_mocked.sql"} {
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
}
