package com.overload.overload_server.workoutsession;

/** SQL predicates for effective closed-workout evidence, using session alias ws and fact aliases ps/c. */
public final class PerformedFacts {
    private PerformedFacts() { }

    public static final String CLOSED = "ws.deleted_at IS NULL AND ws.status IN ('FINISHED','AUTO_CLOSED')";
    public static final String WEIGHT = "ps.kind='WEIGHT' AND ps.deleted_at IS NULL";
    public static final String CARDIO = "c.status='COMPLETED' AND c.deleted_at IS NULL";
    public static final String EXERCISE_SESSION = """
            se.session_id=ws.id AND se.user_id=ws.user_id AND se.data_generation=ws.data_generation
            """;
    public static final String WEIGHT_EXERCISE = "ps.session_id=ws.id AND ps.session_exercise_id=se.id";
    public static final String CARDIO_EXERCISE = "c.session_id=ws.id AND c.session_activity_id=se.id";
    public static final String WEIGHT_LABEL = """
            coalesce(se.name_at_addition, (
                SELECT item->>'exerciseName' FROM jsonb_array_elements(ws.initial_plan_snapshot->'weightExercises') item
                WHERE item->>'sessionExerciseId'=se.id::text
            ))
            """;
    public static final String CARDIO_PLAN = """
            coalesce(
                (SELECT item->'plan' FROM jsonb_array_elements(ws.initial_plan_snapshot->'cardioActivities') item
                 WHERE item->>'sessionActivityId'=se.id::text),
                (SELECT item->'plan' FROM jsonb_array_elements(ws.applied_plan_snapshot->'cardioActivities') item
                 WHERE item->>'sessionActivityId'=se.id::text)
            )
            """;

    public static final String CARDIO_LABEL = "coalesce(se.name_at_addition, plan.value->>'name')";
    public static final String CARDIO_ACTIVITY = "coalesce(se.cardio_activity_id, (plan.value->>'activityId')::uuid)";
    public static final String CARDIO_KIND = "coalesce(se.cardio_kind, plan.value->>'kind')";
    public static final String HISTORICAL_CARDIO = """
            CROSS JOIN LATERAL (SELECT CASE WHEN se.standard_exercise_id IS NULL THEN (%s) END AS value) plan
            """.formatted(CARDIO_PLAN);

    public static String candidateKey(String fields) {
        return "encode(sha256(convert_to(jsonb_build_array(" + fields + ")::text,'UTF8')),'hex') COLLATE \"C\"";
    }
}
