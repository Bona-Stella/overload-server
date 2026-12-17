-- Completion stores references. Closed correction history supplies the value at the original assessment.
CREATE INDEX record_change_set_history ON record_change_events(session_id,record_id,recorded_at,id)
    WHERE record_kind='SET' AND change_kind='CORRECTED' AND change_context IS NOT NULL;
CREATE INDEX workout_assessment_benchmark_source ON workout_sessions
    USING gin (completion_assessment_snapshot jsonb_path_ops) WHERE deleted_at IS NULL;

CREATE FUNCTION workout_evidence_reps(source_id uuid, set_ids jsonb, as_of text) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = pg_catalog, public AS $$
    SELECT coalesce(jsonb_agg(coalesce(c.original,p.reps) ORDER BY ids.position),'[]'::jsonb)
    FROM jsonb_array_elements_text(set_ids) WITH ORDINALITY ids(id,position)
    JOIN performed_sets p ON p.session_id=source_id AND p.id=ids.id::uuid AND p.deleted_at IS NULL
    LEFT JOIN LATERAL (
        SELECT (e.before_value->>'reps')::int AS original
        FROM record_change_events e
        WHERE e.session_id=p.session_id AND e.record_id=p.id AND e.record_kind='SET'
          AND e.change_kind='CORRECTED' AND e.change_context IS NOT NULL
          AND (e.change_context->>'sessionVersion')::bigint > as_of::bigint
        ORDER BY (e.change_context->>'sessionVersion')::bigint,e.recorded_at,e.id LIMIT 1
    ) c ON true
$$;

