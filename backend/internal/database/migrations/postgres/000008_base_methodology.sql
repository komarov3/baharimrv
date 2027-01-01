-- Add estimation column to methodologies (reference data for project creation)
-- The seed below uses an unqualified ON CONFLICT on purpose: methodologies.code is
-- UNIQUE (000001_init.sql:142), so a database that already holds this code under another
-- id must skip the row instead of aborting the migration. `ON CONFLICT (id)` only
-- arbitrates the id, and the SQLite twin of this file writes `INSERT OR IGNORE`, which
-- ignores any conflict — this is the Postgres spelling of the same intent.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns 
                   WHERE table_schema = 'public' 
                     AND table_name = 'methodologies' 
                     AND column_name = 'estimation') THEN
        ALTER TABLE methodologies ADD COLUMN estimation jsonb NOT NULL DEFAULT '{}';
    END IF;
END $$;

INSERT INTO methodologies (id, code, name, version, required_evidence, estimation, created_at, updated_at)
VALUES (
    'c6454811-b062-43b6-bbb7-5c380b8e4ca5',
    'MED-MANGROVE-DEMO',
    'Community mangrove restoration (demo methodology)',
    '1.0',
    'Geo-tagged survival count, average height, species note, at least one field photo or voice log.',
    CAST('{"period_years":1,"source":"Demo parameter set. Not a verified allometric equation.","survival_threshold_pct":70,"tonnes_co2_per_tree":"0.006250"}' AS jsonb),
    '2026-11-01 13:32:04.709358+00',
    '2026-11-01 13:32:04.709358+00'
) ON CONFLICT DO NOTHING;
