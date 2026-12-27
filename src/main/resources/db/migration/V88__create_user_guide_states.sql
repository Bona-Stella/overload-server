CREATE TABLE user_guide_states (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    home_state VARCHAR(16) NOT NULL DEFAULT 'UNSEEN'
        CHECK (home_state IN ('UNSEEN', 'SKIPPED', 'COMPLETED')),
    routine_state VARCHAR(16) NOT NULL DEFAULT 'UNSEEN'
        CHECK (routine_state IN ('UNSEEN', 'SKIPPED', 'COMPLETED')),
    workout_state VARCHAR(16) NOT NULL DEFAULT 'UNSEEN'
        CHECK (workout_state IN ('UNSEEN', 'SKIPPED', 'COMPLETED')),
    records_state VARCHAR(16) NOT NULL DEFAULT 'UNSEEN'
        CHECK (records_state IN ('UNSEEN', 'SKIPPED', 'COMPLETED')),
    replay_hint_claimed BOOLEAN NOT NULL DEFAULT FALSE
);
