package com.overload.overload_server.workoutsession;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

import static com.overload.overload_server.workoutsession.WorkoutSessionRequests.invalid;

@Repository
class ClosedRecordRepository {
    private static final String ORDER_AT = "coalesce(s.ended_at, s.closed_at)";
    private static final String SCOPE = """
            WHERE s.user_id = ? AND s.data_generation = ?
                AND s.deleted_at IS NULL AND s.status IN ('FINISHED', 'AUTO_CLOSED')
            """;
    private static final String PERFORMED = """
            FROM session_exercises e
            WHERE e.session_id = s.id AND e.user_id = s.user_id AND e.data_generation = s.data_generation
                AND ((e.kind = 'WEIGHT' AND EXISTS (
                    SELECT 1 FROM performed_sets p WHERE p.session_id = s.id AND p.session_exercise_id = e.id
                        AND p.kind = 'WEIGHT' AND p.deleted_at IS NULL
                )) OR (e.kind = 'CARDIO' AND EXISTS (
                    SELECT 1 FROM cardio_results c WHERE c.session_id = s.id AND c.session_activity_id = e.id
                        AND c.status = 'COMPLETED' AND c.deleted_at IS NULL
                )))
            """;
    private static final String EXERCISE_NAMES = """
            SELECT coalesce(e.name_at_addition,
                CASE WHEN e.kind = 'WEIGHT' THEN (
                    SELECT plan->>'exerciseName'
                    FROM jsonb_array_elements(s.initial_plan_snapshot->'weightExercises') AS plan
                    WHERE plan->>'sessionExerciseId' = e.id::text
                ) ELSE coalesce(
                    (SELECT plan->'plan'->>'name'
                     FROM jsonb_array_elements(s.initial_plan_snapshot->'cardioActivities') AS plan
                     WHERE plan->>'sessionActivityId' = e.id::text),
                    (SELECT plan->'plan'->>'name'
                     FROM jsonb_array_elements(s.applied_plan_snapshot->'cardioActivities') AS plan
                     WHERE plan->>'sessionActivityId' = e.id::text)
                ) END) AS name, e.id
            """ + PERFORMED;
    private static final String ROUTINE_NAME = "s.initial_plan_snapshot->>'routineName'";

    private final JdbcTemplate jdbc;
    @PersistenceContext private EntityManager entityManager;

    ClosedRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    String normalize(String raw) {
        if (raw == null) return "";
        String normalized = jdbc.queryForObject("SELECT normalize_workout_record_name(?)", String.class, raw);
        int length = normalized.codePointCount(0, normalized.length());
        if (length < 1 || length > 100) throw invalid();
        return normalized;
    }

    List<WorkoutSession> page(UUID owner, long generation, ClosedRecordQuery query, ClosedRecordQuery.Range range,
                              String term, ClosedRecordQuery.Position cursor) {
        var sql = new StringBuilder("SELECT s.id FROM workout_sessions s ").append(SCOPE);
        var args = new ArrayList<Object>(List.of(owner, generation));
        switch (query.view()) {
            case MONTH -> {
                sql.append(" AND s.workout_date >= ? AND s.workout_date < ?");
                args.add(range.fromDate());
                args.add(range.toDateExclusive());
            }
            case RECENT_7_DAYS -> {
                sql.append(" AND ").append(ORDER_AT).append(" >= ? AND ").append(ORDER_AT).append(" < ?");
                args.add(Timestamp.from(range.fromDate().atStartOfDay(range.timeZone()).toInstant()));
                args.add(Timestamp.from(range.toDateExclusive().atStartOfDay(range.timeZone()).toInstant()));
            }
            case RECENT_PERFORMED -> sql.append(" AND EXISTS (SELECT 1 ").append(PERFORMED).append(")");
            case SEARCH -> {
                if (query.searchBy() == ClosedRecordQuery.SearchBy.ROUTINE) {
                    sql.append(" AND ").append(matches(ROUTINE_NAME, query.match()));
                } else {
                    sql.append(" AND EXISTS (SELECT 1 FROM (").append(EXERCISE_NAMES)
                            .append(") names WHERE ").append(matches("names.name", query.match())).append(")");
                }
                args.add(term);
            }
            case ALL -> { }
        }
        if (cursor != null) {
            sql.append(" AND (").append(ORDER_AT).append(", s.id) < (?, ?)");
            args.add(Timestamp.from(cursor.orderAt()));
            args.add(cursor.id());
        }
        sql.append(" ORDER BY ").append(ORDER_AT).append(" DESC, s.id DESC LIMIT ?");
        args.add(query.limit() + 1);
        var ids = jdbc.query(sql.toString(), (row, index) -> row.getObject(1, UUID.class), args.toArray());
        if (ids.isEmpty()) return List.of();
        var rows = entityManager.createQuery("select s from WorkoutSession s where s.userId = :owner "
                + "and s.dataGeneration = :generation and s.id in :ids", WorkoutSession.class)
                .setParameter("owner", owner).setParameter("generation", generation).setParameter("ids", ids)
                .getResultList();
        var byId = new HashMap<UUID, WorkoutSession>();
        rows.forEach(row -> byId.put(row.id, row));
        return ids.stream().map(byId::get).toList();
    }

    List<WorkoutSessionResponses.SearchSuggestion> suggestions(UUID owner, long generation, ClosedRecordQuery query, String term) {
        String names = query.searchBy() == ClosedRecordQuery.SearchBy.ROUTINE
                ? "SELECT " + ROUTINE_NAME + " AS name, s.id FROM workout_sessions s " + SCOPE
                : "SELECT exercise.name, exercise.id FROM workout_sessions s CROSS JOIN LATERAL ("
                        + EXERCISE_NAMES + ") exercise " + SCOPE;
        // Deduplicate by normalized name and use a deterministic representative for its display spelling.
        return jdbc.query("""
                SELECT name FROM (
                    SELECT DISTINCT ON (normalized) name, normalized, id FROM (
                        SELECT name, normalize_workout_record_name(name) COLLATE "C" AS normalized, id FROM (
                """ + names + """
                        ) source
                    ) labels WHERE
                """ + matchesNormalized("normalized", query.match()) + """
                    ORDER BY normalized, name COLLATE "C", id
                ) unique_names ORDER BY normalized, id LIMIT 20
                """, (row, index) -> new WorkoutSessionResponses.SearchSuggestion(row.getString(1)), owner, generation, term);
    }

    private static String matches(String name, ClosedRecordQuery.Match match) {
        return matchesNormalized("normalize_workout_record_name(" + name + ") COLLATE \"C\"", match);
    }

    private static String matchesNormalized(String normalized, ClosedRecordQuery.Match match) {
        return match == ClosedRecordQuery.Match.EXACT ? normalized + " = ?" : "strpos(" + normalized + ", ?) > 0";
    }
}
