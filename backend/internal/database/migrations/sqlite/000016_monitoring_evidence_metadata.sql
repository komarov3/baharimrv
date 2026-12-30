-- Field monitoring metadata and evidence capture details.

ALTER TABLE monitoring_records ADD COLUMN observations TEXT NOT NULL DEFAULT '';
ALTER TABLE monitoring_records ADD COLUMN coordinate_source TEXT NOT NULL DEFAULT 'unrecorded';
ALTER TABLE evidence_objects ADD COLUMN latitude REAL;
ALTER TABLE evidence_objects ADD COLUMN longitude REAL;
ALTER TABLE evidence_objects ADD COLUMN transcription TEXT NOT NULL DEFAULT '';
