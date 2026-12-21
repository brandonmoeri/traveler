-- PostgreSQL only. Flyway runs as the schema owner; the application connects as traveler_app.
-- traveler_app may INSERT and SELECT audit_log but not UPDATE, DELETE or TRUNCATE it, so the
-- append-only rule is enforced by the database rather than by convention.
-- NOTE: a later migration that re-grants "ON ALL TABLES" must re-revoke these on audit_log.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '${app_db_user}') THEN
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L', '${app_db_user}', '${app_db_password}');
    END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO ${app_db_user};
-- per-product unit serial sequences are created at runtime
GRANT CREATE ON SCHEMA public TO ${app_db_user};

GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ${app_db_user};
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO ${app_db_user};
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ${app_db_user};
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO ${app_db_user};

REVOKE UPDATE, DELETE, TRUNCATE ON audit_log FROM ${app_db_user};
REVOKE ALL ON flyway_schema_history FROM ${app_db_user};
GRANT SELECT ON flyway_schema_history TO ${app_db_user};
