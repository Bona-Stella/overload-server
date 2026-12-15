package com.overload.overload_server.workoutsession;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.JSON;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.decimal;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.json;

@Service
public class RecentWorkoutPerformance {
    public record Lookup(String key, UUID standardExerciseId, UUID manufacturerId, String loadType, UUID sourcePlacementId) { }
    public record LatestWeight(UUID sessionId, Instant endedAt, UUID performedSetId, String weightKg) { }
    public record Repetition(int ordinal, int reps) { }
    public record PreviousRepetitions(UUID sessionId, Instant endedAt, UUID sessionExerciseId, UUID sourcePlacementId,
                                      List<Repetition> sets) { }
    public record Item(String key, LatestWeight latestWeight, PreviousRepetitions previousRepetitions) { }
    public record View<T>(UUID userId, String dataGeneration, List<T> items) { }
    public record CardioLookup(String key, UUID standardExerciseId, UUID activityId, String kind) { }
    public record CardioSuggestion(String distanceKm, Integer averageBpm, String actualSpeedKmh) { }
    public record CardioItem(String key, CardioSuggestion previous) { }

    private static final String WEIGHT_FACTS = """
            FROM performed_sets p
            JOIN session_exercises e ON e.session_id = p.session_id AND e.id = p.session_exercise_id
                AND e.kind = p.kind AND e.user_id = s.user_id AND e.data_generation = s.data_generation
            WHERE p.session_id = s.id AND p.kind = 'WEIGHT' AND p.deleted_at IS NULL
                AND e.standard_exercise_id = k."standardExerciseId"
                AND p.manufacturer_id IS NOT DISTINCT FROM k."manufacturerId"
                AND p.load_type IS NOT DISTINCT FROM k."loadType"
            """;
    private static final String WEIGHT_LOOKUP = """
            SELECT k.key, s.id AS session_id, s.ended_at, fact.performed_set_id, fact.weight,
                fact.session_exercise_id, fact.source_placement_id, fact.repetitions
            FROM ROWS FROM (jsonb_to_recordset(?::jsonb) AS (
                key text, "standardExerciseId" uuid, "manufacturerId" uuid, "loadType" text, "sourcePlacementId" uuid
            )) WITH ORDINALITY AS k
            LEFT JOIN LATERAL (
                SELECT s.id, s.user_id, s.data_generation, s.ended_at, s.initial_plan_snapshot
                FROM workout_sessions s
                WHERE s.user_id = ? AND s.data_generation = ? AND s.status = 'FINISHED'
                    AND s.deleted_at IS NULL AND s.deload_period_id IS NULL AND s.ended_at IS NOT NULL
                    AND EXISTS (SELECT 1
            """ + WEIGHT_FACTS + """
                    )
                ORDER BY s.ended_at DESC, s.id ASC
                LIMIT 1
            ) s ON true
            LEFT JOIN LATERAL (
                WITH facts AS MATERIALIZED (
                    SELECT p.id, p.session_exercise_id, p.ordinal, p.reps, p.completed_at,
                        CASE WHEN p.load_type = 'BODYWEIGHT' THEN (p.bodyweight_load->>'additionalWeightKg')::numeric
                             ELSE p.weight END AS weight
            """ + WEIGHT_FACTS + """
                ), batches AS (
                    SELECT session_exercise_id, max(completed_at) AS completed_at
                    FROM facts GROUP BY session_exercise_id
                ), preferred_batch AS (
                    SELECT b.session_exercise_id, origin."sourcePlacementId" AS source_placement_id
                    FROM batches b
                    LEFT JOIN jsonb_to_recordset(s.initial_plan_snapshot->'weightExercises') AS origin(
                        "sessionExerciseId" uuid, "sourcePlacementId" uuid
                    ) ON origin."sessionExerciseId" = b.session_exercise_id
                    ORDER BY coalesce(origin."sourcePlacementId" = k."sourcePlacementId", false) DESC,
                        b.completed_at DESC, b.session_exercise_id ASC
                    LIMIT 1
                )
                SELECT last_set.id AS performed_set_id, last_set.weight, b.session_exercise_id, b.source_placement_id,
                    (SELECT jsonb_agg(jsonb_build_object('ordinal', f.ordinal, 'reps', f.reps) ORDER BY f.ordinal)
                       FROM facts f WHERE f.session_exercise_id = b.session_exercise_id) AS repetitions
                FROM preferred_batch b
                CROSS JOIN LATERAL (
                    SELECT id, weight FROM facts ORDER BY completed_at DESC, ordinal DESC, id ASC LIMIT 1
                ) last_set
            ) fact ON true
            ORDER BY k.ordinality
            """;

