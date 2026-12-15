-- Shared physical workout deletion for authenticated resets, withdrawals and sealed restores.
CREATE FUNCTION delete_owner_workout(p_owner uuid, p_generation bigint) RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    DELETE FROM daily_training_assessments WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM workout_assessment_benchmarks WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM record_change_events e USING workout_sessions s
    WHERE e.session_id = s.id AND s.user_id = p_owner AND s.data_generation = p_generation;
    DELETE FROM performed_sets p USING workout_sessions s
    WHERE p.session_id = s.id AND s.user_id = p_owner AND s.data_generation = p_generation;
    DELETE FROM cardio_results c USING workout_sessions s
    WHERE c.session_id = s.id AND s.user_id = p_owner AND s.data_generation = p_generation;
    UPDATE session_weight_approval_requests r SET expected_approval_event_id = NULL
    FROM workout_sessions s
    WHERE r.session_id = s.id AND s.user_id = p_owner AND s.data_generation = p_generation
    AND r.expected_approval_event_id IS NOT NULL;
    DELETE FROM progress_change_events WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM session_weight_approval_requests r USING workout_sessions s
    WHERE r.session_id = s.id AND s.user_id = p_owner AND s.data_generation = p_generation;
    DELETE FROM session_exercises WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM workout_sessions WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_weekly_assessments WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_policies WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_analysis_versions WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_temporary_plans WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_routines WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM deload_periods WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM workout_calendar_control WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM weekly_schedule_versions WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM weekly_schedule_state WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM weekly_schedule_presets WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM routine_plan_history WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM routine_weight_placements WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM routine_cardio_placements WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM routines WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM exercise_combination_memos WHERE user_id = p_owner AND data_generation = p_generation;
    DELETE FROM user_workout_settings WHERE user_id = p_owner AND data_generation = p_generation;
END;
$$;

ALTER TABLE users ADD COLUMN recovery_auth_version uuid NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN recovery_auth_locked boolean NOT NULL DEFAULT false,
    ADD COLUMN recovery_reset_generation bigint;
CREATE TABLE recovery_binding (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    token uuid,
    restored boolean NOT NULL DEFAULT false
);
INSERT INTO recovery_binding DEFAULT VALUES;
CREATE TABLE recovery_receipts (
    event_id uuid PRIMARY KEY
);

-- The dblink extension and server mapping are installed by the recovery operator.
-- The default, unbound database is for local development and tests.
CREATE FUNCTION recovery_service_open(required boolean) RETURNS boolean
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE active_token uuid;
DECLARE allowed boolean;
BEGIN
    SELECT token INTO STRICT active_token FROM recovery_binding;
    IF active_token IS NULL THEN
        RETURN NOT required;
    END IF;
    SELECT permitted INTO STRICT allowed FROM recovery_link.dblink('overload_recovery_control',
        format('SELECT recovery_guard.permits(%L::uuid)', active_token)) AS gate(permitted boolean);
    RETURN allowed;
END;
$$;

CREATE FUNCTION recovery_stage(owner uuid, operation text, event_id uuid, generation bigint) RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE active_token uuid;
BEGIN
    SELECT token INTO STRICT active_token FROM recovery_binding;
    IF active_token IS NULL THEN RETURN; END IF;
    PERFORM recovery_link.dblink_exec('overload_recovery_control', format(
        'CALL recovery_guard.stage(%L::uuid, %L::uuid, %L::uuid, %L, %L::bigint, %L::xid8)',
        active_token, owner, event_id, operation, generation, pg_current_xact_id()));
    INSERT INTO recovery_receipts VALUES (event_id);
END;
$$;

CREATE FUNCTION recovery_user_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM recovery_stage(OLD.id, 'WITHDRAW', gen_random_uuid(), NULL);
        RETURN OLD;
    END IF;
    IF NEW.data_generation IS DISTINCT FROM OLD.data_generation THEN
        NEW.recovery_reset_generation := NEW.data_generation;
        PERFORM recovery_stage(NEW.id, 'RESET', gen_random_uuid(), NEW.data_generation);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER recovery_reset BEFORE UPDATE OF data_generation ON users
    FOR EACH ROW EXECUTE FUNCTION recovery_user_change();
CREATE TRIGGER recovery_withdraw BEFORE DELETE ON users FOR EACH ROW EXECUTE FUNCTION recovery_user_change();

CREATE FUNCTION recovery_auth_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE owner uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.user_id ELSE NEW.user_id END;
DECLARE revision uuid := gen_random_uuid();
BEGIN
    UPDATE users SET recovery_auth_version = revision WHERE id = owner;
    IF FOUND THEN
        PERFORM recovery_stage(owner, 'AUTH', revision, NULL);
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER recovery_identity AFTER INSERT OR UPDATE OR DELETE ON auth_identities
    FOR EACH ROW EXECUTE FUNCTION recovery_auth_change();
CREATE TRIGGER recovery_contact AFTER INSERT OR UPDATE OR DELETE ON user_reauthentication_emails
    FOR EACH ROW EXECUTE FUNCTION recovery_auth_change();

CREATE FUNCTION recovery_settle() RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE active_token uuid;
DECLARE pending record;
DECLARE outcome text;
BEGIN
    SELECT token INTO STRICT active_token FROM recovery_binding;
    IF active_token IS NULL THEN RETURN; END IF;
    FOR pending IN SELECT * FROM recovery_link.dblink('overload_recovery_control', format(
        'SELECT event_id, local_xid FROM recovery_guard.pending(%L::uuid)', active_token))
            AS event(event_id uuid, local_xid xid8)
    LOOP
        IF EXISTS (SELECT FROM recovery_receipts WHERE event_id = pending.event_id) THEN
            outcome := 'COMMITTED';
        ELSIF pg_xact_status(pending.local_xid) = 'aborted' THEN
            outcome := 'ABORTED';
        ELSE
            CONTINUE;
        END IF;
        PERFORM recovery_link.dblink_exec('overload_recovery_control', format(
            'CALL recovery_guard.settle(%L::uuid, %L::uuid, %L)', active_token, pending.event_id, outcome));
        DELETE FROM recovery_receipts WHERE event_id = pending.event_id;
    END LOOP;
END;
$$;

