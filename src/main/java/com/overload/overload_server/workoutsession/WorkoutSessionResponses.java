package com.overload.overload_server.workoutsession;

import java.time.*;
import java.util.List;
import com.overload.overload_server.completion.InitialPlanCompletion;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class WorkoutSessionResponses {
    private WorkoutSessionResponses() { }
    public record Detail(UUID userId, String dataGeneration, UUID id, String status, String version,
                         Instant startedAt, LocalDate workoutDate, String startedTimeZone, UUID editorDeviceId,
                         String writerEpoch, String localRevision, Instant lastWorkoutSyncedAt, InitialPlan initialPlan,
                         Instant lastSnapshotSavedAt, WorkoutSnapshotData.View snapshot,
                         Instant endedAt, Instant closedAt, JsonNode completionAssessment, Instant deletedAt,
                         Instant timingEditorStartedAt, WorkoutTiming.Summary timing,
                         InitialPlanCompletion.Achievement achievement, List<InitialPlanCompletion.SlotDetail> achievementDetails,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean recordCorrected,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID deloadPeriodId,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID deloadPlanId) { }
    public record Active(UUID userId, String dataGeneration, Detail session) { }
    public record ClosedSummary(UUID id, String version, UUID routineId, String routineName, String status,
                                Instant startedAt, Instant endedAt, Instant closedAt, LocalDate workoutDate,
                                LocalDate recordDate, String displayTimeZone, InitialPlanCompletion.Achievement achievement,
                                WorkoutTiming.Summary timing, boolean recordCorrected) { }
    public record ClosedPage(UUID userId, String dataGeneration, ClosedRecordQuery.Range range,
                             List<ClosedSummary> sessions, String nextCursor,
                             @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                             List<SearchSuggestion> suggestions) { }
    public record SearchSuggestion(String name) { }
    record Started(boolean created, Detail session) { }
    static Detail detail(WorkoutSession value,WorkoutSnapshotData.View snapshot, boolean recordCorrected, InitialPlanCompletion.Result achievement) {
        long cardioMs = snapshot.state().cardioResults().stream().filter(c -> c.status().equals("COMPLETED"))
                .mapToLong(c -> c.result().activeMs()).sum();
        return new Detail(value.userId, Long.toString(value.dataGeneration), value.id, value.status, Long.toString(value.version),
                value.startedAt, value.workoutDate, value.startedTimeZone, value.editorDeviceId, Long.toString(value.writerEpoch),
                Long.toString(value.localRevision), value.lastWorkoutSyncedAt, InitialPlan.read(value.initialPlan),value.lastSnapshotSavedAt,snapshot,
                value.endedAt,value.closedAt,value.completionAssessment==null?null:WorkoutSnapshotData.JSON.readTree(value.completionAssessment),value.deletedAt,value.timingEditorStartedAt,WorkoutTiming.summarize(value,cardioMs),
                achievement == null ? null : achievement.achievement(), achievement == null ? List.of() : achievement.details(),value.status.equals("ACTIVE")?null:recordCorrected,value.deloadPeriodId,value.deloadPlanId);
    }
}
