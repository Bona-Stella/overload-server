SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

LOCK TABLE public.exercise_definitions IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM public.exercise_definitions) THEN
        RAISE EXCEPTION 'V52 requires an empty exercise_definitions table. Existing definitions need a separate preservation decision.';
    END IF;
END
$$;

DROP TABLE public.exercise_definitions RESTRICT;
