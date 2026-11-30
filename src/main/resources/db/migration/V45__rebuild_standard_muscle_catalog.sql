SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE muscle DROP CONSTRAINT muscle_guide_check,
    ADD COLUMN display_order smallint UNIQUE CHECK (display_order > 0),
    ADD COLUMN recommendation_basis text NOT NULL DEFAULT 'MISSING';

UPDATE muscle m
SET name=v.name, group_code=v.group_code, display_order=v.display_order, is_active=true,
    baseline_min=v.baseline_min, baseline_max=v.baseline_max, focus_min=v.focus_min, focus_max=v.focus_max,
    guide_grade=v.grade,
    recommendation_basis=CASE WHEN v.baseline_min IS NULL THEN 'EXCLUDED' WHEN v.grade IS NULL THEN 'PRODUCT' ELSE 'SOURCE' END,
    guide_source=CASE WHEN v.grade IS NOT NULL THEN '근육별 근성장을 위한 주간 유효 세트 수 · 3장 (2026-11 사용자 제공)'
                      ELSE 'OVERLOAD CD-04A-F07 사용자 확정 기준' END
FROM (VALUES
    ('d3200000-0000-4000-8000-000000000001'::uuid,'CHEST','대흉근 상부',1,4,8,8,12,'B'),
    ('d3200000-0000-4000-8000-000000000002'::uuid,'CHEST','대흉근 중부',2,6,10,10,14,NULL),
    ('d3200000-0000-4000-8000-000000000003'::uuid,'CHEST','대흉근 하부',3,4,6,6,10,NULL),
    ('d3200000-0000-4000-8000-000000000005'::uuid,'BACK','광배근',4,8,12,12,18,NULL),
    ('d3200000-0000-4000-8000-000000000006'::uuid,'BACK','능형근',5,6,10,10,14,NULL),
    ('d3200000-0000-4000-8000-000000000007'::uuid,'BACK','상부승모근',6,6,10,10,14,'C'),
    ('d3200000-0000-4000-8000-000000000008'::uuid,'BACK','중부승모근',7,6,10,10,14,'C'),
    ('d3200000-0000-4000-8000-000000000009'::uuid,'BACK','하부승모근',8,4,8,8,12,'C'),
    ('d3200000-0000-4000-8000-000000000010'::uuid,'BACK','척추기립근',9,4,6,6,10,'C'),
    ('d3200000-0000-4000-8000-000000000012'::uuid,'SHOULDERS','전면삼각근',10,6,10,10,14,'C'),
    ('d3200000-0000-4000-8000-000000000013'::uuid,'SHOULDERS','측면삼각근',11,8,12,12,18,'B'),
    ('d3200000-0000-4000-8000-000000000014'::uuid,'SHOULDERS','후면삼각근',12,6,10,10,16,'C'),
    ('d3200000-0000-4000-8000-000000000015'::uuid,'SHOULDERS','회전근개',13,NULL,NULL,NULL,NULL,NULL),
    ('d3200000-0000-4000-8000-000000000019'::uuid,'SHOULDERS','전거근',14,4,6,6,10,'C'),
    ('d3200000-0000-4000-8000-000000000020'::uuid,'ARMS','이두근',15,8,12,12,18,'A'),
    ('d3200000-0000-4000-8000-000000000023'::uuid,'ARMS','삼두근',16,8,12,12,18,'A'),
    ('d3200000-0000-4000-8000-000000000021'::uuid,'ARMS','상완근',17,6,8,8,12,'B'),
    ('d3200000-0000-4000-8000-000000000022'::uuid,'ARMS','상완요골근',18,4,8,8,12,'C'),
    ('d3200000-0000-4000-8000-000000000026'::uuid,'ARMS','전완 굴근군',19,4,6,6,10,NULL),
    ('d3200000-0000-4000-8000-000000000027'::uuid,'ARMS','전완 신근군',20,4,6,6,10,NULL),
    ('d3200000-0000-4000-8000-000000000028'::uuid,'LEGS','대퇴사두근',21,10,12,12,20,'A'),
    ('d3200000-0000-4000-8000-000000000029'::uuid,'LEGS','햄스트링',22,8,12,12,16,'B'),
    ('d3200000-0000-4000-8000-000000000030'::uuid,'LEGS','대둔근',23,8,12,12,18,'B'),
    ('d3200000-0000-4000-8000-000000000031'::uuid,'LEGS','외전근군',24,4,8,8,12,NULL),
    ('d3200000-0000-4000-8000-000000000033'::uuid,'LEGS','내전근군',25,4,8,8,12,NULL),
    ('d3200000-0000-4000-8000-000000000037'::uuid,'LEGS','굴곡근군',26,4,6,6,10,NULL),
    ('d3200000-0000-4000-8000-000000000034'::uuid,'LEGS','비복근',27,6,10,10,14,NULL),
    ('d3200000-0000-4000-8000-000000000035'::uuid,'LEGS','가자미근',28,6,10,10,14,'A'),
    ('d3200000-0000-4000-8000-000000000036'::uuid,'LEGS','전경골근',29,4,6,6,10,'C'),
    ('d3200000-0000-4000-8000-000000000038'::uuid,'CORE','복직근',30,6,10,10,16,'B'),
    ('d3200000-0000-4000-8000-000000000039'::uuid,'CORE','복사근군',31,4,8,8,12,NULL),
    ('d3200000-0000-4000-8000-000000000040'::uuid,'CORE','복횡근',32,NULL,NULL,NULL,NULL,NULL)
) AS v(id,group_code,name,display_order,baseline_min,baseline_max,focus_min,focus_max,grade)
WHERE m.id=v.id;

