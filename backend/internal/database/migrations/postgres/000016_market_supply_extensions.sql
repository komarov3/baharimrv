-- Supply-side market extensions: activity linkage, issuance certificate metadata,
-- on-chain credit reference, forward reservations, and secondary resale listings.

ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS activity_id uuid;
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS certificate_uri text NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS certificate_name text NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS certificate_sha256 text NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS certificate_mime text NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS chain_credit_object_id text NOT NULL DEFAULT '';
ALTER TABLE credit_batches ADD COLUMN IF NOT EXISTS chain_tx_ref text NOT NULL DEFAULT '';
CREATE INDEX IF NOT EXISTS idx_credit_batches_activity_id ON credit_batches(activity_id);

CREATE TABLE IF NOT EXISTS forward_orders (
  id uuid PRIMARY KEY,
  listing_id uuid NOT NULL REFERENCES marketplace_listings(id),
  batch_id uuid NOT NULL REFERENCES credit_batches(id),
  project_id uuid NOT NULL REFERENCES conservation_projects(id),
  buyer_id uuid NOT NULL REFERENCES users(id),
  quantity numeric(30,6) NOT NULL,
  unit_price numeric(30,2) NOT NULL,
  gross_amount numeric(30,2) NOT NULL,
  currency char(3) NOT NULL,
  status text NOT NULL,
  payment_mode text NOT NULL,
  notes text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_forward_orders_buyer_id ON forward_orders(buyer_id);
CREATE INDEX IF NOT EXISTS idx_forward_orders_project_id ON forward_orders(project_id);
CREATE INDEX IF NOT EXISTS idx_forward_orders_status ON forward_orders(status);

CREATE TABLE IF NOT EXISTS resale_listings (
  id uuid PRIMARY KEY,
  batch_id uuid NOT NULL REFERENCES credit_batches(id),
  project_id uuid NOT NULL REFERENCES conservation_projects(id),
  seller_id uuid NOT NULL REFERENCES users(id),
  quantity numeric(30,6) NOT NULL,
  available_quantity numeric(30,6) NOT NULL,
  price_per_tonne numeric(30,2) NOT NULL,
  currency char(3) NOT NULL,
  status text NOT NULL,
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_resale_listings_batch_id ON resale_listings(batch_id);
CREATE INDEX IF NOT EXISTS idx_resale_listings_seller_id ON resale_listings(seller_id);
CREATE INDEX IF NOT EXISTS idx_resale_listings_status ON resale_listings(status);