    private final JdbcTemplate jdbc;
    private final WorkoutSessionRepository sessions;

    RecentWorkoutPerformance(JdbcTemplate jdbc, WorkoutSessionRepository sessions) {
        this.jdbc = jdbc;
        this.sessions = sessions;
    }

    @Transactional(transactionManager = "workoutTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View<Item> lookup(UUID owner, List<Lookup> items) {
        long generation = sessions.generation(owner, false);
        var result = jdbc.query(WEIGHT_LOOKUP, (row, index) -> {
            String key = row.getString("key");
            UUID session = row.getObject("session_id", UUID.class);
            if (session == null) return new Item(key, null, null);
            Instant endedAt = row.getTimestamp("ended_at").toInstant();
            var weight = new LatestWeight(session, endedAt, row.getObject("performed_set_id", UUID.class),
                    decimal(row.getBigDecimal("weight")));
            var sets = JSON.readTree(row.getString("repetitions")).valueStream()
                    .map(set -> new Repetition(set.get("ordinal").asInt(), set.get("reps").asInt())).toList();
            return new Item(key, weight, new PreviousRepetitions(session, endedAt,
                    row.getObject("session_exercise_id", UUID.class), row.getObject("source_placement_id", UUID.class), sets));
        }, json(items), owner, generation);
        return new View<>(owner, Long.toString(generation), result);
    }

    // Keep the existing optional cardio estimates after removing the shared history download.
    @Transactional(transactionManager = "workoutTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View<CardioItem> cardio(UUID owner, List<CardioLookup> items, boolean averageBpmEnabled) {
        long generation = sessions.generation(owner, false);
        var result = jdbc.query("""
                SELECT k.key, prior.distance, prior.average_bpm, prior.speed, prior.matches
                FROM ROWS FROM (jsonb_to_recordset(?::jsonb) AS (
                    key text, "standardExerciseId" uuid, "activityId" uuid, kind text
                )) WITH ORDINALITY AS k
                LEFT JOIN LATERAL (
                    SELECT min(c.distance) AS distance, CASE WHEN ? THEN min(c.average_bpm) END AS average_bpm,
                        min(c.measurement->>'actualSpeedKmh') AS speed, count(*) AS matches
                    FROM workout_sessions s
                    JOIN cardio_results c ON c.session_id = s.id AND c.deleted_at IS NULL AND c.status = 'COMPLETED'
                    JOIN session_exercises e ON e.session_id = s.id AND e.id = c.session_activity_id AND e.kind = 'CARDIO'
                        AND e.user_id = s.user_id AND e.data_generation = s.data_generation
                    WHERE s.user_id = ? AND s.data_generation = ? AND s.status = 'FINISHED'
                        AND s.deleted_at IS NULL AND s.deload_period_id IS NULL
                        AND e.standard_exercise_id = k."standardExerciseId" AND e.cardio_activity_id = k."activityId"
                        AND e.cardio_kind = k.kind
                        AND s.applied_plan_snapshot->'cardioActivities' @>
                            jsonb_build_array(jsonb_build_object('sessionActivityId', e.id))
                    GROUP BY s.id
                    ORDER BY s.closed_at DESC, s.id DESC
                    LIMIT 1
                ) prior ON true
                ORDER BY k.ordinality
                """, (row, index) -> new CardioItem(row.getString("key"), row.getInt("matches") == 1
                ? new CardioSuggestion(decimal(row.getBigDecimal("distance")), row.getObject("average_bpm", Integer.class),
                row.getString("speed")) : null), json(items), averageBpmEnabled, owner, generation);
        return new View<>(owner, Long.toString(generation), result);
    }
}
