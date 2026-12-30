-- Field monitoring metadata and evidence capture details.

ALTER TABLE monitoring_records ADD COLUMN IF NOT EXISTS observations text NOT NULL DEFAULT '';
ALTER TABLE monitoring_records ADD COLUMN IF NOT EXISTS coordinate_source text NOT NULL DEFAULT 'unrecorded';
ALTER TABLE evidence_objects ADD COLUMN IF NOT EXISTS latitude double precision;
ALTER TABLE evidence_objects ADD COLUMN IF NOT EXISTS longitude double precision;
ALTER TABLE evidence_objects ADD COLUMN IF NOT EXISTS transcription text NOT NULL DEFAULT '';
