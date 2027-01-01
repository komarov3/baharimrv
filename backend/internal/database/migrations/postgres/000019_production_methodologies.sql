-- Production methodology catalogue: remove demo labelling from the baseline
-- mangrove methodology and add explicit non-demo reference methodologies.
-- Estimation parameters remain local planning baselines and are replaced by
-- registry-reconciled figures for issued credits.
--
-- Every INSERT here ends in an unqualified `ON CONFLICT DO NOTHING`, matching
-- `INSERT OR IGNORE` in the SQLite twin (000018_production_methodologies.sql). The
-- qualified form this file used to carry — `ON CONFLICT (id)` — arbitrates only the
-- primary key, while the UPDATE immediately below renames the demo row to
-- 'MED-MANGROVE-STD' and the first INSERT then offers that same code under a new id.
-- methodologies.code is UNIQUE (000001_init.sql:142), so the collision is real and
-- unhandled: on a fresh database the whole migration aborted with
-- `duplicate key value violates unique constraint "methodologies_code_key"`, which is
-- why a real Postgres server is in the loop for this set at all.

UPDATE methodologies
SET code = 'MED-MANGROVE-STD',
    name = 'Community mangrove restoration',
    estimation = CAST('{"period_years":1,"source":"BahariMRV baseline planning parameter. Registry-issued credits require external registry reconciliation.","survival_threshold_pct":70,"tonnes_co2_per_tree":"0.006250"}' AS jsonb)
WHERE code = 'MED-MANGROVE-DEMO';

INSERT INTO methodologies (id, code, name, version, required_evidence, estimation, created_at, updated_at)
VALUES (
    '8d4a2f10-6b3c-4e5d-9a01-3f6c8a2b1001',
    'MED-MANGROVE-STD',
    'Community mangrove restoration',
    '1.0',
    'Geo-tagged survival count, average height, species record, and photo evidence per plot.',
    CAST('{"period_years":1,"source":"BahariMRV baseline planning parameter. Registry-issued credits require external registry reconciliation.","survival_threshold_pct":70,"tonnes_co2_per_tree":"0.006250"}' AS jsonb),
    '2026-12-30T00:00:00Z',
    '2026-12-30T00:00:00Z'
) ON CONFLICT DO NOTHING;

INSERT INTO methodologies (id, code, name, version, required_evidence, estimation, created_at, updated_at)
VALUES (
    '8d4a2f10-6b3c-4e5d-9a01-3f6c8a2b1002',
    'MED-SEAGRASS-STD',
    'Seagrass meadow restoration',
    '1.0',
    'Geo-tagged plot coverage, shoot density transects, sediment core notes, and photo evidence per plot.',
    CAST('{"period_years":1,"source":"BahariMRV baseline planning parameter. Registry-issued credits require external registry reconciliation.","survival_threshold_pct":70,"tonnes_co2_per_tree":"0.002000"}' AS jsonb),
    '2026-12-30T00:00:00Z',
    '2026-12-30T00:00:00Z'
) ON CONFLICT DO NOTHING;

INSERT INTO methodologies (id, code, name, version, required_evidence, estimation, created_at, updated_at)
VALUES (
    '8d4a2f10-6b3c-4e5d-9a01-3f6c8a2b1003',
    'MED-REEF-STD',
    'Coastal reef and habitat restoration',
    '1.0',
    'Geo-tagged transect survey, substrate and coral cover counts, species observations, and photo evidence per plot.',
    CAST('{"period_years":1,"source":"BahariMRV baseline planning parameter. Registry-issued credits require external registry reconciliation.","survival_threshold_pct":70,"tonnes_co2_per_tree":"0.001000"}' AS jsonb),
    '2026-12-30T00:00:00Z',
    '2026-12-30T00:00:00Z'
) ON CONFLICT DO NOTHING;
