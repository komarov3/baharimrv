-- Supply-side market extensions: activity linkage, issuance certificate metadata,
-- on-chain credit reference, forward reservations, and secondary resale listings.

ALTER TABLE credit_batches ADD COLUMN activity_id TEXT;
ALTER TABLE credit_batches ADD COLUMN certificate_uri TEXT NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN certificate_name TEXT NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN certificate_sha256 TEXT NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN certificate_mime TEXT NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN chain_credit_object_id TEXT NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN chain_tx_ref TEXT NOT NULL DEFAULT '';
CREATE INDEX IF NOT EXISTS idx_credit_batches_activity_id ON credit_batches(activity_id);

CREATE TABLE IF NOT EXISTS forward_orders (
  id TEXT PRIMARY KEY,
  listing_id TEXT NOT NULL,
  batch_id TEXT NOT NULL,
  project_id TEXT NOT NULL,
  buyer_id TEXT NOT NULL,
  quantity TEXT NOT NULL,
  unit_price TEXT NOT NULL,
  gross_amount TEXT NOT NULL,
  currency TEXT NOT NULL,
  status TEXT NOT NULL,
  payment_mode TEXT NOT NULL,
  notes TEXT NOT NULL DEFAULT '',
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_forward_orders_buyer_id ON forward_orders(buyer_id);
CREATE INDEX IF NOT EXISTS idx_forward_orders_project_id ON forward_orders(project_id);
CREATE INDEX IF NOT EXISTS idx_forward_orders_status ON forward_orders(status);

CREATE TABLE IF NOT EXISTS resale_listings (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  project_id TEXT NOT NULL,
  seller_id TEXT NOT NULL,
  quantity TEXT NOT NULL,
  available_quantity TEXT NOT NULL,
  price_per_tonne TEXT NOT NULL,
  currency TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_resale_listings_batch_id ON resale_listings(batch_id);
CREATE INDEX IF NOT EXISTS idx_resale_listings_seller_id ON resale_listings(seller_id);
CREATE INDEX IF NOT EXISTS idx_resale_listings_status ON resale_listings(status);
