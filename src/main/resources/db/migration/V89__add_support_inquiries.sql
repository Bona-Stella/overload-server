SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE TABLE support_inquiries (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind text NOT NULL CHECK (kind IN ('BUG', 'FEATURE', 'GENERAL')),
    body text NOT NULL CHECK (char_length(btrim(body)) > 0 AND char_length(body) <= 2000),
    app_version text CHECK (char_length(app_version) <= 32),
    execution text CHECK (execution IN ('browser', 'standalone')),
    error_detail jsonb CHECK (error_detail IS NULL OR (kind = 'BUG' AND jsonb_typeof(error_detail) = 'object')),
    status text NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED', 'IN_PROGRESS', 'DONE')),
    created_at timestamptz NOT NULL,
    completed_at timestamptz,
    CHECK ((status = 'DONE') = (completed_at IS NOT NULL))
);

CREATE INDEX support_inquiries_owner ON support_inquiries (user_id, created_at DESC);
CREATE INDEX support_inquiries_listing ON support_inquiries (kind, created_at DESC, id DESC);
CREATE INDEX support_inquiries_completed ON support_inquiries (completed_at) WHERE status = 'DONE';
