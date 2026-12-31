-- A spoofed fix is the one coordinate failure a monitor can choose on purpose, and the app has always
-- known about it: Android reads Location.isMock at capture time (DeviceLocationRepository) and put it
-- nowhere, so a mocked record synced and stored as ordinary GPS. location_mocked keeps the device's own
-- claim on the record where a verifier can see it.
--
-- Deliberately NOT part of the content commitment (internal/mrv/monitoring.go contentCommitment).
-- Adding a field to that hash would change every stored commitment and turn each previously synced
-- record into a SyncConflict the next time its phone re-uploaded it. The consequence is pinned in
-- mrv/monitoring_mock_commitment_test.go: because the idempotency path compares commitments, the flag
-- is written on first insert only. It makes spoofing visible, not impossible — the device holds no key
-- and attests its own provenance, so nothing here stops a phone from reporting false. It stops the
-- platform from later claiming it never knew.

ALTER TABLE monitoring_records ADD COLUMN IF NOT EXISTS location_mocked BOOLEAN NOT NULL DEFAULT false;
