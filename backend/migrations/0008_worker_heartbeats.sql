-- Global operational heartbeat for non-tenant worker processes.
CREATE TABLE service_heartbeats (
    worker_id TEXT PRIMARY KEY,
    worker_type TEXT NOT NULL CHECK (worker_type IN ('chat_cpu','media_gpu')),
    is_ready BOOLEAN NOT NULL DEFAULT FALSE,
    capabilities JSONB NOT NULL DEFAULT '{}'::jsonb,
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX service_heartbeats_type_seen_idx
    ON service_heartbeats(worker_type, last_seen DESC);

INSERT INTO sazehban_schema_version(singleton, version)
VALUES (TRUE, 8)
ON CONFLICT (singleton) DO UPDATE
SET version = GREATEST(sazehban_schema_version.version, EXCLUDED.version),
    applied_at = now();
