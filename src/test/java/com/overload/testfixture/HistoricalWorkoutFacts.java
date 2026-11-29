package com.overload.testfixture;

import com.overload.overload_server.workoutsession.WorkoutSnapshotData;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/** Historical facts already present before the removal of the closed-session recovery endpoint. */
public final class HistoricalWorkoutFacts {
    private HistoricalWorkoutFacts() { }

    public static void seed(JdbcTemplate jdbc,UUID session,List<WorkoutSnapshotData.SetValue> sets,List<WorkoutSnapshotData.Cardio> cardio) {
        for(var set:sets) jdbc.update("""
                INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,
                                           context_kind,approval_state_at_recording,approved_weight_at_recording,manufacturer_id,load_type)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,set.id(),session,set.sessionExerciseId(),set.ordinal(),new BigDecimal(set.weightKg()),set.reps(),
                Timestamp.from(set.completedAt()),set.weightContext().kind(),set.weightContext().kind(),
                set.weightContext().kind().equals("INITIAL_APPROVED")?new BigDecimal(set.weightKg()):null,set.manufacturerId(),set.loadType());
        for(var fact:cardio) jdbc.update("""
                INSERT INTO cardio_results(id,session_id,session_activity_id,status,started_at,occurred_at,
                                           timer_ms,active_ms,corrected,distance,average_bpm)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,fact.id(),session,fact.sessionActivityId(),fact.status(),Timestamp.from(fact.startedAt()),Timestamp.from(fact.occurredAt()),
                fact.result().timerMs(),fact.result().activeMs(),fact.result().corrected(),
                fact.result().distanceKm()==null?null:new BigDecimal(fact.result().distanceKm()),fact.result().averageBpm());
    }
}
