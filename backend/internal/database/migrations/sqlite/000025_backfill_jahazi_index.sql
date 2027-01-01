-- PARITY: twin of postgres/000026_backfill_jahazi_index.sql, and the reason the SQLite set now has
-- an index it never had. SQLite has accepted a partial WHERE clause on CREATE INDEX since 3.8.0,
-- so the predicate is carried across rather than dropped.
CREATE INDEX IF NOT EXISTS idx_restoration_requests_matched_activity_id
    ON restoration_requests (matched_activity_id) WHERE matched_activity_id IS NOT NULL;
