SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

-- Each exercise carries its own reviewed split. Nothing reads the per-muscle defaults.
ALTER TABLE muscle
    DROP COLUMN default_ppl_split,
    DROP COLUMN default_front_back_split;
