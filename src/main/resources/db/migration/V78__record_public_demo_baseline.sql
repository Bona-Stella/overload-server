-- A commit marker for the existing shared account's daily sample replay.
CREATE TABLE public_demo_baseline (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE
        CHECK (user_id = '19ba717d-5187-4386-bdaa-89945b66be68'),
    baseline_date date NOT NULL CHECK (isfinite(baseline_date)),
    seeded_generation bigint NOT NULL CHECK (seeded_generation >= 0)
);

