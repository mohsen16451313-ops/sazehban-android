-- Runtime API, authentication, durable PostgreSQL queue and provider usage metadata.
ALTER TABLE users ADD COLUMN password_hash TEXT;

ALTER TABLE engine_runs
    ADD COLUMN provider_key TEXT,
    ADD COLUMN currency_code CHAR(3) NOT NULL DEFAULT 'USD';

ALTER TABLE background_jobs
    ADD COLUMN locked_at TIMESTAMPTZ,
    ADD COLUMN worker_id TEXT,
    ADD COLUMN last_error TEXT,
    ADD COLUMN completed_at TIMESTAMPTZ;

CREATE INDEX background_jobs_tenant_claim_idx
    ON background_jobs(organization_id, status, available_at, created_at);

CREATE INDEX conversation_messages_tenant_history_idx
    ON conversation_messages(organization_id, conversation_id, created_at, id);

INSERT INTO permissions(permission_key, description) VALUES
 ('chat.use', 'Submit AI chat requests'),
 ('conversation.read', 'Read organization conversations'),
 ('conversation.write', 'Create and write conversations'),
 ('engines.admin', 'Configure organization AI engines'),
 ('accounting.read', 'Read accounting data'),
 ('accounting.write', 'Create and manage accounting records'),
 ('sales.read', 'Read sales and inventory data'),
 ('sales.write', 'Create sales and inventory records'),
 ('upgrades.propose', 'Create upgrade proposals'),
 ('upgrades.approve', 'Approve controlled upgrades'),
 ('users.admin', 'Manage organization users and roles'),
 ('audit.read', 'Read audit history')
ON CONFLICT (permission_key) DO NOTHING;

CREATE TABLE sazehban_schema_version (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    version INTEGER NOT NULL,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO sazehban_schema_version(singleton, version)
VALUES (TRUE, 4)
ON CONFLICT (singleton) DO UPDATE SET version = EXCLUDED.version, applied_at = now();

COMMENT ON COLUMN engine_runs.cost_minor IS
 'Monetary cost in minor units of currency_code; for USD this is cents.';
COMMENT ON COLUMN background_jobs.payload IS
 'Encrypted-at-rest database payload; never expose raw payload in API responses.';
