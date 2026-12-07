package com.overload.overload_server.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;

import static com.overload.overload_server.catalog.CatalogLoadSource.require;
import static com.overload.overload_server.catalog.ExerciseDbV1.JSON;

final class CatalogLoadStore {
    private static final String EXERCISE_FIELDS = """
            id, name, is_active, exercise_type, record_method, load_semantics, joint_type, ppl_split, front_back_split,
            reviewed_region_code, instructions_ko, equipment_description, cardio_activity_id,
            muscle_targets_reviewed, splits_reviewed
            """;
    private final JdbcTemplate jdbc;

    CatalogLoadStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Target(String url, String database, String identity, String flyway) { }
    record References(Map<String, ObjectNode> muscles, Map<String, ObjectNode> activities) { }
    record State(Map<String, ObjectNode> manufacturers, Map<String, ObjectNode> exercises) {
        boolean empty() { return manufacturers.isEmpty() && exercises.isEmpty(); }
    }
    record Eligibility(Set<String> published, Set<String> selectable) { }

    Target target(String url) {
        var identity = jdbc.queryForMap("""
                SELECT d.datname, (SELECT system_identifier FROM pg_control_system())::text || ':' || d.oid AS identity
                FROM pg_database d WHERE d.datname=current_database()
                """);
        require("overload_catalog_dev".equals(identity.get("datname")), "Connected database is not the dedicated catalog DB");
        var versions = jdbc.queryForList("SELECT version, success FROM public.flyway_schema_history ORDER BY installed_rank");
        require(versions.size() >= 67, "Apply Flyway through V67 before loading the catalog");
        for (int i = 0; i < versions.size(); i++) {
            var row = versions.get(i);
            require(Boolean.TRUE.equals(row.get("success")) && Integer.toString(i + 1).equals(row.get("version")),
                    "Flyway history is not a complete successful sequence");
        }
        return new Target(url, identity.get("datname").toString(), identity.get("identity").toString(),
                versions.getLast().get("version").toString());
    }

    void guardWrites() {
        jdbc.execute("SET LOCAL lock_timeout = '5s'");
        jdbc.execute("SET LOCAL statement_timeout = '30s'");
        jdbc.execute("""
                LOCK TABLE public.manufacturer, public.standard_exercise, public.exercise_alias, public.exercise_muscle
                IN SHARE ROW EXCLUSIVE MODE
                """);
        jdbc.execute("""
                LOCK TABLE public.flyway_schema_history, public.muscle, public.cardio_activity_catalog IN SHARE MODE
                """);
    }

    References references() {
        var muscles = rows("""
                SELECT to_jsonb(r)::text FROM (SELECT id, is_active, group_code FROM public.muscle) r
                """);
        var activities = rows("""
                SELECT to_jsonb(r)::text FROM (SELECT id, category, kind, active FROM public.cardio_activity_catalog) r
                """);
        return new References(muscles, activities);
    }

    State state() {
        var makers = rows("""
                SELECT to_jsonb(r)::text FROM (SELECT id,name,is_active,origin_region,english_name FROM public.manufacturer) r
                """);
        var exercises = rows("""
                SELECT (to_jsonb(s) || jsonb_build_object(
                    'aliases', coalesce((SELECT jsonb_agg(to_jsonb(a)) FROM (
                        SELECT alias, normalized_alias FROM public.exercise_alias WHERE standard_exercise_id=s.id) a), '[]'::jsonb),
                    'muscles', coalesce((SELECT jsonb_agg(to_jsonb(m) ORDER BY m.primary_order NULLS LAST, m.muscle_id) FROM (
                        SELECT muscle_id,role,primary_order FROM public.exercise_muscle WHERE standard_exercise_id=s.id) m), '[]'::jsonb)
                ))::text FROM
                """ + "(SELECT " + EXERCISE_FIELDS + "FROM public.standard_exercise) s");
        for (var row : exercises.values()) {
            var ordered = new TreeMap<String, JsonNode>();
            row.get("aliases").forEach(alias -> ordered.put(alias.get("normalized_alias").asString(), alias));
            var aliases = row.putArray("aliases");
            ordered.values().forEach(aliases::add);
        }
        return new State(makers, exercises);
    }

    private Map<String, ObjectNode> rows(String sql) {
        var result = new TreeMap<String, ObjectNode>();
        jdbc.query(sql, rs -> {
            var row = (ObjectNode) JSON.readTree(rs.getString(1));
            result.put(row.get("id").asString(), row);
        });
        return result;
    }

    static Eligibility eligibility(CatalogLoadSource source, References refs) {
        var published = new TreeSet<String>();
        var selectable = new TreeSet<String>();
        for (var entry : source.exercises().entrySet()) {
            var id = entry.getKey();
            var row = entry.getValue();
            for (var link : row.get("muscles")) {
                var muscleId = link.get("muscle_id").asString();
                require(refs.muscles().containsKey(muscleId), "Unknown muscle " + muscleId + " on " + id);
            }
            var activityId = row.get("cardio_activity_id");
            var activity = activityId.isNull() ? null : refs.activities().get(activityId.asString());
            require(activityId.isNull() || activity != null, "Unknown cardio activity on " + id);
            var method = row.get("record_method").asString();
            boolean weight = "SETS_REPS".equals(method);
            boolean targetsReviewed = row.get("muscle_targets_reviewed").asBoolean();
            if (weight && targetsReviewed) {
                var first = row.get("muscles").get(0);
                require(refs.muscles().get(first.get("muscle_id").asString()).get("is_active").asBoolean(),
                        "First PRIMARY is inactive on " + id);
            }
            if (!row.get("is_active").asBoolean() || !targetsReviewed || !row.get("splits_reviewed").asBoolean()) continue;
            if (weight && !CatalogLoadSource.completeClassification(row)) continue;
            published.add(id);
            if (weight || ("CARDIO".equals(method) && activity != null && activity.get("active").asBoolean()
                    && row.get("name").asString().length() <= 100)) selectable.add(id);
        }
        return new Eligibility(published, selectable);
    }

