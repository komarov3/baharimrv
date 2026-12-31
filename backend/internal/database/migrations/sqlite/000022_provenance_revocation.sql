-- Revocation was unobservable end to end: notary::emit_revoked cannot touch the frozen
-- ProvenanceAnchor object, so a chain readback always reported revoked=false, and nothing
-- in the platform ever wrote provenance_events.status='revoked'. These columns are the
-- platform's record of the AnchorRevoked event, and the proof pages read them.
ALTER TABLE provenance_events ADD COLUMN revoked_at TIMESTAMP;
ALTER TABLE provenance_events ADD COLUMN revoked_by TEXT NOT NULL DEFAULT '';
ALTER TABLE provenance_events ADD COLUMN revoke_reason TEXT NOT NULL DEFAULT '';
ALTER TABLE provenance_events ADD COLUMN revoke_tx_ref TEXT NOT NULL DEFAULT '';
ALTER TABLE provenance_events ADD COLUMN revoke_error TEXT NOT NULL DEFAULT '';
