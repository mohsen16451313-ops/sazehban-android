-- Membership administration and one-time invitations.
CREATE TABLE organization_invitations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    email TEXT NOT NULL,
    role_id UUID NOT NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    created_by UUID NOT NULL REFERENCES users(id),
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, role_id)
        REFERENCES organization_roles(organization_id, id),
    CHECK (expires_at > created_at)
);
CREATE INDEX organization_invitations_pending_idx
    ON organization_invitations(organization_id, lower(email), expires_at)
    WHERE accepted_at IS NULL;

ALTER TABLE organization_invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE organization_invitations FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON organization_invitations
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

INSERT INTO permissions(permission_key,description)
VALUES ('accounting.approve','Independently approve and post journal entries')
ON CONFLICT (permission_key) DO NOTHING;

INSERT INTO organization_role_permissions(organization_id,role_id,permission_key)
SELECT organization_id,id,'accounting.approve'
FROM organization_roles WHERE role_key='owner'
ON CONFLICT DO NOTHING;

ALTER TABLE journal_entries
    ADD CONSTRAINT journal_creator_membership_fk
      FOREIGN KEY (organization_id,created_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID,
    ADD CONSTRAINT journal_approver_membership_fk
      FOREIGN KEY (organization_id,approved_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID;

UPDATE sazehban_schema_version SET version=5,applied_at=now()
WHERE singleton=TRUE;
