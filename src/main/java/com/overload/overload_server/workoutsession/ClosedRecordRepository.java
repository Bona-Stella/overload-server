package com.overload.overload_server.workoutsession;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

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
    private static final String EXERCISE_MATCH = """
            EXISTS (SELECT 1 FROM session_exercises se
                WHERE %s AND se.kind='WEIGHT' AND se.standard_exercise_id IS NOT NULL AND %s = ?
                  AND EXISTS (SELECT 1 FROM performed_sets ps WHERE %s AND %s))
            OR EXISTS (SELECT 1 FROM session_exercises se %s
                WHERE %s AND se.kind='CARDIO' AND %s = ?
                  AND EXISTS (SELECT 1 FROM cardio_results c WHERE %s AND %s))
            """.formatted(PerformedFacts.EXERCISE_SESSION,
            PerformedFacts.candidateKey("'WEIGHT',se.standard_exercise_id,NULL,NULL,NULL,NULL,NULL"),
            PerformedFacts.WEIGHT_EXERCISE, PerformedFacts.WEIGHT, PerformedFacts.HISTORICAL_CARDIO,
            PerformedFacts.EXERCISE_SESSION,
            PerformedFacts.candidateKey("'CARDIO',se.standard_exercise_id,NULL,NULL," + PerformedFacts.CARDIO_ACTIVITY
                    + ",CASE WHEN se.standard_exercise_id IS NULL THEN " + PerformedFacts.CARDIO_LABEL + " END"
                    + ",CASE WHEN se.standard_exercise_id IS NULL THEN " + PerformedFacts.CARDIO_KIND + " END"),
            PerformedFacts.CARDIO_EXERCISE, PerformedFacts.CARDIO);

    private final JdbcTemplate jdbc;
    @PersistenceContext private EntityManager entityManager;

    ClosedRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    String normalize(String raw) {
        return raw.isEmpty() ? raw : jdbc.queryForObject("SELECT normalize_workout_record_name(?)", String.class, raw);
    }

    List<WorkoutSession> page(UUID owner, long generation, ClosedRecordQuery query, ClosedRecordQuery.Range range,
                              ClosedRecordQuery.Position cursor) {
        var sql = new StringBuilder("SELECT ws.id FROM workout_sessions ws ").append(SCOPE).append(query.sessionScope().predicate());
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
                    boolean deload = query.target().startsWith("deload:");
                    sql.append(deload ? " AND ws.source_routine_id IS NULL AND ws.deload_plan_id = ?"
                            : " AND ws.source_routine_id = ?");
                    args.add(UUID.fromString(deload ? query.target().substring(7) : query.target()));
                } else {
                    sql.append(" AND (").append(EXERCISE_MATCH).append(")");
                    args.add(query.target());
                    args.add(query.target());
                }
            }
            case ALL -> { }
        }
        if (query.sessionScope() == ClosedRecordQuery.SessionScope.DELOAD
                || query.sessionScope() == ClosedRecordQuery.SessionScope.GENERAL && query.view() == ClosedRecordQuery.View.SEARCH) {
            sql.append(" AND EXISTS (SELECT 1 ").append(PERFORMED).append(")");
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

    record RoutineCandidate(WorkoutSessionResponses.RoutineCandidate item, ClosedRecordQuery.Position position) { }

    List<RoutineCandidate> routineCandidates(UUID owner, long generation, ClosedRecordQuery.Routines query,
                                             String term, ClosedRecordQuery.Position cursor) {
        var args = new ArrayList<Object>(List.of(term, term, owner, generation));
        if (cursor != null) {
            args.add(Timestamp.from(cursor.orderAt()));
            args.add(cursor.id());
        }
        args.add(query.limit() + 1);
        String eligible = query.sessionScope() == ClosedRecordQuery.SessionScope.ALL ? "TRUE" : "EXISTS (SELECT 1 " + PERFORMED + ")";
        return jdbc.query("""
                WITH ranked AS (
                    SELECT ws.id, %s AS order_at, ws.initial_plan_snapshot AS plan,
                        coalesce(ws.source_routine_id, ws.deload_plan_id) AS source_id,
                        ws.source_routine_id IS NULL AS deload,
                        row_number() OVER (source ORDER BY %s DESC, ws.id DESC) AS rank,
                        bool_or(? = '' OR strpos(normalize_workout_record_name(ws.initial_plan_snapshot->>'routineName'), ?) > 0)
                            OVER source AS matched,
                        bool_or(%s) OVER source AS performed
                    FROM workout_sessions ws %s
                      AND (ws.source_routine_id IS NOT NULL OR ws.deload_plan_id IS NOT NULL)
                    WINDOW source AS (PARTITION BY ws.source_routine_id, ws.deload_plan_id)
                )
                SELECT id, order_at, plan->>'routineName' AS name, source_id, deload FROM ranked WHERE rank = 1 AND matched AND performed
                """.formatted(ORDER_AT, ORDER_AT, eligible, SCOPE + query.sessionScope().predicate())
                + (cursor == null ? "" : " AND (order_at, id) < (?, ?)")
                + " ORDER BY order_at DESC, id DESC LIMIT ?", (row, index) -> {
            var at = row.getTimestamp("order_at").toInstant();
            var key = (row.getBoolean("deload") ? "deload:" : "") + row.getObject("source_id", UUID.class);
            return new RoutineCandidate(new WorkoutSessionResponses.RoutineCandidate(key, row.getString("name"), at),
                    new ClosedRecordQuery.Position(at, row.getObject("id", UUID.class)));
        }, args.toArray());
    }
}
