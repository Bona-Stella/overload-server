CREATE FUNCTION recovery_stage_erasure(owner_id uuid, operation text, record_id uuid) RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE active_token uuid;
DECLARE event uuid := gen_random_uuid();
BEGIN
    SELECT token INTO STRICT active_token FROM recovery_binding;
    IF active_token IS NULL OR current_setting('overload.recovery_reconciling', true) = 'on' THEN RETURN; END IF;
    PERFORM recovery_link.dblink_exec('overload_recovery_control', format(
        'CALL recovery_guard.stage_erasure(%L::uuid,%L::uuid,%L::uuid,%L,%L::uuid,%L::xid8)',
        active_token, owner_id, event, operation, record_id, pg_current_xact_id()));
    INSERT INTO recovery_receipts VALUES (event);
END;
$$;

CREATE OR REPLACE FUNCTION preserve_performed_set_equipment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.deleted_at IS NULL
        AND ROW(NEW.manufacturer_id, NEW.load_type) IS DISTINCT FROM ROW(OLD.manufacturer_id, OLD.load_type) THEN
        RAISE EXCEPTION 'Immutable performed equipment' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION purge_workout_record_values() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE owner_id uuid;
DECLARE session_deleted timestamptz;
DECLARE kind text;
BEGIN
    IF NEW.deleted_at IS NULL THEN RETURN NEW; END IF;
    SELECT user_id, deleted_at INTO STRICT owner_id, session_deleted FROM workout_sessions WHERE id=NEW.session_id;
    kind := CASE TG_TABLE_NAME WHEN 'performed_sets' THEN 'SET' ELSE 'CARDIO' END;
    IF OLD.deleted_at IS NULL AND session_deleted IS NULL THEN
        PERFORM recovery_stage_erasure(owner_id, 'ERASE_' || kind, NEW.id);
    END IF;
    IF kind = 'SET' THEN
        NEW.ordinal := 1;
        NEW.weight := 0;
        NEW.reps := 1;
        NEW.completed_at := NEW.deleted_at;
        NEW.manufacturer_id := NULL;
        NEW.load_type := NULL;
        NEW.bodyweight_load := NULL;
        NEW.context_kind := 'UNVERIFIED';
        NEW.approval_request_id := NULL;
        NEW.approval_state_at_recording := 'UNVERIFIED';
        NEW.approved_weight_at_recording := NULL;
    ELSE
        NEW.status := 'SKIPPED';
        NEW.started_at := NULL;
        NEW.occurred_at := NEW.deleted_at;
        NEW.timer_ms := NULL;
        NEW.active_ms := NULL;
        NEW.corrected := NULL;
        NEW.distance := NULL;
        NEW.average_bpm := NULL;
        NEW.measurement := NULL;
    END IF;
    DELETE FROM record_change_events WHERE session_id=NEW.session_id AND record_kind=kind AND record_id=NEW.id
        AND change_kind <> 'DELETED';
    UPDATE record_change_events SET before_value='{}', after_value=NULL, change_context=NULL
        WHERE session_id=NEW.session_id AND record_kind=kind AND record_id=NEW.id AND change_kind='DELETED';
    RETURN NEW;
END;
$$;

CREATE FUNCTION purge_deleted_session_records() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.deleted_at IS NULL THEN RETURN NEW; END IF;
    IF OLD.deleted_at IS NULL THEN PERFORM recovery_stage_erasure(NEW.user_id, 'ERASE_SESSION', NEW.id); END IF;
    UPDATE performed_sets SET deleted_at=coalesce(deleted_at,NEW.deleted_at) WHERE session_id=NEW.id;
    UPDATE cardio_results SET deleted_at=coalesce(deleted_at,NEW.deleted_at) WHERE session_id=NEW.id;
    DELETE FROM record_change_events WHERE session_id=NEW.id AND record_kind<>'SESSION';
    RETURN NEW;
END;
$$;

CREATE TRIGGER purge_deleted_performed_set BEFORE UPDATE OF deleted_at ON performed_sets
    FOR EACH ROW EXECUTE FUNCTION purge_workout_record_values();
CREATE TRIGGER purge_deleted_cardio_result BEFORE UPDATE OF deleted_at ON cardio_results
    FOR EACH ROW EXECUTE FUNCTION purge_workout_record_values();
CREATE TRIGGER purge_deleted_session AFTER UPDATE OF deleted_at ON workout_sessions
    FOR EACH ROW EXECUTE FUNCTION purge_deleted_session_records();

-- Register previous logical deletions with the independent ledger before redacting them.
DO $$ DECLARE item record;
BEGIN
    FOR item IN SELECT user_id, id FROM workout_sessions WHERE deleted_at IS NOT NULL LOOP
        PERFORM recovery_stage_erasure(item.user_id, 'ERASE_SESSION', item.id);
    END LOOP;
    FOR item IN SELECT s.user_id, p.id FROM performed_sets p JOIN workout_sessions s ON s.id=p.session_id
        WHERE p.deleted_at IS NOT NULL AND s.deleted_at IS NULL LOOP
        PERFORM recovery_stage_erasure(item.user_id, 'ERASE_SET', item.id);
    END LOOP;
    FOR item IN SELECT s.user_id, c.id FROM cardio_results c JOIN workout_sessions s ON s.id=c.session_id
        WHERE c.deleted_at IS NOT NULL AND s.deleted_at IS NULL LOOP
        PERFORM recovery_stage_erasure(item.user_id, 'ERASE_CARDIO', item.id);
    END LOOP;
    UPDATE workout_sessions SET deleted_at=deleted_at WHERE deleted_at IS NOT NULL;
    UPDATE performed_sets SET deleted_at=deleted_at WHERE deleted_at IS NOT NULL;
    UPDATE cardio_results SET deleted_at=deleted_at WHERE deleted_at IS NOT NULL;
END $$;
