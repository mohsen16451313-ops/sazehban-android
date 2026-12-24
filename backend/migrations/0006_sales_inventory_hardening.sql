-- Inventory movement and issued-invoice immutability.
ALTER TABLE sales_invoice_lines
    ADD COLUMN warehouse_id UUID,
    ADD CONSTRAINT sales_invoice_lines_warehouse_fk
      FOREIGN KEY (organization_id,warehouse_id)
      REFERENCES warehouses(organization_id,id);

ALTER TABLE organization_invitations
    ADD CONSTRAINT invitation_creator_membership_fk
      FOREIGN KEY (organization_id,created_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID;

ALTER TABLE sales_invoice_lines
    ADD CONSTRAINT sales_invoice_line_discount_valid
      CHECK (discount_minor <= round(quantity * unit_price_minor)::bigint) NOT VALID,
    ADD CONSTRAINT sales_invoice_line_total_valid
      CHECK (line_total_minor = round(quantity * unit_price_minor)::bigint - discount_minor) NOT VALID;

ALTER TABLE sales_invoices
    ADD COLUMN approved_by UUID REFERENCES users(id),
    ADD COLUMN issued_at TIMESTAMPTZ,
    ADD CONSTRAINT sales_invoice_creator_membership_fk
      FOREIGN KEY (organization_id,created_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID,
    ADD CONSTRAINT sales_invoice_approver_membership_fk
      FOREIGN KEY (organization_id,approved_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID,
    ADD CONSTRAINT sales_invoice_amounts_nonnegative
      CHECK (subtotal_minor >= 0 AND tax_minor >= 0 AND total_minor >= 0) NOT VALID,
    ADD CONSTRAINT sales_invoice_total_consistent
      CHECK (total_minor = subtotal_minor + tax_minor) NOT VALID;

ALTER TABLE stock_movements
    ADD CONSTRAINT stock_movement_creator_membership_fk
      FOREIGN KEY (organization_id,created_by)
      REFERENCES organization_memberships(organization_id,user_id) NOT VALID;

CREATE INDEX stock_movements_balance_idx
    ON stock_movements(organization_id,product_id,warehouse_id);
CREATE INDEX sales_invoice_lines_invoice_idx
    ON sales_invoice_lines(organization_id,invoice_id);
CREATE INDEX sales_invoices_org_date_status_idx
    ON sales_invoices(organization_id,issue_date,status);

CREATE OR REPLACE FUNCTION prevent_stock_movement_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Stock movements are append-only; post a compensating movement';
END $$;

CREATE TRIGGER stock_movements_immutable
BEFORE UPDATE OR DELETE ON stock_movements
FOR EACH ROW EXECUTE FUNCTION prevent_stock_movement_mutation();

CREATE OR REPLACE FUNCTION prevent_issued_invoice_header_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status <> 'draft' THEN
        RAISE EXCEPTION 'Issued invoices are immutable; use a credit note or reversal workflow';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER sales_invoices_immutable
BEFORE UPDATE OR DELETE ON sales_invoices
FOR EACH ROW EXECUTE FUNCTION prevent_issued_invoice_header_mutation();

CREATE OR REPLACE FUNCTION prevent_issued_invoice_line_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    invoice_status TEXT;
    invoice_org UUID;
    invoice_id_value UUID;
BEGIN
    IF TG_OP IN ('UPDATE','DELETE') THEN
        SELECT status INTO invoice_status
        FROM sales_invoices
        WHERE organization_id=OLD.organization_id AND id=OLD.invoice_id;
        IF invoice_status IS DISTINCT FROM 'draft' THEN
            RAISE EXCEPTION 'Invoice lines can only be changed while the invoice is draft';
        END IF;
    END IF;
    IF TG_OP IN ('INSERT','UPDATE') THEN
        SELECT status INTO invoice_status
        FROM sales_invoices
        WHERE organization_id=NEW.organization_id AND id=NEW.invoice_id;
        IF invoice_status IS DISTINCT FROM 'draft' THEN
            RAISE EXCEPTION 'Invoice lines can only be changed while the invoice is draft';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER sales_invoice_lines_immutable
BEFORE INSERT OR UPDATE OR DELETE ON sales_invoice_lines
FOR EACH ROW EXECUTE FUNCTION prevent_issued_invoice_line_mutation();

CREATE OR REPLACE FUNCTION validate_sales_invoice_issue()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    line_count BIGINT;
    line_total NUMERIC;
    missing_warehouse BIGINT;
    stock_mismatch BOOLEAN;
BEGIN
    IF NEW.status='issued' AND OLD.status='draft' THEN
        SELECT COUNT(*),COALESCE(SUM(line_total_minor),0),
               COUNT(*) FILTER (WHERE warehouse_id IS NULL)
        INTO line_count,line_total,missing_warehouse
        FROM sales_invoice_lines
        WHERE organization_id=NEW.organization_id AND invoice_id=NEW.id;

        IF line_count=0 OR missing_warehouse>0 OR line_total<>NEW.subtotal_minor
           OR NEW.total_minor<>NEW.subtotal_minor+NEW.tax_minor THEN
            RAISE EXCEPTION 'Invoice lines, warehouse allocation and totals are inconsistent';
        END IF;
        IF NEW.approved_by IS NULL OR NEW.approved_by=NEW.created_by OR NEW.issued_at IS NULL THEN
            RAISE EXCEPTION 'Invoice issuance requires independent approval and issue timestamp';
        END IF;

        SELECT EXISTS (
            SELECT 1
            FROM (
                SELECT product_id,warehouse_id,SUM(quantity) AS quantity
                FROM sales_invoice_lines
                WHERE organization_id=NEW.organization_id AND invoice_id=NEW.id
                GROUP BY product_id,warehouse_id
            ) expected
            FULL JOIN (
                SELECT product_id,warehouse_id,SUM(quantity) AS quantity
                FROM stock_movements
                WHERE organization_id=NEW.organization_id
                  AND source_type='sales_invoice' AND source_id=NEW.id
                  AND movement_type='issue'
                GROUP BY product_id,warehouse_id
            ) actual USING (product_id,warehouse_id)
            WHERE expected.quantity IS DISTINCT FROM actual.quantity
        ) INTO stock_mismatch;

        IF stock_mismatch THEN
            RAISE EXCEPTION 'Issued stock movements must exactly match invoice line quantities';
        END IF;
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER sales_invoice_issue_validation
AFTER UPDATE ON sales_invoices
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION validate_sales_invoice_issue();

INSERT INTO permissions(permission_key,description)
VALUES ('sales.issue','Independently approve and issue sales invoices')
ON CONFLICT (permission_key) DO NOTHING;

INSERT INTO organization_role_permissions(organization_id,role_id,permission_key)
SELECT organization_id,id,'sales.issue'
FROM organization_roles WHERE role_key='owner'
ON CONFLICT DO NOTHING;

INSERT INTO permissions(permission_key,description)\nVALUES ('sales.issue','Independently approve and issue sales invoices')\nON CONFLICT (permission_key) DO NOTHING;\n\nINSERT INTO organization_role_permissions(organization_id,role_id,permission_key)\nSELECT organization_id,id,'sales.issue' FROM organization_roles WHERE role_key='owner'\nON CONFLICT DO NOTHING;\n\nUPDATE sazehban_schema_version SET version=6,applied_at=now()
WHERE singleton=TRUE;
