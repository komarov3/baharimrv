-- PARITY: no SQLite twin exists for this change on purpose. ADD COLUMN IF NOT EXISTS is not
-- expressible in SQLite, and its 000009_satellite_ndvi_overlay.sql:47 already creates both
-- columns inside the CREATE TABLE, so there is nothing for a paired file to do. scripts/
-- check-migration-parity.py allows exactly one unpaired Postgres change and requires this line.
ALTER TABLE project_ndvi_summaries ADD COLUMN IF NOT EXISTS tile_min_zoom INTEGER;
ALTER TABLE project_ndvi_summaries ADD COLUMN IF NOT EXISTS tile_max_zoom INTEGER;
