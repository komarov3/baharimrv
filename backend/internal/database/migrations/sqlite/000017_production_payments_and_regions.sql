-- Production payment ledger, payout destinations, withdrawal holds, and region metadata.

ALTER TABLE users ADD COLUMN county VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE users ADD COLUMN region VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE conservation_projects ADD COLUMN county VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE conservation_projects ADD COLUMN region VARCHAR(120) NOT NULL DEFAULT '';

CREATE TABLE IF NOT EXISTS payment_orders (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,
  purchase_id TEXT,
  resale_listing_id TEXT,
  buyer_id TEXT NOT NULL,
  project_id TEXT NOT NULL,
  batch_id TEXT NOT NULL,
  quantity TEXT NOT NULL,
  amount TEXT NOT NULL,
  currency TEXT NOT NULL,
  rail TEXT NOT NULL,
  status TEXT NOT NULL,
  idempotency_key TEXT NOT NULL,
  provider_reference TEXT NOT NULL DEFAULT '',
  provider_ref_alt TEXT NOT NULL DEFAULT '',
  payment_intent_id TEXT NOT NULL DEFAULT '',
  provider_receipt TEXT NOT NULL DEFAULT '',
  checkout_url TEXT NOT NULL DEFAULT '',
  phone_number TEXT NOT NULL DEFAULT '',
  failure_reason TEXT NOT NULL DEFAULT '',
  last_queried_at DATETIME,
  expires_at DATETIME NOT NULL,
  paid_at DATETIME,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_payment_order_idem ON payment_orders(buyer_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_payment_orders_purchase_id ON payment_orders(purchase_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_buyer_id ON payment_orders(buyer_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_provider_reference ON payment_orders(provider_reference);
CREATE INDEX IF NOT EXISTS idx_payment_orders_payment_intent_id ON payment_orders(payment_intent_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_status ON payment_orders(status);

CREATE TABLE IF NOT EXISTS payment_accounts (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE,
  mpesa_phone TEXT NOT NULL DEFAULT '',
  stripe_account_id TEXT NOT NULL DEFAULT '',
  stripe_details_submitted BOOLEAN NOT NULL DEFAULT 0,
  stripe_payouts_enabled BOOLEAN NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS withdrawals (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  project_id TEXT NOT NULL,
  rail TEXT NOT NULL,
  currency TEXT NOT NULL,
  amount TEXT NOT NULL,
  phone_number TEXT NOT NULL DEFAULT '',
  destination_ref TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL,
  provider_reference TEXT NOT NULL DEFAULT '',
  provider_ref_alt TEXT NOT NULL DEFAULT '',
  provider_receipt TEXT NOT NULL DEFAULT '',
  idempotency_key TEXT NOT NULL,
  failure_reason TEXT NOT NULL DEFAULT '',
  completed_at DATETIME,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_withdrawal_idem ON withdrawals(user_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_withdrawals_project_status ON withdrawals(project_id, status);
CREATE INDEX IF NOT EXISTS idx_withdrawals_provider_reference ON withdrawals(provider_reference);

CREATE TABLE IF NOT EXISTS payment_webhook_events (
  id TEXT PRIMARY KEY,
  provider TEXT NOT NULL,
  event_id TEXT NOT NULL,
  event_type TEXT NOT NULL DEFAULT '',
  created_at DATETIME NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_webhook_provider_event ON payment_webhook_events(provider, event_id);
