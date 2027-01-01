-- PARITY: 000005_jahazi_integration.sql created this index in the Postgres set only, so every
-- SQLite database - development, self-hosted, single-file - matched fulfilment on a full scan.
-- Recorded as its own paired change because schema_migrations stores a filename with no checksum,
-- which means editing 000005 in place would never reach a database that already applied it.
-- scripts/check-migration-parity.py applies both sets from zero and diffs the result. This pair is
-- what keeps the from-zero and the already-migrated paths identical.
CREATE INDEX IF NOT EXISTS idx_restoration_requests_matched_activity_id
    ON restoration_requests (matched_activity_id) WHERE matched_activity_id IS NOT NULL;
