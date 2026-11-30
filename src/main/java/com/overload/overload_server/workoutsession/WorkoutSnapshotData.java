package com.overload.overload_server.workoutsession;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public final class WorkoutSnapshotData {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private WorkoutSnapshotData() {
    }

    public record Exercise(UUID id, String kind, UUID standardExerciseId,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID replacesInitialExerciseId) {
        public Exercise(UUID id, String kind, UUID standardExerciseId) { this(id, kind, standardExerciseId, null); }
    }

    public record WeightPlan(UUID sessionExerciseId, int setCount, int minReps, int maxReps, UUID manufacturerId, String loadType) {
    }

    public record CardioPlan(UUID sessionActivityId, JsonNode plan) {
    }

    public record Plan(int schemaVersion, List<WeightPlan> weightExercises, List<CardioPlan> cardioActivities) {
    }

    public record Context(String kind, UUID requestId) {
    }

    public record BodyweightLoad(String additionalWeightKg) { }
    public record SetValue(UUID id, UUID sessionExerciseId, int ordinal, String weightKg, int reps, Instant completedAt, Context weightContext, UUID manufacturerId, String loadType,
            @JsonInclude(JsonInclude.Include.NON_NULL) BodyweightLoad bodyweightLoad) {
        public SetValue(UUID id,UUID sessionExerciseId,int ordinal,String weightKg,int reps,Instant completedAt,Context weightContext,UUID manufacturerId,String loadType){
            this(id,sessionExerciseId,ordinal,weightKg,reps,completedAt,weightContext,manufacturerId,loadType,null);
        }
    }

    public record CardioMeasurement(String actualSpeedKmh, String distanceSource, String actualInclinePercent) { }
    public record CardioValue(Long timerMs, Long activeMs, Boolean corrected, String distanceKm, Integer averageBpm,
            @JsonInclude(JsonInclude.Include.NON_NULL) CardioMeasurement measurement) {
        public CardioValue(Long timerMs,Long activeMs,Boolean corrected,String distanceKm,Integer averageBpm){this(timerMs,activeMs,corrected,distanceKm,averageBpm,null);}
    }

    public record Cardio(UUID id, UUID sessionActivityId, String status, Instant startedAt, Instant occurredAt, CardioValue result) {
    }

    public record Approval(UUID id, UUID sessionExerciseId, @JsonFormat(shape = JsonFormat.Shape.STRING) long sequence,
        UUID previousRequestId, @JsonFormat(shape = JsonFormat.Shape.STRING) long expectedRoutineVersion,
        String previousApprovedWeightKg, String nextApprovedWeightKg, Instant occurredAt) {
    }

    public record WeightInterval(Instant startedAt, Instant endedAt, UUID sessionExerciseId, int setOrdinal, UUID attemptId) { }
    public record WeightTiming(int schemaVersion,boolean complete,List<WeightInterval> intervals) { }
    public record State(List<Exercise> sessionExercises, Plan appliedPlan, List<SetValue> performedSets, List<Cardio> cardioResults,
        List<UUID> deletedPerformedSetIds, List<UUID> deletedCardioResultIds, List<Approval> approvalRequests,@JsonInclude(JsonInclude.Include.NON_NULL) WeightTiming weightTiming,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean originalCombinationChanged, @JsonInclude(JsonInclude.Include.NON_NULL) WorkoutTiming.Timeline timeline) {
        public State(List<Exercise> e,Plan p,List<SetValue> s,List<Cardio> c,List<UUID> ds,List<UUID> dc,List<Approval> a,WeightTiming timing){this(e,p,s,c,ds,dc,a,timing,null,null);}
        public State(List<Exercise> e,Plan p,List<SetValue> s,List<Cardio> c,List<UUID> ds,List<UUID> dc,List<Approval> a){this(e,p,s,c,ds,dc,a,null,null,null);}
    }

    public record Save(long dataGeneration, UUID editorDeviceId, long writerEpoch, long localRevision, State snapshot) {
    }
    public record Finish(Save state, Instant endedAt) { }
    public record FinishAck(UUID userId,String dataGeneration,UUID sessionId,String status,String writerEpoch,
            String acceptedLocalRevision,String version,String currentVersion,Instant deletedAt,Instant snapshotSavedAt,Instant lastWorkoutSyncedAt,
            Instant endedAt,Instant closedAt,boolean duplicate,List<ApprovalResult> approvalResults,
            WorkoutAssessment.Result completionAssessment, com.overload.overload_server.completion.InitialPlanCompletion.Achievement achievement) { }

    public record Resolve(long dataGeneration, UUID editorDeviceId, long writerEpoch, long expectedSessionVersion,
        long expectedLocalRevision, UUID sessionExerciseId, List<UUID> pendingRequestIds,
        String decision, Instant occurredAt, Approval newApprovalRequest) {
    }

    public record ApprovalResult(UUID id, UUID sessionExerciseId, String sequence, String status, String reason,
        UUID approvalEventId, String routineVersionBefore, String routineVersionAfter,
        Instant resolvedAt, UUID resolvedByRequestId) {
    }

    public record RecordedContext(UUID setId, String approvalStateAtRecording, String approvedWeightKgAtRecording) {
    }

    public record View(State state, List<ApprovalResult> approvalResults, List<RecordedContext> recordedContexts) {
    }

    public record Ack(UUID userId, String dataGeneration, UUID sessionId, String writerEpoch, String acceptedLocalRevision,
        String version, Instant snapshotSavedAt, Instant lastWorkoutSyncedAt, boolean duplicate,
        List<ApprovalResult> approvalResults) {
    }

    public record Resolution(UUID userId, String dataGeneration, UUID sessionId, String writerEpoch, String localRevision,
        String version, Instant lastWorkoutSyncedAt, List<ApprovalResult> approvalResults) {
    }

    static String json(Object value) {
        return JSON.writeValueAsString(value);
    }

    static String decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    static Plan initial(InitialPlan plan) {
        return new Plan(2, plan.weightExercises().stream().map(p -> new WeightPlan(p.sessionExerciseId(), p.setCount(), p.minReps(), p.maxReps(), p.manufacturerId(), p.loadType())).toList(),
            plan.cardioActivities().stream().map(p -> new CardioPlan(p.sessionActivityId(), JSON.valueToTree(p.plan()))).toList());
    }
}
