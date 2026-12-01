SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

DROP FUNCTION initialize_workout_calendar(uuid, bigint);
