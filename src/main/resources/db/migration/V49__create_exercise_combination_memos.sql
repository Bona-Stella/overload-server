SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE TABLE exercise_combination_memos (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    data_generation BIGINT NOT NULL,
    exercise_id UUID NOT NULL REFERENCES standard_exercise(id),
    manufacturer_id UUID REFERENCES manufacturer(id),
    load_type TEXT CHECK (load_type IN ('PLATE', 'STACK', 'DUMBBELL', 'BODYWEIGHT')),
    text TEXT CHECK (char_length(text) BETWEEN 1 AND 500),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation),
    UNIQUE NULLS NOT DISTINCT (user_id, data_generation, exercise_id, manufacturer_id, load_type),
    CHECK ((version = 0 AND text IS NULL AND updated_at IS NULL)
        OR (version > 0 AND updated_at IS NOT NULL))
);

CREATE TABLE exercise_combination_memo_writers (
    memo_id UUID NOT NULL REFERENCES exercise_combination_memos(id) ON DELETE CASCADE,
    writer_id UUID NOT NULL,
    last_revision BIGINT NOT NULL CHECK (last_revision > 0),
    body_hash BYTEA NOT NULL CHECK (octet_length(body_hash) = 32),
    PRIMARY KEY (memo_id, writer_id)
);
