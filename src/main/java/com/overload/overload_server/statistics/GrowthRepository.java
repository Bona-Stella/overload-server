package com.overload.overload_server.statistics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.*;
import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import java.util.*;

@Repository
class GrowthRepository {
    private static final String APPROVALS = """
            FROM progress_change_events a
            JOIN routine_weight_placements p ON (p.user_id,p.data_generation,p.routine_id,p.id)
                =(a.user_id,a.data_generation,a.routine_id,a.placement_id)
            """;
    private static final String OWNER = """
            a.user_id=? AND a.data_generation=? AND a.source IN ('ROUTINE_EDITOR','WORKOUT')
            """;
    private static final String PERIOD = """
            AND a.occurred_at<? AND (?::timestamptz IS NULL OR a.occurred_at>=?)
            """;
    private final JdbcTemplate jdbc;

    GrowthRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<GrowthResponse.Exercise> search(UUID owner, long generation, GrowthQuery query, GrowthQuery.Range range) {
        return jdbc.query("""
            WITH filter AS (SELECT normalize_workout_record_name(?) term, ?::text region),
            grouped AS (
              SELECT p.standard_exercise_id,max(a.occurred_at) last_approval_at,
                bool_or(strpos(normalize_workout_record_name(a.exercise_name), b.term)>0) AS matches
            """ + APPROVALS + """
              CROSS JOIN filter b WHERE
            """ + OWNER + PERIOD + """
              GROUP BY p.standard_exercise_id
            )
            SELECT e.id,e.name,coalesce(aliases.names,ARRAY[]::text[]) AS aliases,e.reviewed_region_code,muscles.primary_name,g.last_approval_at
            FROM grouped g JOIN standard_exercise e ON e.id=g.standard_exercise_id CROSS JOIN filter b
            """ + StatisticsRepository.ALIASES + StatisticsRepository.CANDIDATE_MUSCLES + """
            WHERE (b.term='' OR g.matches OR aliases.matches OR strpos(normalize_workout_record_name(e.name), b.term)>0)
              AND (b.region IS NULL OR e.reviewed_region_code=b.region OR (b.region='OTHER' AND e.reviewed_region_code IS NULL))
            ORDER BY g.last_approval_at DESC,e.id LIMIT 51 OFFSET ?
            """, (r,i) -> new GrowthResponse.Exercise(r.getObject(1, UUID.class), r.getString(2),
                StatisticsRepository.aliases(r.getArray(3)), r.getString(4), r.getString(5), r.getTimestamp(6).toInstant()),
                query.search(), query.groupCode(), owner, generation, range.until(), range.since(), range.since(), query.offset());
    }

    boolean hasApproval(UUID owner, long generation, UUID standard) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 " + APPROVALS + " WHERE " + OWNER
                + " AND p.standard_exercise_id=?)", Boolean.class, owner, generation, standard));
    }

    List<GrowthResponse.Point> points(UUID owner, long generation, UUID standard, GrowthQuery.Range range,
                                      GrowthQuery.Position cursor) {
        var args = new ArrayList<>(Arrays.asList(owner, generation, range.until(), range.since(), range.since(), standard));
        if (cursor != null) {
            args.add(Timestamp.from(cursor.at()));
            args.add(cursor.id());
        }
        return jdbc.query("""
            SELECT a.id,a.placement_id,a.routine_name,a.previous_weight,a.next_weight,a.occurred_at,a.recorded_at,a.source,ws.id
            """ + APPROVALS + """
            LEFT JOIN workout_sessions ws ON (ws.user_id,ws.data_generation,ws.id)=(a.user_id,a.data_generation,a.session_id)
                AND ws.deleted_at IS NULL
            WHERE
            """ + OWNER + PERIOD + " AND p.standard_exercise_id=?"
                + (cursor == null ? "" : " AND (a.occurred_at,a.id)<(?,?)")
                + " ORDER BY a.occurred_at DESC,a.id DESC LIMIT 101",
                (r,i) -> new GrowthResponse.Point(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                    decimal(r, 4), decimal(r, 5), r.getTimestamp(6).toInstant(), r.getTimestamp(7).toInstant(),
                    r.getString(8), r.getObject(9, UUID.class)), args.toArray());
    }

    LoadSemantics loadSemantics(UUID standardExerciseId) {
        return jdbc.queryForObject("SELECT load_semantics FROM standard_exercise WHERE id=?",
                (row, index) -> LoadSemantics.valueOf(row.getString(1)), standardExerciseId);
    }

    private static String decimal(ResultSet r, int column) throws SQLException {
        return r.getBigDecimal(column).stripTrailingZeros().toPlainString();
    }
}
