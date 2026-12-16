CREATE TABLE notices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    notice_key text NOT NULL UNIQUE CHECK (notice_key ~ '^[a-z0-9][a-z0-9-]{0,79}$'),
    title text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    body text NOT NULL CHECK (char_length(btrim(body)) BETWEEN 1 AND 30000),
    type text NOT NULL CHECK (type IN ('GENERAL', 'UPDATE', 'POLICY', 'GUIDE')),
    importance text NOT NULL DEFAULT 'NORMAL' CHECK (importance IN ('NORMAL', 'IMPORTANT')),
    status text NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED')),
    revision integer NOT NULL DEFAULT 1 CHECK (revision > 0),
    published_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    effective_on date,
    terms_version text CHECK (terms_version ~ '^[0-9]+[.][0-9]+$' AND char_length(terms_version) <= 20),
    privacy_version text CHECK (privacy_version ~ '^[0-9]+[.][0-9]+$' AND char_length(privacy_version) <= 20),
    CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL))
);

CREATE INDEX notices_published_order ON notices (published_at DESC, id DESC) WHERE status = 'PUBLISHED';

CREATE TABLE account_notice_reads (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    notice_id uuid NOT NULL REFERENCES notices(id) ON DELETE CASCADE,
    read_revision integer NOT NULL CHECK (read_revision > 0),
    read_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (user_id, notice_id)
);
