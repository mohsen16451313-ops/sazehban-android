-- Tenant and RBAC hardening. This migration intentionally fails if shared
-- provider rows exist; operators must assign each credential to an owner org.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM engine_providers WHERE organization_id IS NULL) THEN
    RAISE EXCEPTION 'Assign every provider credential to an organization before migration';
  END IF;
END $$;

ALTER TABLE engine_providers ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE engine_providers ENABLE ROW LEVEL SECURITY;
ALTER TABLE engine_providers FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON engine_providers
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

CREATE TABLE organization_roles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    role_key TEXT NOT NULL,
    display_name TEXT NOT NULL,
    is_system_role BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (organization_id, role_key),
    UNIQUE (organization_id, id)
);

CREATE TABLE permissions (
    permission_key TEXT PRIMARY KEY,
    description TEXT NOT NULL
);

CREATE TABLE organization_role_permissions (
    organization_id UUID NOT NULL,
    role_id UUID NOT NULL,
    permission_key TEXT NOT NULL REFERENCES permissions(permission_key),
    PRIMARY KEY (organization_id, role_id, permission_key),
    FOREIGN KEY (organization_id, role_id)
        REFERENCES organization_roles(organization_id, id)
);

CREATE TABLE membership_roles (
    organization_id UUID NOT NULL,
    user_id UUID NOT NULL,
    role_id UUID NOT NULL,
    PRIMARY KEY (organization_id, user_id, role_id),
    FOREIGN KEY (organization_id, user_id)
        REFERENCES organization_memberships(organization_id, user_id),
    FOREIGN KEY (organization_id, role_id)
        REFERENCES organization_roles(organization_id, id)
);

ALTER TABLE organization_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE organization_roles FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON organization_roles
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE organization_role_permissions ENABLE ROW LEVEL SECURITY;
ALTER TABLE organization_role_permissions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON organization_role_permissions
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE membership_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE membership_roles FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON membership_roles
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

-- Audit is append-only for application roles. Administrative retention is a
-- separate, privileged process and must preserve an export/checksum trail.
CREATE OR REPLACE FUNCTION reject_audit_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'Audit log is append-only';
END $$;

CREATE TRIGGER audit_logs_no_update_delete
BEFORE UPDATE OR DELETE ON audit_logs
FOR EACH ROW EXECUTE FUNCTION reject_audit_mutation();

-- Correct trigger return semantics for INSERT/UPDATE/DELETE.
CREATE OR REPLACE FUNCTION prevent_posted_journal_line_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $fn$
BEGIN
    IF TG_OP IN ('UPDATE','DELETE') AND EXISTS (
        SELECT 1 FROM journal_entries
        WHERE organization_id = OLD.organization_id AND id = OLD.entry_id AND status = 'posted'
    ) THEN
        RAISE EXCEPTION 'Posted journal lines are immutable; create a reversal entry';
    END IF;
    IF TG_OP IN ('INSERT','UPDATE') AND EXISTS (
        SELECT 1 FROM journal_entries
        WHERE organization_id = NEW.organization_id AND id = NEW.entry_id AND status = 'posted'
    ) THEN
        RAISE EXCEPTION 'Posted journal lines are immutable; create a reversal entry';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $fn$;
