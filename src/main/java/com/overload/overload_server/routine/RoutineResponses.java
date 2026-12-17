package com.overload.overload_server.routine;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

public final class RoutineResponses {
	private RoutineResponses() { }
	public record Summary(UUID id, String name, String version, String tag, Instant createdAt,
            ScheduleSummary scheduleSummary, String firstCardioExerciseName) { }
    public record ScheduleSummary(int weightExerciseCount, int cardioExerciseCount, String plannedWeightSets,
                                  List<String> representativeExerciseNames) { }
	public record Listing(UUID userId, String dataGeneration, List<Summary> routines,
			@JsonInclude(JsonInclude.Include.NON_NULL) String resetGeneration) { }
	public record Weight(UUID id, UUID standardExerciseId, String exerciseName, UUID manufacturerId, String loadType, int setCount, int minReps,
			int maxReps, String initialWeightKg, String approvedWeightKg, Instant deletedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            com.overload.overload_server.catalog.StandardExercise.LoadSemantics loadSemantics) {
        public Weight(UUID id, UUID standardExerciseId, String exerciseName, UUID manufacturerId, String loadType,
                      int setCount, int minReps, int maxReps, String initialWeightKg, String approvedWeightKg, Instant deletedAt) {
            this(id, standardExerciseId, exerciseName, manufacturerId, loadType, setCount, minReps, maxReps,
                    initialWeightKg, approvedWeightKg, deletedAt, null);
        }
    }
	public record Intensity(String mode, String value) { }
	public record GoalRange(Integer min, Integer max) { }
	public record Plan(String kind, String name, int targetSeconds, String targetDistanceKm, Intensity intensity,
			String inclinePercent, String resistance, @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID activityId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID standardExerciseId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) GoalRange heartRateBpm,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) GoalRange cadence) {
        public Plan { heartRateBpm = null; }
        public Plan(String k,String n,int t,String d,Intensity i,String incline,String resistance,UUID a,UUID standard){
            this(k,n,t,d,i,incline,resistance,a,standard,null,null);
        }
        public Plan(String k,String n,int t,String d,Intensity i,String incline,String resistance){this(k,n,t,d,i,incline,resistance,null,null);}
        public Plan(String k,String n,int t,String d,Intensity i,String incline,String resistance,UUID a){this(k,n,t,d,i,incline,resistance,a,null);}
        public boolean sameCardioIdentity(Plan previous) {
            return java.util.Objects.equals(standardExerciseId, previous.standardExerciseId)
                    && java.util.Objects.equals(activityId, previous.activityId)
                    && (activityId == null || (kind.equals(previous.kind) && name.equals(previous.name)));
        }
    }
	public record Cardio(UUID id, Plan plan, Instant deletedAt) { }
	public record Detail(UUID userId, String dataGeneration, UUID id, String version, String name,
			List<Weight> weightPlacements, List<Cardio> cardioPlacements, String tag, Instant createdAt) { public Detail(UUID userId,String generation,UUID id,String version,String name,List<Weight> weights,List<Cardio> cardio){this(userId,generation,id,version,name,weights,cardio,null,null);} }
	static String decimal(BigDecimal value) { return value == null ? null : value.stripTrailingZeros().toPlainString(); }
	static Cardio cardio(RoutineCardioPlacement value) {
		return new Cardio(value.id, plan(value.plan()), value.deletedAt);
	}
	static Plan plan(RoutineRequests.Plan value) {
		return new Plan(value.kind(), value.name(), value.targetSeconds(), decimal(value.targetDistanceKm()),
				value.intensityMode() == null ? null : new Intensity(value.intensityMode(), decimal(value.intensityValue())),
				decimal(value.inclinePercent()), decimal(value.resistance()), value.activityId(), value.standardExerciseId(),
				value.heartRateBpm(), value.cadence());
	}
}
