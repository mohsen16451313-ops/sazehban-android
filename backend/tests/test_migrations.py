import os
from pathlib import Path
from uuid import uuid4

import psycopg
import pytest
from psycopg.types.json import Jsonb


@pytest.mark.skipif(not os.getenv("DATABASE_URL"), reason="PostgreSQL test service is not configured")
def test_all_postgres_migrations_apply_and_enable_tenant_isolation():
    migration_dir = Path(__file__).parents[1] / "migrations"
    migration_files = sorted(migration_dir.glob("*.sql"))
    assert len(migration_files) >= 6

    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as connection:
        for migration in migration_files:
            connection.execute(migration.read_text(encoding="utf-8"))

        rows = connection.execute(
            """
            SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public'
              AND c.relname IN (
                'engine_providers', 'engine_runs', 'accounts',
                'journal_entries', 'journal_lines', 'sales_invoices',
                'stock_movements', 'audit_logs', 'organization_invitations', 'sales_invoice_lines', 'media_assets'
              )
            """
        ).fetchall()
        secured = {name for name, enabled, forced in rows if enabled and forced}
        assert {
            "engine_providers", "engine_runs", "accounts",
            "journal_entries", "journal_lines", "sales_invoices",
            "stock_movements", "audit_logs", "organization_invitations", "sales_invoice_lines", "media_assets",
        }.issubset(secured)

        runtime_columns = connection.execute(
            """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema='public' AND (
                (table_name='users' AND column_name='password_hash')
                OR (table_name='background_jobs' AND column_name IN
                    ('locked_at','worker_id','last_error','completed_at','progress_percent'))
                OR (table_name='engine_runs' AND column_name IN ('provider_key','currency_code'))
                OR (table_name='sales_invoice_lines' AND column_name='warehouse_id')
                OR (table_name='sales_invoices' AND column_name IN ('approved_by','issued_at'))
            )
            """
        ).fetchall()
        runtime_column_names = {row[0] for row in runtime_columns}
        assert {"password_hash", "locked_at", "worker_id", "last_error",
                "completed_at", "progress_percent", "provider_key", "currency_code", "warehouse_id",
                "approved_by", "issued_at"}.issubset(runtime_column_names)
        assert connection.execute(
            "SELECT version FROM sazehban_schema_version WHERE singleton=TRUE"
        ).fetchone()[0] == 8
        assert connection.execute(
            "SELECT COUNT(*) FROM information_schema.tables "
            "WHERE table_schema='public' AND table_name='service_heartbeats'"
        ).fetchone()[0] == 1
        assert connection.execute(
            "SELECT COUNT(*) FROM permissions WHERE permission_key IN ('chat.use','accounting.write','sales.write','upgrades.approve','accounting.approve','sales.issue')"
        ).fetchone()[0] == 6

        trigger_count = connection.execute(
            """
            SELECT COUNT(*) FROM pg_trigger
            WHERE NOT tgisinternal
              AND tgname IN (
                'journal_lines_immutable',
                'journal_entries_immutable',
                'audit_logs_no_update_delete',
                'stock_movements_immutable',
                'sales_invoices_immutable',
                'sales_invoice_lines_immutable',
                'sales_invoice_issue_validation'
              )
            """
        ).fetchone()[0]
        assert trigger_count == 7

        org_a, org_b = str(uuid4()), str(uuid4())
        creator, approver = str(uuid4()), str(uuid4())
        account_a, account_b = str(uuid4()), str(uuid4())
        account_c, account_d = str(uuid4()), str(uuid4())
        connection.execute(
            "INSERT INTO organizations(id,name,slug) VALUES (%s,'A',%s),(%s,'B',%s)",
            (org_a, "org-a-" + org_a[:8], org_b, "org-b-" + org_b[:8]),
        )
        connection.execute(
            "INSERT INTO users(id,email,display_name) VALUES (%s,%s,'Creator'),(%s,%s,'Approver')",
            (creator, "creator-" + creator[:8] + "@test.invalid",
             approver, "approver-" + approver[:8] + "@test.invalid"),
        )
        role_a, role_b = str(uuid4()), str(uuid4())
        connection.execute(
            """
            INSERT INTO organization_roles(id,organization_id,role_key,display_name)
            VALUES (%s,%s,'auditor','Auditor'),(%s,%s,'operator','Operator')
            """, (role_a,org_a,role_b,org_b)
        )
        connection.execute(
            """
            INSERT INTO organization_memberships(organization_id,user_id,role_key)
            VALUES (%s,%s,'member'),(%s,%s,'member'),(%s,%s,'member')
            """, (org_a,creator,org_a,approver,org_b,approver)
        )
        connection.execute(
            """
            INSERT INTO membership_roles(organization_id,user_id,role_id)
            VALUES (%s,%s,%s),(%s,%s,%s)
            """, (org_a,creator,role_a,org_b,approver,role_b)
        )
        connection.execute(
            """
            INSERT INTO organization_invitations(
                organization_id,email,role_id,token_hash,created_by,expires_at
            ) VALUES
                (%s,'invite-a@test.invalid',%s,%s,%s,now()+interval '1 day'),
                (%s,'invite-b@test.invalid',%s,%s,%s,now()+interval '1 day')
            """, (org_a,role_a,"a"*64,creator,org_b,role_b,"b"*64,approver)
        )
        conversation_id, message_job_id = str(uuid4()), str(uuid4())
        connection.execute(
            """
            INSERT INTO conversations(id,organization_id,owner_user_id,title)
            VALUES (%s,%s,%s,'Worker JSON metadata test')
            """,
            (conversation_id, org_a, creator),
        )
        connection.execute(
            """
            INSERT INTO conversation_messages(
                organization_id,conversation_id,role_key,content,metadata
            ) VALUES (%s,%s,'assistant','Stored response',%s)
            """,
            (org_a, conversation_id, Jsonb({"job_id": message_job_id, "provider_key": "test"})),
        )
        stored_metadata = connection.execute(
            "SELECT metadata FROM conversation_messages WHERE conversation_id=%s",
            (conversation_id,),
        ).fetchone()[0]
        assert stored_metadata["job_id"] == message_job_id

        for org_id, first, second in (
            (org_a, account_a, account_b), (org_b, account_c, account_d)
        ):
            connection.execute(
                """
                INSERT INTO accounts(id,organization_id,code,name,account_type)
                VALUES (%s,%s,'100','Cash','asset'),(%s,%s,'400','Revenue','revenue')
                """,
                (first, org_id, second, org_id),
            )

        connection.execute("CREATE ROLE sazehban_app_test NOLOGIN")
        connection.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO sazehban_app_test")
        connection.execute("SET ROLE sazehban_app_test")
        connection.execute("SELECT set_config('app.organization_id', %s, false)", (org_a,))
        visible = connection.execute("SELECT COUNT(*) FROM accounts").fetchone()[0]
        assert visible == 2
        assert connection.execute("SELECT COUNT(*) FROM organization_roles").fetchone()[0] == 1
        assert connection.execute("SELECT COUNT(*) FROM membership_roles").fetchone()[0] == 1
        assert connection.execute("SELECT COUNT(*) FROM organization_invitations").fetchone()[0] == 1

        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            connection.execute(
                """
                INSERT INTO organization_invitations(
                    organization_id,email,role_id,token_hash,created_by,expires_at
                ) VALUES (%s,'cross-tenant@test.invalid',%s,%s,%s,now()+interval '1 day')
                """, (org_b,role_b,"c"*64,approver)
            )

        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            connection.execute(
                """
                INSERT INTO accounts(organization_id,code,name,account_type)
                VALUES (%s,'999','Cross tenant','asset')
                """,
                (org_b,),
            )

        journal_id = str(uuid4())
        connection.execute(
            """
            INSERT INTO journal_entries(
              id,organization_id,entry_number,entry_date,description,currency_code,
              created_by,approved_by
            ) VALUES (%s,%s,1,CURRENT_DATE,'Balanced test','EUR',%s,%s)
            """,
            (journal_id, org_a, creator, approver),
        )
        connection.execute(
            """
            INSERT INTO journal_lines(organization_id,entry_id,account_id,debit_minor,currency_code)
            VALUES (%s,%s,%s,1000,'EUR')
            """,
            (org_a, journal_id, account_a),
        )
        connection.execute(
            """
            INSERT INTO journal_lines(organization_id,entry_id,account_id,credit_minor,currency_code)
            VALUES (%s,%s,%s,1000,'EUR')
            """,
            (org_a, journal_id, account_b),
        )
        connection.execute(
            "UPDATE journal_entries SET status='posted',posted_at=now() WHERE id=%s",
            (journal_id,),
        )

        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                "UPDATE journal_entries SET description='tampered' WHERE id=%s",
                (journal_id,),
            )

        bad_journal = str(uuid4())
        connection.execute(
            """
            INSERT INTO journal_entries(
              id,organization_id,entry_number,entry_date,description,currency_code,
              created_by,approved_by
            ) VALUES (%s,%s,2,CURRENT_DATE,'Unbalanced test','EUR',%s,%s)
            """,
            (bad_journal, org_a, creator, approver),
        )
        connection.execute(
            """
            INSERT INTO journal_lines(organization_id,entry_id,account_id,debit_minor,currency_code)
            VALUES (%s,%s,%s,1000,'EUR')
            """,
            (org_a, bad_journal, account_a),
        )
        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                "UPDATE journal_entries SET status='posted',posted_at=now() WHERE id=%s",
                (bad_journal,),
            )
        connection.execute("RESET ROLE")

        product_id, warehouse_id, invoice_id = str(uuid4()), str(uuid4()), str(uuid4())
        connection.execute(
            """
            INSERT INTO products(id,organization_id,sku,name,unit,sale_price_minor,currency_code)
            VALUES (%s,%s,'TEST-1','Test product','unit',100,'EUR')
            """, (product_id,org_a)
        )
        connection.execute(
            "INSERT INTO warehouses(id,organization_id,name) VALUES (%s,%s,'Main')",
            (warehouse_id,org_a)
        )
        connection.execute(
            """
            INSERT INTO sales_invoices(
                id,organization_id,invoice_number,issue_date,status,subtotal_minor,
                tax_minor,total_minor,currency_code,created_by
            ) VALUES (%s,%s,1,CURRENT_DATE,'draft',100,0,100,'EUR',%s)
            """, (invoice_id,org_a,creator)
        )
        connection.execute(
            """
            INSERT INTO sales_invoice_lines(
                organization_id,invoice_id,product_id,warehouse_id,quantity,
                unit_price_minor,discount_minor,line_total_minor
            ) VALUES (%s,%s,%s,%s,1,100,0,100)
            """, (org_a,invoice_id,product_id,warehouse_id)
        )
        connection.execute(
            """
            INSERT INTO stock_movements(
                organization_id,product_id,warehouse_id,movement_type,quantity,
                source_type,source_id,created_by
            ) VALUES (%s,%s,%s,'issue',1,'sales_invoice',%s,%s)
            """, (org_a,product_id,warehouse_id,invoice_id,approver)
        )
        connection.execute(
            """
            UPDATE sales_invoices SET status='issued',approved_by=%s,issued_at=now()
            WHERE id=%s
            """, (approver,invoice_id)
        )
        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                "UPDATE sales_invoices SET issue_date=CURRENT_DATE+1 WHERE id=%s",
                (invoice_id,)
            )
        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                "UPDATE sales_invoice_lines SET discount_minor=1 WHERE invoice_id=%s",
                (invoice_id,)
            )
        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                "DELETE FROM stock_movements WHERE source_id=%s",
                (invoice_id,)
            )

        invalid_invoice_id = str(uuid4())
        connection.execute(
            """
            INSERT INTO sales_invoices(
                id,organization_id,invoice_number,issue_date,status,subtotal_minor,
                tax_minor,total_minor,currency_code,created_by
            ) VALUES (%s,%s,2,CURRENT_DATE,'draft',100,0,100,'EUR',%s)
            """, (invalid_invoice_id,org_a,creator)
        )
        connection.execute(
            """
            INSERT INTO sales_invoice_lines(
                organization_id,invoice_id,product_id,warehouse_id,quantity,
                unit_price_minor,discount_minor,line_total_minor
            ) VALUES (%s,%s,%s,%s,1,100,0,100)
            """, (org_a,invalid_invoice_id,product_id,warehouse_id)
        )
        with pytest.raises(psycopg.errors.RaiseException):
            connection.execute(
                """
                UPDATE sales_invoices SET status='issued',approved_by=%s,issued_at=now()
                WHERE id=%s
                """, (approver,invalid_invoice_id)
            )

        connection.execute("DROP OWNED BY sazehban_app_test")
        connection.execute("DROP ROLE sazehban_app_test")
