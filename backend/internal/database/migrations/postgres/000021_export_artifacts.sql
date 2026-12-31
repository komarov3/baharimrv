-- Export jobs had no way to report what they produced or why they failed, so a job
-- that never rendered was indistinguishable from one still queued.
ALTER TABLE export_jobs ADD COLUMN row_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE export_jobs ADD COLUMN last_error TEXT NOT NULL DEFAULT '';