-- Rebuild affected links. An exercise that loses its only PRIMARY requires review.
CREATE TEMP TABLE retired_muscles(old_id uuid PRIMARY KEY, new_id uuid) ON COMMIT DROP;
INSERT INTO retired_muscles VALUES
    ('d3200000-0000-4000-8000-000000000004'::uuid, NULL),
    ('d3200000-0000-4000-8000-000000000011'::uuid, 'd3200000-0000-4000-8000-000000000005'::uuid),
    ('d3200000-0000-4000-8000-000000000016'::uuid, 'd3200000-0000-4000-8000-000000000015'::uuid),
    ('d3200000-0000-4000-8000-000000000017'::uuid, 'd3200000-0000-4000-8000-000000000015'::uuid),
    ('d3200000-0000-4000-8000-000000000018'::uuid, 'd3200000-0000-4000-8000-000000000015'::uuid),
    ('d3200000-0000-4000-8000-000000000024'::uuid, 'd3200000-0000-4000-8000-000000000023'::uuid),
    ('d3200000-0000-4000-8000-000000000025'::uuid, 'd3200000-0000-4000-8000-000000000023'::uuid),
    ('d3200000-0000-4000-8000-000000000032'::uuid, 'd3200000-0000-4000-8000-000000000031'::uuid);

CREATE TEMP TABLE revised_muscle_links ON COMMIT DROP AS
WITH affected AS (
    SELECT DISTINCT em.standard_exercise_id FROM exercise_muscle em JOIN retired_muscles r ON r.old_id=em.muscle_id
), mapped AS (
    SELECT em.standard_exercise_id,
           CASE WHEN r.old_id IS NULL THEN em.muscle_id ELSE r.new_id END AS muscle_id,
           min(em.primary_order) AS first_order
    FROM exercise_muscle em JOIN affected a USING (standard_exercise_id)
    LEFT JOIN retired_muscles r ON r.old_id=em.muscle_id
    GROUP BY 1,2
)
SELECT standard_exercise_id, muscle_id,
       CASE WHEN first_order IS NOT NULL THEN 'PRIMARY' ELSE 'SECONDARY' END AS role,
       CASE WHEN first_order IS NOT NULL THEN
           row_number() OVER (PARTITION BY standard_exercise_id ORDER BY first_order NULLS LAST, muscle_id)::int
       END AS primary_order
FROM mapped WHERE muscle_id IS NOT NULL;

DELETE FROM exercise_muscle em
WHERE EXISTS (SELECT 1 FROM exercise_muscle old JOIN retired_muscles r ON r.old_id=old.muscle_id
              WHERE old.standard_exercise_id=em.standard_exercise_id);
INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order)
SELECT standard_exercise_id,muscle_id,role,primary_order FROM revised_muscle_links;

DELETE FROM muscle m USING retired_muscles r WHERE m.id=r.old_id;

ALTER TABLE muscle ADD CONSTRAINT muscle_recommendation_check CHECK (
    CASE recommendation_basis
        WHEN 'SOURCE' THEN coalesce(guide_grade IN ('A','B','C'), false)
        WHEN 'PRODUCT' THEN guide_grade IS NULL
        WHEN 'EXCLUDED' THEN guide_grade IS NULL
        WHEN 'MISSING' THEN guide_grade IS NULL
        ELSE false
    END
    AND (recommendation_basis <> 'MISSING' AND guide_source IS NOT NULL AND length(btrim(guide_source)) > 0
         OR recommendation_basis = 'MISSING' AND guide_source IS NULL)
    AND (recommendation_basis IN ('SOURCE','PRODUCT')
        AND baseline_min IS NOT NULL AND baseline_max IS NOT NULL AND focus_min IS NOT NULL AND focus_max IS NOT NULL
        AND baseline_min > 0 AND baseline_max >= baseline_min AND focus_min >= baseline_min
        AND focus_max >= baseline_max AND focus_max >= focus_min
        OR recommendation_basis IN ('EXCLUDED','MISSING')
        AND baseline_min IS NULL AND baseline_max IS NULL AND focus_min IS NULL AND focus_max IS NULL)
);
