package com.overload.overload_server.statistics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class ActivityResponse {
    record Candidate(String key, ActivityQuery.Kind kind, UUID standardExerciseId, String name, List<String> aliases,
                     UUID manufacturerId, String loadType, UUID cardioActivityId, String regionCode,
                     boolean hasMuscleInfo, String primaryMuscleName, Instant lastPerformedAt) { }
    record Candidates(UUID userId, String dataGeneration, StatisticsQuery range, List<Candidate> items, String nextCursor) { }
    record Day(LocalDate date, String completedSets, String volumeKg) { }
    record Totals(String completedSets, String volumeKg) { }
    record Trend(UUID userId, String dataGeneration, StatisticsQuery range, ActivityQuery.Dimension dimension,
                 String target, List<Day> days, Totals totals) { }

    private ActivityResponse() { }
}
