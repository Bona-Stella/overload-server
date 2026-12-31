-- Executed in a fresh, private restore target in the same transaction as recovery_facts.
-- The source has been fenced and the control database has verified the journal.
DO $reconcile$
DECLARE item record;
DECLARE generation_table regclass;
DECLARE floor bigint := current_setting('overload.recovery_generation')::bigint;
DECLARE job_token uuid := current_setting('overload.recovery_token')::uuid;
BEGIN
    IF floor <= coalesce((SELECT max(data_generation) FROM users), -1) OR
        NOT EXISTS (SELECT FROM recovery_binding WHERE token IS NOT NULL) THEN
        RAISE EXCEPTION 'Invalid restore generation or source lineage';
    END IF;

    ALTER TABLE users DISABLE TRIGGER recovery_reset;
    ALTER TABLE users DISABLE TRIGGER recovery_withdraw;
    ALTER TABLE auth_identities DISABLE TRIGGER recovery_identity;

    -- Includes OIDC state, CSRF, email proofs and device sessions via their Spring session.
    TRUNCATE spring_session, spring_session_attributes, auth_device_sessions,
        email_otp_challenges, email_otp_limits, email_otp_login_claims, email_otp_rate_limits,
        google_signup_attempts, recovery_receipts;
    UPDATE account_login_boundary SET generation = generation + 1;
    -- A request from a backup cannot reset the newer restored generation.
    IF to_regclass('public.admin_demo_reset') IS NOT NULL THEN
        UPDATE admin_demo_reset SET result='STALE',completed_at=clock_timestamp() WHERE result='PENDING';
        DELETE FROM admin_demo_worker;
    END IF;

    PERFORM set_config('overload.recovery_reconciling', 'on', true);
    UPDATE workout_sessions s SET deleted_at=statement_timestamp()
        FROM recovery_erasures e WHERE e.operation='ERASE_SESSION' AND s.id=e.record_id AND s.user_id=e.owner AND s.deleted_at IS NULL;
    UPDATE performed_sets p SET deleted_at=statement_timestamp()
        FROM workout_sessions s, recovery_erasures e WHERE p.session_id=s.id AND p.deleted_at IS NULL
          AND e.operation='ERASE_SET' AND e.record_id=p.id AND e.owner=s.user_id;
    UPDATE cardio_results c SET deleted_at=statement_timestamp()
        FROM workout_sessions s, recovery_erasures e WHERE c.session_id=s.id AND c.deleted_at IS NULL
          AND e.operation='ERASE_CARDIO' AND e.record_id=c.id AND e.owner=s.user_id;

    FOR item IN
        SELECT u.id, u.data_generation, f.withdrawn, f.reset_generation
        FROM users u JOIN recovery_facts f ON f.owner = u.id
        WHERE f.withdrawn OR f.reset_generation > u.data_generation
    LOOP
        PERFORM delete_owner_workout(item.id, item.data_generation);
        IF item.withdrawn THEN
            DELETE FROM google_identity_change_versions WHERE user_id = item.id;
            DELETE FROM auth_identities WHERE user_id = item.id;
            DELETE FROM users WHERE id = item.id;
        ELSE
            UPDATE users SET data_generation = item.reset_generation,
                recovery_reset_generation = item.reset_generation WHERE id = item.id;
            INSERT INTO user_workout_settings(user_id, data_generation) VALUES (item.id, item.reset_generation);
            INSERT INTO deload_analysis_versions(user_id,data_generation,version,enabled,epoch,recorded_at,epoch_started_at,reason)
                VALUES (item.id,item.reset_generation,0,true,0,statement_timestamp(),statement_timestamp(),'INITIAL');
            WITH preset AS (
                INSERT INTO weekly_schedule_presets(user_id,data_generation,id,display_order)
                VALUES (item.id,item.reset_generation,gen_random_uuid(),1) RETURNING id
            )
            INSERT INTO weekly_schedule_state(user_id,data_generation,active_preset_id)
                SELECT item.id,item.reset_generation,id FROM preset;
        END IF;
    END LOOP;

    -- Backed-up credentials remain reserved, but cannot authenticate unless the
    -- complete credential/contact revision matches the independent committed history.
    UPDATE users u SET recovery_auth_locked = NOT EXISTS (
        SELECT FROM recovery_facts f WHERE f.owner = u.id AND f.auth_version = u.recovery_auth_version
    );

    -- Resolve every deferred check left by withdrawal and reset, such as the V24 schedule
    -- and V87 email FKs. ALTER TABLE refuses a table with pending trigger events.
    SET CONSTRAINTS ALL IMMEDIATE;

    -- Rekey the existing relational model. Defer FK checks, then enforce them
    -- before commit. Do not run derived-data and immutability triggers on rekey.
    CREATE TEMP TABLE recovery_keys ON COMMIT DROP AS
        SELECT c.conrelid::regclass AS relation, c.conname, c.condeferrable, c.condeferred
        FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
        WHERE n.nspname = 'public' AND c.contype = 'f'
          AND EXISTS (SELECT FROM pg_attribute a
              WHERE a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) AND a.attname = 'data_generation');
    CREATE TEMP TABLE recovery_tables ON COMMIT DROP AS
        SELECT table_name::text AS name FROM information_schema.columns
        WHERE table_schema = 'public' AND column_name = 'data_generation'
            AND table_name IN (SELECT tablename FROM pg_tables WHERE schemaname = 'public');
    CREATE TEMP TABLE recovery_triggers ON COMMIT DROP AS
        SELECT tgrelid::regclass AS relation, tgname FROM pg_trigger
        WHERE NOT tgisinternal AND tgenabled = 'O' AND tgrelid IN (
            SELECT format('public.%I', name)::regclass FROM recovery_tables
        );
    FOR item IN SELECT * FROM recovery_keys WHERE NOT condeferrable LOOP
        EXECUTE format('ALTER TABLE %s ALTER CONSTRAINT %I DEFERRABLE', item.relation, item.conname);
    END LOOP;
    SET CONSTRAINTS ALL DEFERRED;
    FOR item IN SELECT * FROM recovery_triggers LOOP
        EXECUTE format('ALTER TABLE %s DISABLE TRIGGER %I', item.relation, item.tgname);
    END LOOP;
    UPDATE users SET recovery_reset_generation = coalesce(recovery_reset_generation, data_generation), data_generation = floor;
    FOR generation_table IN SELECT format('public.%I', name)::regclass FROM recovery_tables WHERE name <> 'users' LOOP
        EXECUTE format('UPDATE %s SET data_generation = $1', generation_table) USING floor;
    END LOOP;
    UPDATE workout_sessions SET editor_device_id = gen_random_uuid(), writer_epoch = writer_epoch + 1,
        version = version + 1, local_revision = 0, last_snapshot_hash = NULL, last_snapshot_saved_at = NULL,
        timing_editor_started_at = greatest(date_trunc('milliseconds', statement_timestamp()), timing_editor_started_at),
        updated_at = greatest(statement_timestamp(), updated_at)
        WHERE status = 'ACTIVE';

    SET CONSTRAINTS ALL IMMEDIATE;
    FOR item IN SELECT * FROM recovery_triggers LOOP
        EXECUTE format('ALTER TABLE %s ENABLE TRIGGER %I', item.relation, item.tgname);
    END LOOP;
    FOR item IN SELECT * FROM recovery_keys WHERE NOT condeferrable LOOP
        EXECUTE format('ALTER TABLE %s ALTER CONSTRAINT %I NOT DEFERRABLE', item.relation, item.conname);
    END LOOP;
    ALTER TABLE users ENABLE TRIGGER recovery_reset;
    ALTER TABLE users ENABLE TRIGGER recovery_withdraw;
    ALTER TABLE auth_identities ENABLE TRIGGER recovery_identity;

    IF EXISTS (SELECT FROM users u JOIN recovery_facts f ON f.owner = u.id WHERE f.withdrawn
              OR f.reset_generation > u.recovery_reset_generation)
        OR EXISTS (SELECT FROM users WHERE data_generation <> floor)
        OR EXISTS (SELECT FROM spring_session) OR EXISTS (SELECT FROM email_otp_challenges) THEN
        RAISE EXCEPTION 'Restore verification failed';
    END IF;
    PERFORM clear_average_bpm();
    IF to_regprocedure('public.clear_goal_heart_rate()') IS NOT NULL THEN PERFORM clear_goal_heart_rate(); END IF;
    UPDATE recovery_binding SET token = job_token, restored = true;
END;
$reconcile$;

