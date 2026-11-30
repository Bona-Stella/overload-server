CREATE TABLE auth_device_sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id UUID NOT NULL,
    spring_session_primary_id CHAR(36) NOT NULL UNIQUE REFERENCES spring_session(primary_id) ON DELETE CASCADE,
    login_started_at TIMESTAMPTZ NOT NULL,
    last_authenticated_at TIMESTAMPTZ NOT NULL,
    os TEXT,
    browser TEXT,
    device_type TEXT CHECK (device_type IN ('DESKTOP', 'MOBILE', 'TABLET'))
);

CREATE INDEX auth_device_sessions_user_device_activity_idx
    ON auth_device_sessions (user_id, device_id, last_authenticated_at DESC);
