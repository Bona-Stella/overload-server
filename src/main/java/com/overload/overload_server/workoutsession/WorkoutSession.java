package com.overload.overload_server.workoutsession;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.overload.overload_server.workoutsession.WorkoutSessionFailure.Reason.*;

@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "workout_sessions")
public class WorkoutSession {
    @Id UUID id;
    @Column(name = "user_id", nullable = false, updatable = false) UUID userId;
    @Column(name = "data_generation", nullable = false, updatable = false) long dataGeneration;
    @Column(name = "source_routine_id", updatable = false) UUID sourceRoutineId;
    @Column(name="schedule_version_at_start",updatable=false) Long scheduleVersionAtStart;
    @Column(nullable = false, columnDefinition = "text") String status;
    @Column(nullable = false) long version;
    @Column(name = "started_at", nullable = false, updatable = false) Instant startedAt;
    @Column(name = "workout_date", nullable = false, updatable = false) LocalDate workoutDate;
    @Column(name = "started_time_zone", nullable = false, updatable = false, columnDefinition = "text") String startedTimeZone;
    @Column(name = "started_device_id", nullable = false, updatable = false) UUID startedDeviceId;
    @Column(name = "editor_device_id", nullable = false) UUID editorDeviceId;
    @Column(name = "writer_epoch", nullable = false) long writerEpoch;
    @Column(name = "local_revision", nullable = false) long localRevision;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "initial_plan_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb") String initialPlan;
    @Column(name = "last_workout_synced_at", nullable = false) Instant lastWorkoutSyncedAt;
    @Column(name = "created_at", nullable = false, updatable = false) Instant createdAt;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name="applied_plan_snapshot",nullable=false,columnDefinition="jsonb") String appliedPlan;
    @Column(name="last_snapshot_hash",columnDefinition="text") String lastSnapshotHash;
    @Column(name="last_snapshot_saved_at") Instant lastSnapshotSavedAt;
    @Column(name="ended_at") Instant endedAt;
    @Column(name="closed_at") Instant closedAt;
    @Column(name="deleted_at") Instant deletedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name="completion_assessment_snapshot",columnDefinition="jsonb") String completionAssessment;

    @JdbcTypeCode(SqlTypes.JSON) @Column(name="completion_weight_review_snapshot",columnDefinition="jsonb") String completionWeightReview;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name="weight_timing_snapshot",columnDefinition="jsonb") String weightTiming;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name="workout_timeline",columnDefinition="jsonb") String workoutTimeline;
    @Column(name="timing_completed_at_checkpoint") boolean timingCompletedAtCheckpoint;
    @Column(name="timing_editor_started_at") Instant timingEditorStartedAt;
    @Column(name="deload_period_id",updatable=false) UUID deloadPeriodId;
    @Column(name="deload_plan_id",updatable=false) UUID deloadPlanId;
    @Column(name="had_deload_activity",insertable=false,updatable=false) boolean hadDeloadActivity;
    @Column(name="abandoned_at") Instant abandonedAt;
    @Column(name = "original_combination_changed") boolean originalCombinationChanged;

    boolean deload(){return deloadPeriodId!=null;}
    protected WorkoutSession() { }

    boolean autoClose(Instant now) {
        if (!status.equals("ACTIVE")) return false;
        if (version == Long.MAX_VALUE) throw new WorkoutSessionFailure(WRITE_CONFLICT);
        now=now.truncatedTo(ChronoUnit.MICROS);
        status = "AUTO_CLOSED"; closedAt = now; updatedAt = now; version++;
        return true;
    }

    /** The user discarded a workout in progress. Closing and deleting it at one instant is the durable mark of that choice. */
    void cancel(Instant at) {
        status = "AUTO_CLOSED";
        closedAt = at;
        deletedAt = at;
        updatedAt = at.isBefore(updatedAt) ? updatedAt : at;
        version++;
    }
    boolean cancelled() { return status.equals("AUTO_CLOSED") && deletedAt != null && deletedAt.equals(closedAt); }

    void markDeloadAbandoned(Instant at) {
        if (status.equals("ACTIVE")) {
            status = "AUTO_CLOSED";
            closedAt = at;
        }
        abandonedAt = at;
        if (deletedAt == null) deletedAt = at;
        updatedAt = at.isBefore(updatedAt) ? updatedAt : at;
        version++;
    }

    static WorkoutSession start(UUID owner, WorkoutSessionRequests.Start input, InitialPlan plan, Instant now) {
        // Server metadata must survive PostgreSQL's microsecond round trip unchanged.
        now=now.truncatedTo(ChronoUnit.MICROS);
        var value = new WorkoutSession();
        value.id = input.id(); value.userId = owner; value.dataGeneration = input.dataGeneration();
        value.sourceRoutineId = input.routineId(); value.status = "ACTIVE";
        value.startedAt = input.startedAt(); value.workoutDate = input.workoutDate(); value.startedTimeZone = input.startedTimeZone();
        value.startedDeviceId = input.editorDeviceId(); value.editorDeviceId = input.editorDeviceId();
        value.initialPlan = plan.json(); value.lastWorkoutSyncedAt = now; value.createdAt = now; value.updatedAt = now;
        value.appliedPlan=WorkoutSnapshotData.json(WorkoutSnapshotData.initial(plan));
        return value;
    }

    boolean sameStart(WorkoutSessionRequests.Start input) {
        return !deload() && java.util.Objects.equals(sourceRoutineId,input.routineId()) && startedDeviceId.equals(input.editorDeviceId())
                && startedAt.equals(input.startedAt()) && workoutDate.equals(input.workoutDate()) && startedTimeZone.equals(input.startedTimeZone());
    }

    void takeover(WorkoutSessionRequests.Takeover input, Instant now) {
        if (deletedAt!=null) throw new WorkoutSessionFailure(SESSION_DELETED);
        if (!status.equals("ACTIVE")) throw new WorkoutSessionFailure(SESSION_NOT_ACTIVE);
        // Lost response retry confirms the immediately preceding takeover without moving counters or the deadline.
        if (input.expectedWriterEpoch() < Long.MAX_VALUE && writerEpoch == input.expectedWriterEpoch() + 1
                && editorDeviceId.equals(input.editorDeviceId())) return;
        if (writerEpoch != input.expectedWriterEpoch()) throw new WorkoutSessionFailure(EDITOR_OWNERSHIP_LOST);
        if (writerEpoch == Long.MAX_VALUE || version == Long.MAX_VALUE) throw new WorkoutSessionFailure(WRITE_CONFLICT);
        editorDeviceId = input.editorDeviceId(); writerEpoch++; localRevision = 0; version++; updatedAt = now;
        timingEditorStartedAt = now.truncatedTo(ChronoUnit.MILLIS);
        var timeline = WorkoutTiming.readTimeline(workoutTimeline);
        if (timeline != null && timeline.throughAt().isAfter(timingEditorStartedAt))
            timingEditorStartedAt = timeline.throughAt();
        var weight = WorkoutTiming.readWeight(weightTiming);
        if (weight != null && !weight.intervals().isEmpty()) {
            var lastObservedAt = weight.intervals().getLast().endedAt();
            if (lastObservedAt.isAfter(timingEditorStartedAt)) timingEditorStartedAt = lastObservedAt;
        }
        lastSnapshotHash=null; lastSnapshotSavedAt=null;
    }
}
