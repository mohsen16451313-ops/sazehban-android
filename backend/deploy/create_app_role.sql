-- Run once as the database migration administrator, after creating the database.
-- Example:
-- psql "$MIGRATOR_DATABASE_URL" -v app_password="$SAZEHBAN_APP_DB_PASSWORD" \
--      -v db_name="sazehban" -v ON_ERROR_STOP=1 -f create_app_role.sql
CREATE ROLE sazehban_app
    LOGIN PASSWORD :'app_password'
    NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;

GRANT CONNECT ON DATABASE :"db_name" TO sazehban_app;
GRANT USAGE ON SCHEMA public TO sazehban_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO sazehban_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sazehban_app;

-- Future tables created by the migration owner inherit application grants.
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO sazehban_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO sazehban_app;
