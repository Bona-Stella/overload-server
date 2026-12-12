package com.overload.overload_server.statistics;

import java.time.Instant;
import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import java.util.List;
import java.util.UUID;

public final class GrowthResponse {
    public record Exercise(UUID standardExerciseId, String name, List<String> aliases, String regionCode, String primaryMuscleName,
                           Instant lastApprovalAt) { }
    public record Point(UUID id, UUID placementId, String routineName, String previousWeightKg, String approvedWeightKg,
                        Instant occurredAt, Instant recordedAt, String source, UUID sessionId) { }
    public record Search(UUID userId, String dataGeneration, String period, GrowthQuery.Range range, String query,
                         int offset, List<Exercise> exercises, Integer nextOffset) { }
    public record History(UUID userId, String dataGeneration, String period, GrowthQuery.Range range,
                          UUID standardExerciseId, List<Point> points, String nextCursor, LoadSemantics loadSemantics) { }
}
