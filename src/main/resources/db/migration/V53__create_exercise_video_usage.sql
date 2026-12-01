SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE TABLE exercise_video_usage (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    usage_date DATE NOT NULL DEFAULT DATE '0001-01-01',
    daily_attempts INTEGER NOT NULL DEFAULT 0 CHECK (daily_attempts >= 0),
    monthly_attempts INTEGER NOT NULL DEFAULT 0 CHECK (monthly_attempts >= daily_attempts)
);
