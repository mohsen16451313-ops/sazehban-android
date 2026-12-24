import os
from pathlib import Path

import psycopg
import pytest


@pytest.mark.skipif(not os.getenv("DATABASE_URL"), reason="PostgreSQL test service is not configured")
def test_all_postgres_migrations_apply_and_enable_tenant_isolation():
    migration_dir = Path(__file__).parents[1] / "migrations"
    migration_files = sorted(migration_dir.glob("*.sql"))
    assert len(migration_files) >= 3

    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as connection:
        for migration in migration_files:
            connection.execute(migration.read_text(encoding="utf-8"))

        rows = connection.execute(
            """
            SELECT c.relname, c.relrowsecurity
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public'
              AND c.relname IN (
                'engine_providers', 'engine_runs', 'accounts',
                'journal_entries', 'journal_lines', 'sales_invoices',
                'stock_movements', 'audit_logs'
              )
            """
        ).fetchall()

        secured = {name for name, enabled in rows if enabled}
        assert {
            "engine_providers", "engine_runs", "accounts",
            "journal_entries", "journal_lines", "sales_invoices",
            "stock_movements", "audit_logs",
        }.issubset(secured)

        trigger_count = connection.execute(
            """
            SELECT COUNT(*) FROM pg_trigger
            WHERE NOT tgisinternal
              AND tgname IN ('journal_lines_immutable', 'audit_logs_no_update_delete')
            """
        ).fetchone()[0]
        assert trigger_count == 2
