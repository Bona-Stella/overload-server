package com.overload.overload_server.statistics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.*;
import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import com.overload.overload_server.workoutsession.PerformedFacts;
import java.util.*;

@Repository
class GrowthRepository {
    /**
     * Every point of one owner and generation: official approvals plus, for each placement, the first closed general
     * workout that performed it. That start keeps the weight actually lifted, which approvals never contain.
     */
    private static final String POINTS = """
            points AS (
              SELECT a.id,p.standard_exercise_id,a.placement_id,a.routine_name,a.exercise_name,a.previous_weight,
                a.next_weight AS approved_weight,NULL::numeric AS performed_weight,a.occurred_at,a.recorded_at,a.source,a.session_id
              FROM owner o JOIN progress_change_events a ON (a.user_id,a.data_generation)=(o.id,o.generation)
              JOIN routine_weight_placements p ON (p.user_id,p.data_generation,p.routine_id,p.id)
                =(a.user_id,a.data_generation,a.routine_id,a.placement_id)
              WHERE a.source IN ('ROUTINE_EDITOR','WORKOUT')
              UNION ALL
              (SELECT DISTINCT ON (p.id) se.id,p.standard_exercise_id,p.id,ws.initial_plan_snapshot->>'routineName',
                item."exerciseName",NULL::numeric,NULL::numeric,sets.weight,sets.started_at,ws.closed_at,'FIRST_WORKOUT',ws.id
              FROM owner o JOIN workout_sessions ws ON (ws.user_id,ws.data_generation)=(o.id,o.generation)
              CROSS JOIN LATERAL jsonb_to_recordset(ws.initial_plan_snapshot->'weightExercises') AS item(
                "sessionExerciseId" uuid,"sourcePlacementId" uuid,"exerciseName" text)
              JOIN session_exercises se ON se.id=item."sessionExerciseId" AND
            """ + PerformedFacts.EXERCISE_SESSION + """
              JOIN routine_weight_placements p ON (p.user_id,p.data_generation,p.id,p.standard_exercise_id)
                =(ws.user_id,ws.data_generation,item."sourcePlacementId",se.standard_exercise_id)
              JOIN standard_exercise e ON e.id=p.standard_exercise_id
              CROSS JOIN LATERAL (
                SELECT min(ps.completed_at) AS started_at,
                  CASE WHEN e.load_semantics='ASSISTANCE' THEN min(load.kg) ELSE max(load.kg) END AS weight
                FROM performed_sets ps CROSS JOIN LATERAL (SELECT CASE WHEN ps.load_type='BODYWEIGHT'
                  THEN (ps.bodyweight_load->>'additionalWeightKg')::numeric ELSE ps.weight END AS kg) load
                WHERE load.kg IS NOT NULL AND (p.load_type IS NULL OR ps.load_type=p.load_type)
                  AND (p.manufacturer_id IS NULL OR ps.manufacturer_id=p.manufacturer_id)
                  AND
            """ + PerformedFacts.WEIGHT_EXERCISE + " AND " + PerformedFacts.WEIGHT + """
              ) sets
              WHERE sets.started_at IS NOT NULL AND ws.deload_period_id IS NULL AND
            """ + PerformedFacts.CLOSED + """
              ORDER BY p.id,sets.started_at,se.id)
            )
            """;
    private static final String PERIOD = """
            a.occurred_at<? AND (?::timestamptz IS NULL OR a.occurred_at>=?)
            """;
    private final JdbcTemplate jdbc;

    GrowthRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<GrowthResponse.Exercise> search(UUID owner, long generation, GrowthQuery query, GrowthQuery.Range range) {
        return jdbc.query("""
            WITH filter AS (SELECT normalize_workout_record_name(?) term, ?::text region),
            owner AS (SELECT ?::uuid AS id, ?::bigint AS generation),
            """ + POINTS + """
            , grouped AS (
              SELECT a.standard_exercise_id,max(a.occurred_at) last_point_at,
                max(a.occurred_at) FILTER (WHERE a.source<>'FIRST_WORKOUT') last_approval_at,
                bool_or(strpos(normalize_workout_record_name(a.exercise_name), b.term)>0) AS matches
              FROM points a CROSS JOIN filter b WHERE
            """ + PERIOD + """
              GROUP BY a.standard_exercise_id
            )
            SELECT e.id,e.name,coalesce(aliases.names,ARRAY[]::text[]) AS aliases,e.reviewed_region_code,muscles.primary_name,g.last_approval_at
            FROM grouped g JOIN standard_exercise e ON e.id=g.standard_exercise_id CROSS JOIN filter b
            """ + StatisticsRepository.ALIASES + StatisticsRepository.CANDIDATE_MUSCLES + """
            WHERE (b.term='' OR g.matches OR aliases.matches OR strpos(normalize_workout_record_name(e.name), b.term)>0)
              AND (b.region IS NULL OR e.reviewed_region_code=b.region OR (b.region='OTHER' AND e.reviewed_region_code IS NULL))
            ORDER BY g.last_point_at DESC,e.id LIMIT 51 OFFSET ?
            """, (r,i) -> new GrowthResponse.Exercise(r.getObject(1, UUID.class), r.getString(2),
                StatisticsRepository.aliases(r.getArray(3)), r.getString(4), r.getString(5),
                r.getTimestamp(6) == null ? null : r.getTimestamp(6).toInstant()),
                query.search(), query.groupCode(), owner, generation, range.until(), range.since(), range.since(), query.offset());
    }

    boolean hasPoint(UUID owner, long generation, UUID standard) {
        return Boolean.TRUE.equals(jdbc.queryForObject("WITH owner AS (SELECT ?::uuid AS id, ?::bigint AS generation)," + POINTS
                + "SELECT EXISTS(SELECT 1 FROM points a WHERE a.standard_exercise_id=?)", Boolean.class, owner, generation, standard));
    }

    List<GrowthResponse.Point> points(UUID owner, long generation, UUID standard, GrowthQuery.Range range,
                                      GrowthQuery.Position cursor) {
        var args = new ArrayList<>(Arrays.asList(owner, generation, range.until(), range.since(), range.since(), standard));
        if (cursor != null) {
            args.add(Timestamp.from(cursor.at()));
            args.add(cursor.id());
        }
        return jdbc.query("""
            WITH owner AS (SELECT ?::uuid AS id, ?::bigint AS generation),
            """ + POINTS + """
            SELECT a.id,a.placement_id,a.routine_name,a.previous_weight,a.approved_weight,a.occurred_at,a.recorded_at,a.source,
                ws.id,a.performed_weight
            FROM owner o CROSS JOIN points a
            LEFT JOIN workout_sessions ws ON (ws.user_id,ws.data_generation,ws.id)=(o.id,o.generation,a.session_id)
                AND ws.deleted_at IS NULL
            WHERE
            """ + PERIOD + " AND a.standard_exercise_id=?"
                + (cursor == null ? "" : " AND (a.occurred_at,a.id)<(?,?)")
                + " ORDER BY a.occurred_at DESC,a.id DESC LIMIT 101",
                (r,i) -> new GrowthResponse.Point(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                    decimal(r, 4), decimal(r, 5), decimal(r, 10), r.getTimestamp(6).toInstant(), r.getTimestamp(7).toInstant(),
                    r.getString(8), r.getObject(9, UUID.class)), args.toArray());
    }

    LoadSemantics loadSemantics(UUID standardExerciseId) {
        return jdbc.queryForObject("SELECT load_semantics FROM standard_exercise WHERE id=?",
                (row, index) -> LoadSemantics.valueOf(row.getString(1)), standardExerciseId);
    }

    private static String decimal(ResultSet r, int column) throws SQLException {
        var value = r.getBigDecimal(column);
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }
}
