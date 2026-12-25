package com.overload.overload_server.statistics;

import com.overload.overload_server.routine.RoutineResponses;
import java.time.LocalDate;
import java.util.*;

public record StatisticsOverview(StatisticsResponse statistics, String effectiveWorkoutDays, int unknownPlanDays,
                                 int unverifiableDays, List<PlannedDay> plannedDays,List<CardioTotal> cardioByKind,
                                 List<CardioCategoryTotal> cardioByCategory, String plannedCardioMs,
                                 ClassifiedSets.PlannedGroups plannedGroups, ClassifiedSets.ActualGroups actualGroups,
                                 boolean hasCompletedWorkout, int completedSessions, boolean noPlannedWorkouts) {
    public record CardioCategoryTotal(String category, String activeMs, String distanceKm, String recordsWithoutDistance) { }
    public record CardioTotal(String kind,String activeMs,String distanceKm,String manualDistanceKm,String calculatedDistanceKm,String unknownSourceDistanceKm,
            String manualRecords,String calculatedRecords,String unknownSourceRecords,String recordsWithoutDistance) { }
    public record Fraction(String numerator, String denominator) { }
    public record Achievement(Integer plannedExercises, Integer completedExercises, UUID selectedSessionId,
                              Fraction officialFraction, String displayStatus, PerformedRoutine performedRoutine) { }
    /** The routine of the selected session. It can differ from the routine assigned to the date. */
    public record PerformedRoutine(UUID id, String name, String tag) { }
    public record PlannedDay(LocalDate date, String status, String scheduleVersion, RoutineResponses.Detail plan,
                             String reviewStatus, String reviewRevision, Achievement achievement) {
        public PlannedDay(LocalDate date, String status, String version, RoutineResponses.Detail plan) {
            this(date, status, version, plan, null, null,
                    "REST".equals(status)
                            ? new Achievement(0, 0, null, null, "REST", null)
                            : new Achievement(null, null, null, null, "UNVERIFIABLE", null));
        }
    }
}
