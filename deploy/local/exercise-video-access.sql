-- Explicit psql invocation with -v user_id=<UUID> -v grant_access=true|false.
\set ON_ERROR_STOP on
\if :{?user_id}
\else
    \echo 'user_id is required'
    SELECT 1/0;
\endif
\if :{?grant_access}
\else
    \echo 'grant_access is required'
    SELECT 1/0;
\endif

BEGIN;
SELECT :'grant_access' IN ('true', 'false') AS valid_access_mode \gset
\if :valid_access_mode
\else
    \echo 'grant_access must be true or false'
    SELECT 1/0;
\endif
SELECT EXISTS (SELECT 1 FROM users WHERE id = :'user_id'::uuid) AS member_exists,
       :'user_id'::uuid IN ('3c395d21-a451-47af-88fe-6951aaa4c5d7',
                           '19ba717d-5187-4386-bdaa-89945b66be68') AS test_account \gset
\if :member_exists
\else
    \echo 'Member UUID not found'
    SELECT 1/0;
\endif
\if :test_account
    \if :grant_access
        \echo 'TEST accounts cannot be granted PLUS'
        SELECT 1/0;
    \endif
\endif
\echo 'Before'
SELECT user_id, granted_at FROM exercise_video_access WHERE user_id = :'user_id'::uuid;
\if :grant_access
    INSERT INTO exercise_video_access(user_id) VALUES (:'user_id'::uuid) ON CONFLICT DO NOTHING;
\else
    DELETE FROM exercise_video_access WHERE user_id = :'user_id'::uuid;
\endif
\echo 'After'
SELECT user_id, granted_at FROM exercise_video_access WHERE user_id = :'user_id'::uuid;
COMMIT;
