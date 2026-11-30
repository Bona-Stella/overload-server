package com.overload.overload_server.statistics;

import java.time.*;
import java.util.*;

public record StatisticsResponse(UUID userId, String dataGeneration, LocalDate fromDate, LocalDate toDateExclusive,
        String planCoverage, Integer plannedWorkoutDays, String routineAchievementPercent,
        Weight summary, String cardioActiveMs, String cardioWorkoutDays, List<Day> days,
        List<Exercise> exercises, List<Cardio> cardio,
        String officialWorkoutMs, String sessionsWithoutCompleteTiming) {
    StatisticsResponse withPlanning(String coverage,Integer plannedDays,String rate) {
        return new StatisticsResponse(userId,dataGeneration,fromDate,toDateExclusive,coverage,plannedDays,rate,summary,cardioActiveMs,
                cardioWorkoutDays,days,exercises,cardio,officialWorkoutMs,sessionsWithoutCompleteTiming);
    }
    public record Weight(String plannedSets, String completedSets, String reps, String volumeLoadKg, String setsWithoutVolume) { }
    public record Day(LocalDate date, Weight weights, String cardioActiveMs) { }
    public record Exercise(UUID standardExerciseId, String name, Weight weights) { }
    public record Cardio(String kind, String name, String activeMs, String distanceKm, String recordsWithoutDistance) { }
}
