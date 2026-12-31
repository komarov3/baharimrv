-- Self-service closure was impossible: the only admin path was users.status='disabled',
-- which a re-enable silently undid, and nothing recorded that the holder asked to leave.
-- closed_at is the durable fact of that request. The row itself is never deleted,
-- because provenance commitments, custody events and published proof PDFs resolve
-- through these ids, and Postgres holds NOT NULL references from nearly every content
-- table to users(id). Closure pseudonymises the identity columns instead.
ALTER TABLE users ADD COLUMN closed_at TIMESTAMP;
