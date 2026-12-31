-- Disputes and corrections could be opened but never closed: nothing wrote
-- resolved_at, and a dismissed dispute had no record of the activity status it
-- displaced, so the activity stayed "disputed" forever.
ALTER TABLE disputes ADD COLUMN previous_status TEXT NOT NULL DEFAULT '';
ALTER TABLE disputes ADD COLUMN outcome TEXT NOT NULL DEFAULT '';
ALTER TABLE disputes ADD COLUMN resolution TEXT NOT NULL DEFAULT '';
ALTER TABLE disputes ADD COLUMN resolved_by TEXT NOT NULL DEFAULT '';
ALTER TABLE corrections ADD COLUMN status TEXT NOT NULL DEFAULT 'open';
ALTER TABLE corrections ADD COLUMN resolution TEXT NOT NULL DEFAULT '';
ALTER TABLE corrections ADD COLUMN resolved_by TEXT NOT NULL DEFAULT '';
ALTER TABLE corrections ADD COLUMN resolved_at TIMESTAMP;
