SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE exercise_gif_access RENAME TO exercise_video_access;
ALTER TABLE exercise_video_access RENAME CONSTRAINT exercise_gif_access_pkey TO exercise_video_access_pkey;
ALTER TABLE exercise_video_access RENAME CONSTRAINT exercise_gif_access_user_id_fkey TO exercise_video_access_user_id_fkey;
