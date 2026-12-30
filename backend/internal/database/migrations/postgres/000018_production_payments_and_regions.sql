-- Production payment ledger, payout destinations, withdrawal holds, and region metadata.

ALTER TABLE users ADD COLUMN IF NOT EXISTS county varchar(120) NOT NULL DEFAULT '';
ALTER TABLE users ADD COLUMN IF NOT EXISTS region varchar(120) NOT NULL DEFAULT '';
ALTER TABLE conservation_projects ADD COLUMN IF NOT EXISTS county varchar(120) NOT NULL DEFAULT '';
ALTER TABLE conservation_projects ADD COLUMN IF NOT EXISTS region varchar(120) NOT NULL DEFAULT '';

CREATE TABLE IF NOT EXISTS payment_orders (
  id uuid PRIMARY KEY,
  kind text NOT NULL,
  purchase_id uuid,
  resale_listing_id uuid,
  buyer_id uuid NOT NULL,
  project_id uuid NOT NULL,
  batch_id uuid NOT NULL,
  quantity numeric(30,6) NOT NULL,
  amount numeric(30,2) NOT NULL,
  currency char(3) NOT NULL,
  rail text NOT NULL,
  status text NOT NULL,
  idempotency_key text NOT NULL,
  provider_reference text NOT NULL DEFAULT '',
  provider_ref_alt text NOT NULL DEFAULT '',
  payment_intent_id text NOT NULL DEFAULT '',
  provider_receipt text NOT NULL DEFAULT '',
  checkout_url text NOT NULL DEFAULT '',
  phone_number text NOT NULL DEFAULT '',
  failure_reason text NOT NULL DEFAULT '',
  last_queried_at timestamptz,
  expires_at timestamptz NOT NULL,
  paid_at timestamptz,
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_payment_order_idem ON payment_orders(buyer_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_payment_orders_purchase_id ON payment_orders(purchase_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_buyer_id ON payment_orders(buyer_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_provider_reference ON payment_orders(provider_reference);
CREATE INDEX IF NOT EXISTS idx_payment_orders_payment_intent_id ON payment_orders(payment_intent_id);
CREATE INDEX IF NOT EXISTS idx_payment_orders_status ON payment_orders(status);

CREATE TABLE IF NOT EXISTS payment_accounts (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL UNIQUE,
  mpesa_phone text NOT NULL DEFAULT '',
  stripe_account_id text NOT NULL DEFAULT '',
  stripe_details_submitted boolean NOT NULL DEFAULT false,
  stripe_payouts_enabled boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);

CREATE TABLE IF NOT EXISTS withdrawals (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL,
  project_id uuid NOT NULL,
  rail text NOT NULL,
  currency char(3) NOT NULL,
  amount numeric(30,2) NOT NULL,
  phone_number text NOT NULL DEFAULT '',
  destination_ref text NOT NULL DEFAULT '',
  status text NOT NULL,
  provider_reference text NOT NULL DEFAULT '',
  provider_ref_alt text NOT NULL DEFAULT '',
  provider_receipt text NOT NULL DEFAULT '',
  idempotency_key text NOT NULL,
  failure_reason text NOT NULL DEFAULT '',
  completed_at timestamptz,
  created_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_withdrawal_idem ON withdrawals(user_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_withdrawals_project_status ON withdrawals(project_id, status);
CREATE INDEX IF NOT EXISTS idx_withdrawals_provider_reference ON withdrawals(provider_reference);

CREATE TABLE IF NOT EXISTS payment_webhook_events (
  id uuid PRIMARY KEY,
  provider text NOT NULL,
  event_id text NOT NULL,
  event_type text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_webhook_provider_event ON payment_webhook_events(provider, event_id);