    Eligibility storedEligibility(Set<String> managed) {
        var published = new TreeSet<>(jdbc.queryForList("""
                SELECT id::text FROM public.standard_exercise
                WHERE is_active AND muscle_targets_reviewed AND splits_reviewed
                AND (record_method <> 'SETS_REPS' OR (ppl_split IS NOT NULL AND front_back_split IS NOT NULL
                    AND reviewed_region_code IS NOT NULL AND public.catalog_has_first_primary(id)))
                """, String.class));
        published.retainAll(managed);
        var weights = jdbc.queryForList("SELECT id::text FROM public.standard_exercise WHERE record_method='SETS_REPS'", String.class);
        var selectable = new TreeSet<>(weights);
        selectable.retainAll(published);
        // Use the same cardio query as the authenticated API.
        new StandardCardioCatalog(jdbc).choices().forEach(choice -> {
            if (choice.name().length() <= 100 && managed.contains(choice.id().toString())) {
                selectable.add(choice.id().toString());
            }
        });
        return new Eligibility(published, selectable);
    }

    void write(List<ObjectNode> manufacturers, List<ObjectNode> exercises) {
        if (!manufacturers.isEmpty()) {
            jdbc.update("""
                    INSERT INTO public.manufacturer (id,name,is_active,origin_region,english_name)
                    SELECT id,name,is_active,origin_region,english_name FROM jsonb_to_recordset(?::jsonb)
                        AS r(id uuid,name text,is_active boolean,origin_region text,english_name text)
                    ON CONFLICT (id) DO UPDATE SET name=excluded.name,is_active=excluded.is_active,
                        origin_region=excluded.origin_region, english_name=excluded.english_name, updated_at=clock_timestamp()
                    """, JSON.writeValueAsString(manufacturers));
        }
        if (exercises.isEmpty()) return;
        var payload = JSON.writeValueAsString(exercises);
        jdbc.update("INSERT INTO public.standard_exercise (" + EXERCISE_FIELDS + ") SELECT " + EXERCISE_FIELDS + """
                 FROM jsonb_to_recordset(?::jsonb) AS r(id uuid, name text, is_active boolean, exercise_type text,
                    record_method text, load_semantics text, joint_type text, ppl_split text, front_back_split text,
                    reviewed_region_code text, instructions_ko text, equipment_description text, cardio_activity_id uuid,
                    muscle_targets_reviewed boolean, splits_reviewed boolean)
                ON CONFLICT (id) DO UPDATE SET name=excluded.name,is_active=excluded.is_active,
                    exercise_type=excluded.exercise_type,record_method=excluded.record_method,joint_type=excluded.joint_type,
                    ppl_split=excluded.ppl_split,front_back_split=excluded.front_back_split,
                    reviewed_region_code=excluded.reviewed_region_code,instructions_ko=excluded.instructions_ko,
                    equipment_description=excluded.equipment_description,cardio_activity_id=excluded.cardio_activity_id,
                    muscle_targets_reviewed=excluded.muscle_targets_reviewed,splits_reviewed=excluded.splits_reviewed,
                    updated_at=clock_timestamp()
                """, payload);
        // Only managed links of reviewed, changed exercises are reconciled. Exercise IDs and unrelated links are preserved.
        jdbc.update("""
                DELETE FROM public.exercise_alias a USING jsonb_to_recordset(?::jsonb) AS r(id uuid)
                WHERE a.standard_exercise_id=r.id
                """, payload);
        jdbc.update("""
                INSERT INTO public.exercise_alias (standard_exercise_id,alias,normalized_alias)
                SELECT r.id,a.alias,a.normalized_alias FROM jsonb_to_recordset(?::jsonb) AS r(id uuid,aliases jsonb)
                CROSS JOIN LATERAL jsonb_to_recordset(r.aliases) AS a(alias text,normalized_alias text)
                """, payload);
        jdbc.update("""
                DELETE FROM public.exercise_muscle m USING jsonb_to_recordset(?::jsonb) AS r(id uuid)
                WHERE m.standard_exercise_id=r.id
                """, payload);
        jdbc.update("""
                INSERT INTO public.exercise_muscle (standard_exercise_id,muscle_id,role,primary_order)
                SELECT r.id,m.muscle_id,m.role,m.primary_order FROM jsonb_to_recordset(?::jsonb) AS r(id uuid,muscles jsonb)
                CROSS JOIN LATERAL jsonb_to_recordset(r.muscles) AS m(muscle_id uuid,role text,primary_order integer)
                """, payload);
    }
}
