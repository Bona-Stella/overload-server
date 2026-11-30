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
    private static final String ORDER_AT = "coalesce(ws.ended_at, ws.closed_at)";
    private static final String SCOPE = " WHERE ws.user_id = ? AND ws.data_generation = ? AND " + PerformedFacts.CLOSED;
    private static final String PERFORMED = """
            FROM session_exercises se WHERE %s
                AND ((se.kind='WEIGHT' AND EXISTS (SELECT 1 FROM performed_sets ps WHERE %s AND %s))
                  OR (se.kind='CARDIO' AND EXISTS (SELECT 1 FROM cardio_results c WHERE %s AND %s)))
            """.formatted(PerformedFacts.EXERCISE_SESSION, PerformedFacts.WEIGHT_EXERCISE, PerformedFacts.WEIGHT,
                PerformedFacts.CARDIO_EXERCISE, PerformedFacts.CARDIO);
    private static final String EXERCISE_NAMES = "SELECT CASE WHEN se.kind='WEIGHT' THEN "
            + PerformedFacts.WEIGHT_LABEL + " ELSE coalesce(se.name_at_addition, (" + PerformedFacts.CARDIO_PLAN
            + ")->>'name') END AS name, se.id " + PERFORMED;
    private static final String ROUTINE_NAME = "ws.initial_plan_snapshot->>'routineName'";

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
        var sql = new StringBuilder("SELECT ws.id FROM workout_sessions ws ").append(SCOPE);
        var args = new ArrayList<Object>(List.of(owner, generation));
        switch (query.view()) {
            case MONTH -> {
                sql.append(" AND ws.workout_date >= ? AND ws.workout_date < ?");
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
            sql.append(" AND (").append(ORDER_AT).append(", ws.id) < (?, ?)");
            args.add(Timestamp.from(cursor.orderAt()));
            args.add(cursor.id());
        }
        sql.append(" ORDER BY ").append(ORDER_AT).append(" DESC, ws.id DESC LIMIT ?");
        args.add(query.limit() + 1);
        var ids = jdbc.query(sql.toString(), (row, index) -> row.getObject(1, UUID.class), args.toArray());
        if (ids.isEmpty()) return List.of();
        var rows = entityManager.createQuery("select ws from WorkoutSession ws where ws.userId = :owner "
                + "and ws.dataGeneration = :generation and ws.id in :ids", WorkoutSession.class)
                .setParameter("owner", owner).setParameter("generation", generation).setParameter("ids", ids)
                .getResultList();
        var byId = new HashMap<UUID, WorkoutSession>();
        rows.forEach(row -> byId.put(row.id, row));
        return ids.stream().map(byId::get).toList();
    }

    List<WorkoutSessionResponses.SearchSuggestion> suggestions(UUID owner, long generation, ClosedRecordQuery query, String term) {
        String names = query.searchBy() == ClosedRecordQuery.SearchBy.ROUTINE
                ? "SELECT " + ROUTINE_NAME + " AS name, ws.id FROM workout_sessions ws " + SCOPE
                : "SELECT exercise.name, exercise.id FROM workout_sessions ws CROSS JOIN LATERAL ("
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
