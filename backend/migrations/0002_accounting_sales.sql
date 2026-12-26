CREATE TABLE accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    code TEXT NOT NULL,
    name TEXT NOT NULL,
    account_type TEXT NOT NULL CHECK (account_type IN ('asset','liability','equity','revenue','expense')),
    parent_id UUID,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (organization_id, code),
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, parent_id) REFERENCES accounts(organization_id, id)
);

CREATE TABLE journal_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    entry_number BIGINT NOT NULL,
    entry_date DATE NOT NULL,
    description TEXT NOT NULL,
    currency_code CHAR(3) NOT NULL,
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','posted')),
    source_type TEXT,
    source_id UUID,
    created_by UUID NOT NULL REFERENCES users(id),
    approved_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    posted_at TIMESTAMPTZ,
    UNIQUE (organization_id, entry_number),
    UNIQUE (organization_id, id)
);

CREATE OR REPLACE FUNCTION prevent_posted_journal_header_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $fn$
BEGIN
    IF OLD.status = 'posted' THEN
        RAISE EXCEPTION 'Posted journal headers are immutable; create a reversal entry';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $fn$;

CREATE TRIGGER journal_entries_immutable
BEFORE UPDATE OR DELETE ON journal_entries
FOR EACH ROW EXECUTE FUNCTION prevent_posted_journal_header_mutation();

CREATE TABLE journal_lines (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL,
    entry_id UUID NOT NULL,
    account_id UUID NOT NULL,
    description TEXT,
    debit_minor BIGINT NOT NULL DEFAULT 0 CHECK (debit_minor >= 0),
    credit_minor BIGINT NOT NULL DEFAULT 0 CHECK (credit_minor >= 0),
    currency_code CHAR(3) NOT NULL,
    FOREIGN KEY (organization_id, entry_id) REFERENCES journal_entries(organization_id, id),
    FOREIGN KEY (organization_id, account_id) REFERENCES accounts(organization_id, id),
    CHECK ((debit_minor > 0 AND credit_minor = 0) OR (credit_minor > 0 AND debit_minor = 0))
);

CREATE OR REPLACE FUNCTION enforce_posted_journal_balance()
RETURNS TRIGGER LANGUAGE plpgsql AS $fn$
DECLARE
    debit_total NUMERIC;
    credit_total NUMERIC;
    line_count BIGINT;
    currency_count BIGINT;
    currency_mismatch_count BIGINT;
    entry_currency CHAR(3);
    creator UUID;
    approver UUID;
BEGIN
    IF NEW.status = 'posted' THEN
        SELECT currency_code, created_by, approved_by
        INTO entry_currency, creator, approver
        FROM journal_entries
        WHERE organization_id = NEW.organization_id AND id = NEW.id;

        SELECT COALESCE(SUM(debit_minor),0),
               COALESCE(SUM(credit_minor),0),
               COUNT(*),
               COUNT(DISTINCT currency_code),
               COUNT(*) FILTER (WHERE currency_code <> entry_currency)
        INTO debit_total, credit_total, line_count, currency_count, currency_mismatch_count
        FROM journal_lines
        WHERE organization_id = NEW.organization_id AND entry_id = NEW.id;

        IF line_count < 2 OR debit_total <> credit_total
           OR currency_count <> 1 OR currency_mismatch_count <> 0 THEN
            RAISE EXCEPTION 'Posted journal must have at least two balanced lines in one currency';
        END IF;
        IF approver IS NULL OR approver = creator THEN
            RAISE EXCEPTION 'Posted journal requires independent approval';
        END IF;
    END IF;
    RETURN NULL;
END $fn$;

CREATE CONSTRAINT TRIGGER journal_balance_on_post
AFTER INSERT OR UPDATE ON journal_entries
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION enforce_posted_journal_balance();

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

CREATE TRIGGER journal_lines_immutable
BEFORE INSERT OR UPDATE OR DELETE ON journal_lines
FOR EACH ROW EXECUTE FUNCTION prevent_posted_journal_line_mutation();

CREATE TABLE customers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    name TEXT NOT NULL,
    phone TEXT,
    tax_identifier TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (organization_id, id)
);

CREATE TABLE products (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    sku TEXT NOT NULL,
    name TEXT NOT NULL,
    unit TEXT NOT NULL,
    sale_price_minor BIGINT NOT NULL DEFAULT 0 CHECK (sale_price_minor >= 0),
    currency_code CHAR(3) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (organization_id, sku),
    UNIQUE (organization_id, id)
);

CREATE TABLE warehouses (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    name TEXT NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (organization_id, id)
);

CREATE TABLE sales_invoices (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    invoice_number BIGINT NOT NULL,
    customer_id UUID,
    issue_date DATE NOT NULL,
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','issued','paid','void')),
    subtotal_minor BIGINT NOT NULL DEFAULT 0,
    tax_minor BIGINT NOT NULL DEFAULT 0,
    total_minor BIGINT NOT NULL DEFAULT 0,
    currency_code CHAR(3) NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id),
    UNIQUE (organization_id, invoice_number),
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, customer_id) REFERENCES customers(organization_id, id)
);

CREATE TABLE sales_invoice_lines (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL,
    invoice_id UUID NOT NULL,
    product_id UUID NOT NULL,
    quantity NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    unit_price_minor BIGINT NOT NULL CHECK (unit_price_minor >= 0),
    discount_minor BIGINT NOT NULL DEFAULT 0 CHECK (discount_minor >= 0),
    line_total_minor BIGINT NOT NULL CHECK (line_total_minor >= 0),
    FOREIGN KEY (organization_id, invoice_id) REFERENCES sales_invoices(organization_id, id),
    FOREIGN KEY (organization_id, product_id) REFERENCES products(organization_id, id)
);

CREATE TABLE stock_movements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    movement_type TEXT NOT NULL CHECK (movement_type IN ('receipt','issue','return','adjustment','transfer_in','transfer_out')),
    quantity NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    source_type TEXT,
    source_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL REFERENCES users(id),
    FOREIGN KEY (organization_id, product_id) REFERENCES products(organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouses(organization_id, id)
);

ALTER TABLE accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE accounts FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON accounts
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE journal_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE journal_entries FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON journal_entries
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE journal_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE journal_lines FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON journal_lines
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE customers ENABLE ROW LEVEL SECURITY;
ALTER TABLE customers FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON customers
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE products ENABLE ROW LEVEL SECURITY;
ALTER TABLE products FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON products
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE warehouses ENABLE ROW LEVEL SECURITY;
ALTER TABLE warehouses FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON warehouses
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE sales_invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE sales_invoices FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON sales_invoices
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE sales_invoice_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE sales_invoice_lines FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON sales_invoice_lines
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);

ALTER TABLE stock_movements ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_movements FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_movements
USING (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid)
WITH CHECK (organization_id = NULLIF(current_setting('app.organization_id', true), '')::uuid);
