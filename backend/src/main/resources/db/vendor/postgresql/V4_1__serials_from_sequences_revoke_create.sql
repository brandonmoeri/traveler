-- PostgreSQL only. Continue each product's serials where its runtime sequence (unit_serial_p{id}, created
-- by the application before V4) left off, then drop the sequences. Runs as the schema owner; dropping a
-- sequence the application created needs the owner to be a superuser or a member of the app role.
DO $$
DECLARE
    s record;
BEGIN
    FOR s IN SELECT sequencename, last_value FROM pg_sequences
             WHERE schemaname = 'public' AND sequencename LIKE 'unit\_serial\_p%'
    LOOP
        UPDATE serial_counters SET next_value = coalesce(s.last_value, 0) + 1 WHERE name = s.sequencename;
        EXECUTE format('DROP SEQUENCE %I', s.sequencename);
    END LOOP;
END
$$;

-- The application no longer creates objects. V3_1 granted CREATE only for those sequences.
REVOKE CREATE ON SCHEMA public FROM ${app_db_user};
