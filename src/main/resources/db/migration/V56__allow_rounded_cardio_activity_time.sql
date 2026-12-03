ALTER TABLE cardio_results
    DROP CONSTRAINT cardio_results_check1,
    ADD CONSTRAINT cardio_results_completion_check CHECK (
        (status = 'COMPLETED' AND started_at IS NOT NULL AND timer_ms IS NOT NULL
         AND active_ms IS NOT NULL AND corrected IS NOT NULL
         AND (corrected OR active_ms = timer_ms
              OR (timer_ms <= 86400000 AND active_ms = (timer_ms + 500) / 1000 * 1000)))
        OR (status = 'SKIPPED' AND timer_ms IS NULL AND active_ms IS NULL
            AND corrected IS NULL AND distance IS NULL AND average_bpm IS NULL)
    );
