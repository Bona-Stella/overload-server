SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE FUNCTION catalog_has_first_primary(exercise_id uuid) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT coalesce((SELECT m.is_active
        FROM exercise_muscle em JOIN muscle m ON m.id=em.muscle_id
        WHERE em.standard_exercise_id=exercise_id AND em.role='PRIMARY'
        ORDER BY em.primary_order LIMIT 1), false);
$$;

ALTER TABLE muscle
    ADD COLUMN baseline_min smallint,
    ADD COLUMN baseline_max smallint,
    ADD COLUMN focus_min smallint,
    ADD COLUMN focus_max smallint,
    ADD COLUMN guide_grade text,
    ADD COLUMN guide_source text,
    ADD CONSTRAINT muscle_guide_check CHECK (
        (baseline_min IS NULL AND baseline_max IS NULL AND focus_min IS NULL AND focus_max IS NULL
            AND guide_grade IS NULL AND guide_source IS NULL)
        OR (baseline_min IS NOT NULL AND baseline_max IS NOT NULL AND baseline_min > 0 AND baseline_max >= baseline_min
            AND ((focus_min IS NULL AND focus_max IS NULL) OR (focus_min IS NOT NULL AND focus_max IS NOT NULL
                AND focus_min >= baseline_min AND focus_max >= baseline_max AND focus_max >= focus_min))
            AND guide_grade IS NOT NULL AND guide_grade IN ('A','B','C')
            AND guide_source IS NOT NULL AND length(btrim(guide_source)) > 0)
    );

UPDATE muscle m
SET baseline_min=v.baseline_min, baseline_max=v.baseline_max, focus_min=v.focus_min, focus_max=v.focus_max,
    guide_grade=v.grade, guide_source='근육별 근성장을 위한 주간 유효 세트 수 · 3장 (2026-11 사용자 제공)'
FROM (VALUES
    ('d3200000-0000-4000-8000-000000000001'::uuid, 4, 8, 8, 12, 'B'),
    ('d3200000-0000-4000-8000-000000000004'::uuid, 2, 4, 4, 6, 'C'),
    ('d3200000-0000-4000-8000-000000000005'::uuid, 8, 12, 12, 18, 'C'),
    ('d3200000-0000-4000-8000-000000000007'::uuid, 6, 10, 10, 14, 'C'),
    ('d3200000-0000-4000-8000-000000000008'::uuid, 6, 10, 10, 14, 'C'),
    ('d3200000-0000-4000-8000-000000000009'::uuid, 4, 8, 8, 12, 'C'),
    ('d3200000-0000-4000-8000-000000000010'::uuid, 4, 6, 6, 10, 'C'),
    ('d3200000-0000-4000-8000-000000000011'::uuid, 4, 6, 6, 10, 'C'),
    ('d3200000-0000-4000-8000-000000000012'::uuid, 6, 10, 10, 14, 'C'),
    ('d3200000-0000-4000-8000-000000000013'::uuid, 8, 12, 12, 18, 'B'),
    ('d3200000-0000-4000-8000-000000000014'::uuid, 6, 10, 10, 16, 'C'),
    ('d3200000-0000-4000-8000-000000000015'::uuid, 2, 4, 4, 6, 'C'),
    ('d3200000-0000-4000-8000-000000000016'::uuid, 2, 4, 4, 8, 'C'),
    ('d3200000-0000-4000-8000-000000000017'::uuid, 2, 4, 4, 8, 'C'),
    ('d3200000-0000-4000-8000-000000000018'::uuid, 2, 4, 4, 6, 'C'),
    ('d3200000-0000-4000-8000-000000000019'::uuid, 4, 6, 6, 10, 'C'),
    ('d3200000-0000-4000-8000-000000000020'::uuid, 8, 12, 12, 18, 'A'),
    ('d3200000-0000-4000-8000-000000000021'::uuid, 6, 8, 8, 12, 'B'),
    ('d3200000-0000-4000-8000-000000000022'::uuid, 4, 8, 8, 12, 'C'),
    ('d3200000-0000-4000-8000-000000000023'::uuid, 6, 10, 10, 14, 'B'),
    ('d3200000-0000-4000-8000-000000000024'::uuid, 6, 10, 10, 14, 'B'),
    ('d3200000-0000-4000-8000-000000000025'::uuid, 6, 10, 10, 14, 'B'),
    ('d3200000-0000-4000-8000-000000000028'::uuid, 10, 12, 12, 20, 'A'),
    ('d3200000-0000-4000-8000-000000000029'::uuid, 8, 12, 12, 16, 'B'),
    ('d3200000-0000-4000-8000-000000000030'::uuid, 8, 12, 12, 18, 'B'),
    ('d3200000-0000-4000-8000-000000000031'::uuid, 4, 8, 8, 12, 'B'),
    ('d3200000-0000-4000-8000-000000000032'::uuid, 4, 6, 6, 10, 'C'),
    ('d3200000-0000-4000-8000-000000000035'::uuid, 6, 10, 10, 14, 'A'),
    ('d3200000-0000-4000-8000-000000000036'::uuid, 4, 6, 6, 10, 'C'),
    ('d3200000-0000-4000-8000-000000000038'::uuid, 6, 10, 10, 16, 'B'),
    ('d3200000-0000-4000-8000-000000000040'::uuid, 2, 4, 4, 8, 'C')
) AS v(id, baseline_min, baseline_max, focus_min, focus_max, grade)
WHERE m.id=v.id;
