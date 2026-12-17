CREATE FUNCTION strip_goal_heart_rate(value jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT SET search_path = pg_catalog, public AS $$
    SELECT CASE jsonb_typeof(value)
        WHEN 'object' THEN coalesce((SELECT jsonb_object_agg(key, public.strip_goal_heart_rate(item))
            FROM jsonb_each(value) AS fields(key, item) WHERE key <> 'heartRateBpm'), '{}'::jsonb)
        WHEN 'array' THEN coalesce((SELECT jsonb_agg(public.strip_goal_heart_rate(item) ORDER BY position)
            FROM jsonb_array_elements(value) WITH ORDINALITY AS items(item, position)), '[]'::jsonb)
        ELSE value
    END
$$;

CREATE FUNCTION clear_goal_heart_rate() RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE field record;
DECLARE trigger_name name;
DECLARE active_triggers name[];
DECLARE needs_cleanup boolean;
BEGIN
    UPDATE routine_cardio_placements SET heart_rate_min_bpm = NULL, heart_rate_max_bpm = NULL
    WHERE heart_rate_min_bpm IS NOT NULL OR heart_rate_max_bpm IS NOT NULL;

    FOR field IN SELECT a.attrelid::regclass AS relation, a.attname AS column_name
        FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relkind = 'r' AND a.attnum > 0 AND NOT a.attisdropped
          AND a.atttypid = 'jsonb'::regtype
    LOOP
        EXECUTE format('SELECT EXISTS(SELECT FROM %s WHERE %I @? ''$.**.heartRateBpm'')', field.relation, field.column_name)
          INTO STRICT needs_cleanup;
        IF NOT needs_cleanup THEN CONTINUE; END IF;
        EXECUTE format('LOCK TABLE %s IN SHARE ROW EXCLUSIVE MODE', field.relation);
        SELECT coalesce(array_agg(tgname), ARRAY[]::name[]) INTO active_triggers FROM pg_trigger
          WHERE tgrelid = field.relation AND NOT tgisinternal AND tgenabled = 'O';
        FOREACH trigger_name IN ARRAY active_triggers LOOP
            EXECUTE format('ALTER TABLE %s DISABLE TRIGGER %I', field.relation, trigger_name);
        END LOOP;
        EXECUTE format('UPDATE %s SET %I = public.strip_goal_heart_rate(%I) WHERE %I @? ''$.**.heartRateBpm''',
            field.relation, field.column_name, field.column_name, field.column_name);
        FOREACH trigger_name IN ARRAY active_triggers LOOP
            EXECUTE format('ALTER TABLE %s ENABLE TRIGGER %I', field.relation, trigger_name);
        END LOOP;
    END LOOP;
END;
$$;

SELECT clear_goal_heart_rate();
SELECT clear_average_bpm();

ALTER TABLE routine_cardio_placements ADD CONSTRAINT routine_cardio_no_target_heart_rate
    CHECK (heart_rate_min_bpm IS NULL AND heart_rate_max_bpm IS NULL);

CREATE TABLE exercise_video_grant_guard (
    singleton boolean PRIMARY KEY CHECK (singleton),
    last_checked_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
INSERT INTO exercise_video_grant_guard(singleton) VALUES (true);

CREATE FUNCTION check_exercise_video_grant_limit() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM new_grants) THEN RETURN NULL; END IF;
    -- At repeatable-read isolation a concurrent update forces a retry instead of using a stale grant count.
    UPDATE exercise_video_grant_guard SET last_checked_at = clock_timestamp() WHERE singleton;
    IF (SELECT count(*) FROM exercise_video_access WHERE user_id NOT IN
            ('19ba717d-5187-4386-bdaa-89945b66be68', '3c395d21-a451-47af-88fe-6951aaa4c5d7')) > 3 THEN
        RAISE EXCEPTION 'Video grants require an eligible account and at most three active PLUS grants' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

DO $$ BEGIN
    IF (SELECT count(*) FROM exercise_video_access WHERE user_id NOT IN
            ('19ba717d-5187-4386-bdaa-89945b66be68', '3c395d21-a451-47af-88fe-6951aaa4c5d7')) > 3 THEN
        RAISE EXCEPTION 'Review existing PLUS video grants before applying the limit' USING ERRCODE = '23514';
    END IF;
END $$;

CREATE TRIGGER exercise_video_grant_limit_insert AFTER INSERT ON exercise_video_access
    REFERENCING NEW TABLE AS new_grants FOR EACH STATEMENT EXECUTE FUNCTION check_exercise_video_grant_limit();
CREATE TRIGGER exercise_video_grant_limit_update AFTER UPDATE ON exercise_video_access
    REFERENCING NEW TABLE AS new_grants FOR EACH STATEMENT EXECUTE FUNCTION check_exercise_video_grant_limit();