CREATE FUNCTION workout_assessment_evidence(source_id uuid, saved jsonb) RETURNS jsonb
LANGUAGE sql STABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT CASE WHEN NOT saved ? 'exercises' THEN saved ELSE jsonb_set(saved,'{exercises}',coalesce((
        SELECT jsonb_agg((item - 'benchmarkEvidence') || jsonb_build_object(
            'evaluatedReps',own.reps,'repsSum',own.total,'benchmarkEvidence',
            CASE WHEN jsonb_typeof(item->'benchmarkEvidence')='object'
                  AND jsonb_array_length(evidence.reps)=jsonb_array_length(item#>'{benchmarkEvidence,performedSetIds}')
                 THEN (item->'benchmarkEvidence') || jsonb_build_object('reps',evidence.reps,'repsSum',evidence.total)
                 ELSE null END) ORDER BY position)
        FROM jsonb_array_elements(saved->'exercises') WITH ORDINALITY t(item,position)
        CROSS JOIN LATERAL (
            SELECT reps, (SELECT coalesce(sum(value::bigint),0)::text FROM jsonb_array_elements_text(reps)) total
            FROM workout_evidence_reps(source_id,item->'evaluatedPerformedSetIds',saved->>'sessionVersion') reps
        ) own
        CROSS JOIN LATERAL (
            SELECT reps, (SELECT coalesce(sum(value::bigint),0)::text FROM jsonb_array_elements_text(reps)) total
            FROM workout_evidence_reps((item#>>'{benchmarkEvidence,sessionId}')::uuid,
                item#>'{benchmarkEvidence,performedSetIds}',item#>>'{benchmarkEvidence,sessionVersion}') reps
        ) evidence
    ),'[]')) END
$$;

CREATE FUNCTION workout_review_evidence(source_id uuid, saved jsonb) RETURNS jsonb
LANGUAGE sql STABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT CASE WHEN NOT saved ? 'exercises' THEN saved ELSE jsonb_set(saved,'{exercises}',coalesce((
        SELECT jsonb_agg(jsonb_set(item,'{guidance,sets}',coalesce((
            SELECT jsonb_agg(entry || jsonb_build_object('reps',(reps->>0)::int) ORDER BY set_position)
            FROM jsonb_array_elements(item#>'{guidance,sets}') WITH ORDINALITY s(entry,set_position)
            CROSS JOIN LATERAL workout_evidence_reps(source_id,jsonb_build_array(entry->'performedSetId'),saved->>'sessionVersion') reps
            WHERE jsonb_array_length(reps)=1
        ),'[]')) ORDER BY position)
        FROM jsonb_array_elements(saved->'exercises') WITH ORDINALITY t(item,position)
    ),'[]')) END
$$;

CREATE FUNCTION workout_assessment_references(saved jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT CASE WHEN NOT saved ? 'exercises' THEN saved ELSE jsonb_set(saved,'{exercises}',coalesce((
        SELECT jsonb_agg(CASE WHEN jsonb_typeof(item->'benchmarkEvidence')='object'
            THEN jsonb_set(item - 'evaluatedReps' - 'repsSum','{benchmarkEvidence}',(item->'benchmarkEvidence') - 'reps' - 'repsSum')
            ELSE item - 'evaluatedReps' - 'repsSum' END ORDER BY position)
        FROM jsonb_array_elements(saved->'exercises') WITH ORDINALITY t(item,position)
    ),'[]')) END
$$;

CREATE FUNCTION workout_review_references(saved jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT CASE WHEN NOT saved ? 'exercises' THEN saved ELSE jsonb_set(saved,'{exercises}',coalesce((
        SELECT jsonb_agg(jsonb_set(item,'{guidance,sets}',coalesce((
            SELECT jsonb_agg(entry - 'reps' ORDER BY set_position)
            FROM jsonb_array_elements(item#>'{guidance,sets}') WITH ORDINALITY s(entry,set_position)
        ),'[]')) ORDER BY position)
        FROM jsonb_array_elements(saved->'exercises') WITH ORDINALITY t(item,position)
    ),'[]')) END
$$;

-- The trigger path is shared by application deletion and the independent ledger replay.
CREATE FUNCTION workout_redaction_active() RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, public AS $$
    SELECT pg_trigger_depth()>1 AND current_setting('overload.workout_redacting',true) IS NOT DISTINCT FROM 'on'
$$;

CREATE OR REPLACE FUNCTION preserve_workout_session_closure() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status<>'ACTIVE' AND (
        ROW(NEW.status,NEW.ended_at,NEW.closed_at,NEW.editor_device_id,
            NEW.writer_epoch,NEW.local_revision,NEW.last_snapshot_hash,NEW.last_snapshot_saved_at,NEW.last_workout_synced_at)
        IS DISTINCT FROM ROW(OLD.status,OLD.ended_at,OLD.closed_at,OLD.editor_device_id,
            OLD.writer_epoch,OLD.local_revision,OLD.last_snapshot_hash,OLD.last_snapshot_saved_at,OLD.last_workout_synced_at)
        OR (ROW(NEW.completion_assessment_snapshot,NEW.applied_plan_snapshot)
            IS DISTINCT FROM ROW(OLD.completion_assessment_snapshot,OLD.applied_plan_snapshot) AND NOT workout_redaction_active())
    ) THEN RAISE EXCEPTION 'Immutable workout closure facts' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION preserve_workout_session_initial_plan() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.user_id,NEW.data_generation,NEW.source_routine_id,
        NEW.started_at,NEW.workout_date,NEW.started_time_zone,NEW.started_device_id,NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id,OLD.user_id,OLD.data_generation,OLD.source_routine_id,
        OLD.started_at,OLD.workout_date,OLD.started_time_zone,OLD.started_device_id,OLD.created_at)
        OR NEW.initial_plan_snapshot IS DISTINCT FROM OLD.initial_plan_snapshot AND NOT workout_redaction_active()
    THEN RAISE EXCEPTION 'Immutable workout start facts' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION erased_workout_plan(plan jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT (plan - 'deloadOrigin') || '{"routineName":"삭제된 운동","weightExercises":[],"cardioActivities":[]}'::jsonb
        || CASE WHEN jsonb_typeof(plan->'deloadOrigin')='object' THEN jsonb_build_object('deloadOrigin',
            ((plan->'deloadOrigin') - 'content' - 'initialSource') || jsonb_build_object(
                'content','{"label":"삭제된 운동","weights":[],"cardio":[]}'::jsonb,
                'initialSource',jsonb_build_object('label','삭제된 운동','date',plan#>'{deloadOrigin,date}','weights','[]'::jsonb,'cardio','[]'::jsonb)))
            ELSE '{}'::jsonb END
$$;

CREATE OR REPLACE FUNCTION preserve_finished_weight_review() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status<>'ACTIVE' AND NEW.completion_weight_review_snapshot IS DISTINCT FROM OLD.completion_weight_review_snapshot
       AND NOT workout_redaction_active() THEN RAISE EXCEPTION 'Finished weight review is immutable'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION preserve_closed_workout_timeline() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status<>'ACTIVE' AND NOT workout_redaction_active() AND
       ROW(NEW.workout_timeline,NEW.timing_editor_started_at,NEW.timing_completed_at_checkpoint)
       IS DISTINCT FROM ROW(OLD.workout_timeline,OLD.timing_editor_started_at,OLD.timing_completed_at_checkpoint)
    THEN RAISE EXCEPTION 'Closed workout timeline is immutable'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION preserve_closed_weight_timing() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status<>'ACTIVE' AND NEW.weight_timing_snapshot IS DISTINCT FROM OLD.weight_timing_snapshot
       AND NOT workout_redaction_active() THEN RAISE EXCEPTION 'Closed workout timing is immutable'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION preserve_daily_training_origin() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ((OLD.first_session_id IS NOT NULL OR OLD.first_missed_at IS NOT NULL) AND NEW.first_session_id IS DISTINCT FROM OLD.first_session_id
        OR OLD.first_missed_at IS NOT NULL AND ROW(NEW.first_missed_at,NEW.missed_schedule_version,NEW.missed_routine_id,NEW.missed_plan_version)
           IS DISTINCT FROM ROW(OLD.first_missed_at,OLD.missed_schedule_version,OLD.missed_routine_id,OLD.missed_plan_version))
        AND NOT workout_redaction_active()
    THEN RAISE EXCEPTION 'Immutable first training evidence' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;

-- An explicit approval survives independently of its erased workout. No change to the routine value or approval order.
ALTER TABLE progress_change_events DROP CONSTRAINT progress_change_events_check1;
ALTER TABLE progress_change_events ADD CONSTRAINT progress_change_session_scope CHECK (
    (session_id IS NULL AND session_exercise_id IS NULL AND approval_request_id IS NULL AND source IN ('ROUTINE_EDITOR','WORKOUT'))
    OR (source='WORKOUT' AND session_id IS NOT NULL AND session_exercise_id IS NOT NULL AND approval_request_id IS NOT NULL)
);

-- A tombstone reserves the record UUID within the session, independent of the deleted placement.
ALTER TABLE performed_sets ALTER COLUMN session_exercise_id DROP NOT NULL;
ALTER TABLE cardio_results ALTER COLUMN session_activity_id DROP NOT NULL;
ALTER TABLE performed_sets ADD CONSTRAINT performed_set_session FOREIGN KEY(session_id) REFERENCES workout_sessions(id);
ALTER TABLE cardio_results ADD CONSTRAINT cardio_result_session FOREIGN KEY(session_id) REFERENCES workout_sessions(id);
ALTER TABLE performed_sets ADD CONSTRAINT performed_set_live_placement CHECK (deleted_at IS NOT NULL OR session_exercise_id IS NOT NULL);
ALTER TABLE cardio_results ADD CONSTRAINT cardio_result_live_placement CHECK (deleted_at IS NOT NULL OR session_activity_id IS NOT NULL);

-- Deload scheduling only needs proof that activity occurred, without its exact timestamp.
ALTER TABLE workout_sessions ADD COLUMN had_deload_activity boolean NOT NULL DEFAULT false;
UPDATE workout_sessions SET had_deload_activity=true WHERE first_deload_activity_at IS NOT NULL;
ALTER TABLE workout_sessions DROP COLUMN first_deload_activity_at;
ALTER TABLE workout_sessions ADD CONSTRAINT workout_deload_activity_scope
    CHECK (NOT had_deload_activity OR deload_period_id IS NOT NULL);
ALTER TABLE workout_sessions ADD CONSTRAINT workout_abandoned_empty
    CHECK (abandoned_at IS NULL OR (deload_period_id IS NOT NULL AND NOT had_deload_activity AND deleted_at IS NOT NULL AND status<>'ACTIVE'));
CREATE INDEX workout_deload_activity ON workout_sessions(user_id,data_generation,deload_period_id) WHERE had_deload_activity;

CREATE OR REPLACE FUNCTION preserve_deload_activity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (OLD.had_deload_activity AND NOT NEW.had_deload_activity)
        OR (OLD.abandoned_at IS NOT NULL AND NEW.abandoned_at IS DISTINCT FROM OLD.abandoned_at)
    THEN RAISE EXCEPTION 'Immutable deload activity or abandonment' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION remember_deload_activity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.deleted_at IS NOT NULL THEN RETURN NEW; END IF;
    IF TG_TABLE_NAME='cardio_results' THEN
        IF NEW.status<>'COMPLETED' OR NEW.active_ms<=0 THEN RETURN NEW; END IF;
    END IF;
    UPDATE workout_sessions SET had_deload_activity=true
    WHERE id=NEW.session_id AND deload_period_id IS NOT NULL AND NOT had_deload_activity;
    RETURN NEW;
END;
$$;

CREATE FUNCTION purge_workout_derivations() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE source workout_sessions%ROWTYPE;
DECLARE erased_session boolean := TG_TABLE_NAME='workout_sessions';
DECLARE erased_set boolean := TG_TABLE_NAME='performed_sets';
DECLARE slot uuid;
DECLARE evidence_match jsonb;
DECLARE previous_setting text := current_setting('overload.workout_redacting',true);
BEGIN
    IF erased_session THEN
        source := NEW;
        -- Empty deload abandonment keeps the plan seal used by its existing retry contract.
        IF source.abandoned_at IS NOT NULL THEN RETURN NEW; END IF;
    ELSE
        SELECT * INTO STRICT source FROM workout_sessions WHERE id=NEW.session_id;
        IF source.deleted_at IS NOT NULL THEN RETURN NEW; END IF;
        IF erased_set THEN slot := OLD.session_exercise_id; END IF;
    END IF;

    PERFORM set_config('overload.workout_redacting','on',true);
    IF erased_session OR erased_set THEN
        evidence_match := CASE WHEN erased_session THEN jsonb_build_object('sessionId',source.id)
            ELSE jsonb_build_object('sessionId',source.id,'performedSetIds',jsonb_build_array(NEW.id)) END;
        UPDATE workout_sessions s SET version=s.version+1,updated_at=greatest(s.updated_at,statement_timestamp()),
            completion_assessment_snapshot=jsonb_set(s.completion_assessment_snapshot,'{exercises}',(
            SELECT jsonb_agg(CASE WHEN item->'benchmarkEvidence' @> evidence_match
                THEN jsonb_set(item,'{benchmarkEvidence}','null') ELSE item END ORDER BY position)
            FROM jsonb_array_elements(s.completion_assessment_snapshot->'exercises') WITH ORDINALITY t(item,position)
        ))
        WHERE s.user_id=source.user_id AND s.data_generation=source.data_generation AND s.deleted_at IS NULL AND s.id<>source.id
          AND s.completion_assessment_snapshot @> jsonb_build_object('exercises',
              jsonb_build_array(jsonb_build_object('benchmarkEvidence',evidence_match)));

        DELETE FROM workout_assessment_benchmarks b WHERE b.session_id=source.id AND
            (erased_session OR b.session_exercise_id=slot);
    END IF;

    IF erased_session THEN
        UPDATE workout_sessions s SET
            initial_plan_snapshot=erased_workout_plan(s.initial_plan_snapshot),
            applied_plan_snapshot='{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',
            completion_assessment_snapshot=CASE WHEN s.completion_assessment_snapshot IS NULL THEN NULL
                ELSE s.completion_assessment_snapshot || '{"exercises":[],"pendingApprovals":[],"overallWeightPlanComplete":null}'::jsonb END,
            completion_weight_review_snapshot=NULL,workout_timeline=NULL,weight_timing_snapshot=NULL,
            timing_completed_at_checkpoint=false,timing_editor_started_at=NULL
        WHERE s.id=source.id;
        UPDATE progress_change_events SET session_id=NULL,session_exercise_id=NULL,approval_request_id=NULL WHERE session_id=source.id;
        DELETE FROM session_weight_approval_requests WHERE session_id=source.id;
        DELETE FROM session_exercises WHERE session_id=source.id;
        UPDATE record_change_events SET before_value='{}',after_value=NULL WHERE session_id=source.id AND record_kind='SESSION';
    ELSIF source.status<>'ACTIVE' AND (NOT erased_set OR slot IS NOT NULL) THEN
        UPDATE workout_sessions s SET
            completion_assessment_snapshot=CASE WHEN NOT erased_set OR NOT coalesce(s.completion_assessment_snapshot ? 'exercises',false)
                THEN s.completion_assessment_snapshot ELSE s.completion_assessment_snapshot || jsonb_build_object(
                    'overallWeightPlanComplete',CASE WHEN s.deload_period_id IS NULL THEN null ELSE s.completion_assessment_snapshot->'overallWeightPlanComplete' END,
                    'exercises',(SELECT coalesce(jsonb_agg(CASE WHEN item->>'sessionExerciseId'=slot::text THEN
                         item || jsonb_build_object('eligible',false,'comparisonContext',null,'evaluatedPerformedSetIds',
                            (SELECT coalesce(jsonb_agg(id ORDER BY i),'[]') FROM jsonb_array_elements(item->'evaluatedPerformedSetIds') WITH ORDINALITY ids(id,i)
                             WHERE id<>to_jsonb(NEW.id)), 'benchmarkEvidence',null,'advice','UNAVAILABLE',
                            'adviceReason','PERFORMANCE_DELETED','reasonCodes',jsonb_build_array('PERFORMANCE_DELETED'))
                         ELSE item END ORDER BY position),'[]')
                        FROM jsonb_array_elements(s.completion_assessment_snapshot->'exercises') WITH ORDINALITY t(item,position)),
                    'pendingApprovals',(SELECT coalesce(jsonb_agg(item ORDER BY position),'[]')
                        FROM jsonb_array_elements(s.completion_assessment_snapshot->'pendingApprovals') WITH ORDINALITY t(item,position)
                        WHERE item->>'sessionExerciseId'<>slot::text)) END,
            completion_weight_review_snapshot=CASE WHEN NOT erased_set OR s.completion_weight_review_snapshot IS NULL
                THEN s.completion_weight_review_snapshot ELSE jsonb_set(s.completion_weight_review_snapshot,'{exercises}',(
                    SELECT coalesce(jsonb_agg(item ORDER BY position),'[]')
                    FROM jsonb_array_elements(s.completion_weight_review_snapshot->'exercises') WITH ORDINALITY t(item,position)
                    WHERE item->>'sessionExerciseId'<>slot::text)) END,
            workout_timeline=NULL,weight_timing_snapshot=NULL,timing_completed_at_checkpoint=false,timing_editor_started_at=NULL
        WHERE s.id=source.id;
    END IF;

    IF source.deload_period_id IS NULL THEN
        UPDATE daily_training_assessments SET state='UNKNOWN',needs_recheck=true,next_check_at=NULL,
            first_session_id=CASE WHEN erased_session AND first_session_id=source.id THEN NULL ELSE first_session_id END
        WHERE user_id=source.user_id AND data_generation=source.data_generation AND workout_date=source.workout_date;
        UPDATE deload_weekly_assessments SET status='PENDING',needs_recheck=true,revision=revision+1,
            e_numerator=NULL,e_denominator=NULL,n=NULL,operation=NULL,contribution_numerator=NULL,contribution_denominator=NULL,
            confirmed_at=NULL,input_revision='{"hash":"PENDING","revisions":{}}',updated_at=greatest(updated_at,statement_timestamp())
        WHERE user_id=source.user_id AND data_generation=source.data_generation
          AND week_start<=source.workout_date AND week_start+7>source.workout_date AND status<>'PENDING';
    END IF;
    PERFORM set_config('overload.workout_redacting',coalesce(previous_setting,''),true);
    RETURN NEW;
END;
$$;

-- The acknowledgement needs the deletion revision, which carries no performed values.
CREATE OR REPLACE FUNCTION purge_workout_record_values() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE owner_id uuid;
DECLARE session_deleted timestamptz;
DECLARE kind text;
BEGIN
    IF NEW.deleted_at IS NULL THEN RETURN NEW; END IF;
    SELECT user_id, deleted_at INTO STRICT owner_id, session_deleted FROM workout_sessions WHERE id=NEW.session_id;
    kind := CASE TG_TABLE_NAME WHEN 'performed_sets' THEN 'SET' ELSE 'CARDIO' END;
    IF OLD.deleted_at IS NULL AND session_deleted IS NULL THEN
        PERFORM recovery_stage_erasure(owner_id,'ERASE_' || kind,NEW.id);
    END IF;
    IF kind='SET' THEN
        NEW.session_exercise_id:=NULL;
        NEW.ordinal:=1; NEW.weight:=0; NEW.reps:=1; NEW.completed_at:=NEW.deleted_at;
        NEW.manufacturer_id:=NULL; NEW.load_type:=NULL; NEW.bodyweight_load:=NULL;
        NEW.context_kind:='UNVERIFIED'; NEW.approval_request_id:=NULL;
        NEW.approval_state_at_recording:='UNVERIFIED'; NEW.approved_weight_at_recording:=NULL;
    ELSE
        NEW.session_activity_id:=NULL;
        NEW.status:='SKIPPED'; NEW.started_at:=NULL; NEW.occurred_at:=NEW.deleted_at;
        NEW.timer_ms:=NULL; NEW.active_ms:=NULL; NEW.corrected:=NULL;
        NEW.distance:=NULL; NEW.average_bpm:=NULL; NEW.measurement:=NULL;
    END IF;
    DELETE FROM record_change_events WHERE session_id=NEW.session_id AND record_kind=kind AND record_id=NEW.id
        AND change_kind<>'DELETED';
    UPDATE record_change_events SET before_value='{}',after_value=NULL,
        change_context=CASE WHEN change_context ? 'sessionVersion' THEN
            jsonb_build_object('schemaVersion',1,'sessionVersion',change_context->'sessionVersion') END
    WHERE session_id=NEW.session_id AND record_kind=kind AND record_id=NEW.id AND change_kind='DELETED';
    RETURN NEW;
END;
$$;

-- The existing session trigger scrubs child rows first, releasing approval references.
CREATE TRIGGER workout_erasure_derivations AFTER UPDATE OF deleted_at ON workout_sessions
    FOR EACH ROW WHEN (NEW.deleted_at IS NOT NULL) EXECUTE FUNCTION purge_workout_derivations();
CREATE TRIGGER workout_erasure_derivations AFTER UPDATE OF deleted_at ON performed_sets
    FOR EACH ROW WHEN (NEW.deleted_at IS NOT NULL) EXECUTE FUNCTION purge_workout_derivations();
CREATE TRIGGER workout_erasure_derivations AFTER UPDATE OF deleted_at ON cardio_results
    FOR EACH ROW WHEN (NEW.deleted_at IS NOT NULL) EXECUTE FUNCTION purge_workout_derivations();

ALTER TABLE workout_sessions DISABLE TRIGGER workout_sessions_immutable_closure;
ALTER TABLE workout_sessions DISABLE TRIGGER workout_review_immutable;
UPDATE workout_sessions SET completion_assessment_snapshot=workout_assessment_references(completion_assessment_snapshot),
    completion_weight_review_snapshot=workout_review_references(completion_weight_review_snapshot)
WHERE completion_assessment_snapshot ? 'exercises' OR completion_weight_review_snapshot ? 'exercises';
ALTER TABLE workout_sessions ENABLE TRIGGER workout_sessions_immutable_closure;
ALTER TABLE workout_sessions ENABLE TRIGGER workout_review_immutable;

UPDATE workout_sessions SET deleted_at=deleted_at WHERE deleted_at IS NOT NULL;
UPDATE performed_sets p SET deleted_at=p.deleted_at FROM workout_sessions s
    WHERE p.session_id=s.id AND s.deleted_at IS NULL AND p.deleted_at IS NOT NULL;
UPDATE cardio_results c SET deleted_at=c.deleted_at FROM workout_sessions s
    WHERE c.session_id=s.id AND s.deleted_at IS NULL AND c.deleted_at IS NOT NULL;

COMMENT ON COLUMN workout_sessions.completion_assessment_snapshot IS 'Finish evaluation with source references. Erasure can invalidate derived evidence.';
