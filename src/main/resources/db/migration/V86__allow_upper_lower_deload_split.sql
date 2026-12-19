SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE deload_periods
    DROP CONSTRAINT deload_initial_method_split,
    DROP CONSTRAINT deload_current_method_split,
    ADD CONSTRAINT deload_initial_method_split CHECK (
        (method, split) IN (('KEEP','ORIGINAL'), ('THREE','PPL'), ('THREE','EQUAL'),
            ('TWO','FRONT_BACK'), ('TWO','UPPER_LOWER'), ('TWO','EQUAL'), ('FREE','FREE'), ('REST','REST'))),
    ADD CONSTRAINT deload_current_method_split CHECK (
        (current_method, current_split) IN (('KEEP','ORIGINAL'), ('THREE','PPL'), ('THREE','EQUAL'),
            ('TWO','FRONT_BACK'), ('TWO','UPPER_LOWER'), ('TWO','EQUAL'), ('FREE','FREE'), ('REST','REST')));
