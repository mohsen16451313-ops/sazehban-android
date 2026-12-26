-- Durable, tenant-scoped local video jobs and immutable output metadata.
ALTER TABLE background_jobs
    ADD COLUMN progress_percent SMALLINT NOT NULL DEFAULT 0
        CHECK (progress_percent BETWEEN 0 AND 100);

ALTER TABLE background_jobs
    ADD CONSTRAINT background_jobs_org_id_unique UNIQUE (organization_id, id);

CREATE TABLE media_assets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    job_id UUID NOT NULL,
    storage_key TEXT NOT NULL,
    mime_type TEXT NOT NULL CHECK (mime_type IN ('video/mp4', 'image/png')),
    byte_size BIGINT NOT NULL CHECK (byte_size > 0),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (organization_id, job_id),
    UNIQUE (storage_key),
    FOREIGN KEY (organization_id, job_id)
        REFERENCES background_jobs(organization_id, id)
);

ALTER TABLE media_assets ENABLE ROW LEVEL SECURITY;
ALTER TABLE media_assets FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON media_assets
    USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
    WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

CREATE INDEX background_jobs_media_queue_idx
    ON background_jobs(organization_id, job_type, status, available_at, created_at);

INSERT INTO sazehban_schema_version(singleton, version)
VALUES (TRUE, 7)
ON CONFLICT (singleton) DO UPDATE
SET version = GREATEST(sazehban_schema_version.version, EXCLUDED.version),
    applied_at = now();
