package com.overload.overload_server.statistics;

import com.overload.overload_server.catalog.CatalogReadService.Classification;
import com.overload.overload_server.catalog.Muscle;
import com.overload.overload_server.catalog.CatalogResponses.MuscleDefinition;
import com.overload.overload_server.catalog.StandardExercise;
import java.math.BigDecimal;
import java.util.*;

public final class ClassifiedSets {
    record Bucket(String code, String plannedSets) { }
    record MuscleBucket(UUID muscleId, Muscle.Group groupCode, String name, Muscle.RecommendationBasis recommendationBasis,
                        String recommendationSource, Muscle.GrowthGuide growthGuide,
                        String participatingSets, String contributionSets) { }
    record Dimensions(List<Bucket> frontBack, List<Bucket> ppl, List<Bucket> region, List<MuscleBucket> muscles) { }
    record Unknown(String frontBack, String ppl, String region, String muscles) {
        boolean hasMissingEvidence() {
            return !"0".equals(frontBack) || !"0".equals(ppl) || !"0".equals(region) || !"0".equals(muscles);
        }
    }
    public record PlannedGroups(PlannedDimensions byDimension, Unknown unknownByDimension) { }
    record PlannedDimensions(List<Bucket> frontBack, List<Bucket> ppl, List<Bucket> region, List<PlannedMuscle> muscles) { }
    record PlannedMuscle(UUID muscleId, String participatingSets, String contributionSets) { }
    public record ActualGroups(ActualDimensions byDimension, Unknown unknownByDimension) { }
    record ActualDimensions(List<ActualBucket> frontBack, List<ActualBucket> ppl,
                            List<ActualBucket> region, List<ActualMuscle> muscles) { }
    record ActualBucket(String code, String completedSets, String volumeKg) { }
    record ActualMuscle(UUID muscleId, Muscle.Group groupCode, String name, String participatingSets,
                        String contributionSets, String volumeKg) { }

    record Plan(UUID userId, String dataGeneration, UUID presetId, String presetVersion, String scheduleVersion,
                List<RoutineVersion> routineVersions, String plannedSets, int plannedWorkoutDays,
                Dimensions byDimension, Map<Muscle.Group, String> muscleGroupSubtotals) { }
    record RoutineVersion(UUID routineId, String version) { }

    record Counts(long total, Map<StandardExercise.FrontBackSplit, Long> frontBack,
                  Map<StandardExercise.PplSplit, Long> ppl, Map<Muscle.Group, Long> region,
                  Map<UUID, Participation> muscles, Unknown unknown,
                  Map<StandardExercise.FrontBackSplit, BigDecimal> frontBackVolume,
                  Map<StandardExercise.PplSplit, BigDecimal> pplVolume, Map<Muscle.Group, BigDecimal> regionVolume,
                  Map<UUID, BigDecimal> muscleVolume) {
        Dimensions planDimensions(List<MuscleDefinition> directory) {
            return new Dimensions(buckets(frontBack, StandardExercise.FrontBackSplit.values()),
                    buckets(ppl, StandardExercise.PplSplit.values()), buckets(region, Muscle.Group.values()),
                    directory.stream().map(muscle -> {
                        var count = muscles.getOrDefault(muscle.id(), Participation.ZERO);
                        return new MuscleBucket(muscle.id(), muscle.groupCode(), muscle.name(), muscle.recommendationBasis(), muscle.recommendationSource(), muscle.growthGuide(),
                                Long.toString(count.sets()), count.contribution());
                    }).toList());
        }

        PlannedDimensions plannedDimensions(List<MuscleDefinition> directory) {
            return new PlannedDimensions(buckets(frontBack, StandardExercise.FrontBackSplit.values()),
                    buckets(ppl, StandardExercise.PplSplit.values()), buckets(region, Muscle.Group.values()),
                    directory.stream().map(muscle -> {
                        var count = muscles.getOrDefault(muscle.id(), Participation.ZERO);
                        return new PlannedMuscle(muscle.id(), Long.toString(count.sets()), count.contribution());
                    }).toList());
        }

        ActualDimensions actualDimensions(List<MuscleDefinition> directory) {
            return new ActualDimensions(actualBuckets(frontBack, frontBackVolume, StandardExercise.FrontBackSplit.values()),
                    actualBuckets(ppl, pplVolume, StandardExercise.PplSplit.values()),
                    actualBuckets(region, regionVolume, Muscle.Group.values()),
                    directory.stream().map(muscle -> {
                        var count = muscles.getOrDefault(muscle.id(), Participation.ZERO);
                        return new ActualMuscle(muscle.id(), muscle.groupCode(), muscle.name(), Long.toString(count.sets()),
                                count.contribution(), decimal(muscleVolume.get(muscle.id())));
                    }).toList());
        }

        Map<Muscle.Group, String> plannedMuscleSubtotals(List<MuscleDefinition> directory) {
            var totals = new EnumMap<Muscle.Group, BigDecimal>(Muscle.Group.class);
            for (var muscle : directory) {
                totals.merge(muscle.groupCode(), muscles.getOrDefault(muscle.id(), Participation.ZERO).contributionValue(), BigDecimal::add);
            }
            var result = new EnumMap<Muscle.Group, String>(Muscle.Group.class);
            totals.forEach((group, total) -> result.put(group, total.stripTrailingZeros().toPlainString()));
            return result;
        }
    }

    record Participation(long primary, long secondary) {
        private static final Participation ZERO = new Participation(0, 0);
        long sets() { return Math.addExact(primary, secondary); }
        BigDecimal contributionValue() {
            return BigDecimal.valueOf(primary).add(BigDecimal.valueOf(secondary).divide(BigDecimal.TWO));
        }
        String contribution() { return contributionValue().stripTrailingZeros().toPlainString(); }
        Participation add(String role, long count) {
            return "PRIMARY".equals(role) ? new Participation(Math.addExact(primary, count), secondary)
                    : new Participation(primary, Math.addExact(secondary, count));
        }
    }

    static Counts count(Map<UUID, Long> sets, Map<UUID, Classification> classifications) {
        return count(sets, classifications, Map.of());
    }

    static Counts count(Map<UUID, Long> sets, Map<UUID, Classification> classifications, Map<UUID, BigDecimal> volumes) {
        var frontBack = new EnumMap<StandardExercise.FrontBackSplit, Long>(StandardExercise.FrontBackSplit.class);
        var ppl = new EnumMap<StandardExercise.PplSplit, Long>(StandardExercise.PplSplit.class);
        var region = new EnumMap<Muscle.Group, Long>(Muscle.Group.class);
        var muscles = new HashMap<UUID, Participation>();
        var frontBackVolume = new EnumMap<StandardExercise.FrontBackSplit, BigDecimal>(StandardExercise.FrontBackSplit.class);
        var pplVolume = new EnumMap<StandardExercise.PplSplit, BigDecimal>(StandardExercise.PplSplit.class);
        var regionVolume = new EnumMap<Muscle.Group, BigDecimal>(Muscle.Group.class);
        var muscleVolume = new HashMap<UUID, BigDecimal>();
        long total = 0, missingTargets = 0;
        for (var entry : sets.entrySet()) {
            long count = entry.getValue();
            total = Math.addExact(total, count);
            var exercise = classifications.get(entry.getKey());
            if (exercise == null) {
                missingTargets = Math.addExact(missingTargets, count);
                continue;
            }
            add(frontBack, exercise.frontBackSplit(), count);
            add(ppl, exercise.pplSplit(), count);
            add(region, exercise.reviewedRegionCode(), count);
            var volume = volumes.get(entry.getKey());
            addVolume(frontBackVolume, exercise.frontBackSplit(), volume);
            addVolume(pplVolume, exercise.pplSplit(), volume);
            addVolume(regionVolume, exercise.reviewedRegionCode(), volume);
            if (exercise.firstPrimaryMuscleId() == null) missingTargets = Math.addExact(missingTargets, count);
            // The mapping key is unique per exercise and muscle, regardless of role.
            for (var muscle : exercise.muscles()) {
                muscles.compute(muscle.id(), (id, value) -> (value == null ? Participation.ZERO : value).add(muscle.role(), count));
                if ("PRIMARY".equals(muscle.role())) addVolume(muscleVolume, muscle.id(), volume);
            }
        }
        return new Counts(total, Map.copyOf(frontBack), Map.copyOf(ppl), Map.copyOf(region), Map.copyOf(muscles),
                new Unknown(missing(total, frontBack), missing(total, ppl), missing(total, region), Long.toString(missingTargets)),
                frontBackVolume, pplVolume, regionVolume, muscleVolume);
    }

    private static <T> void addVolume(Map<T, BigDecimal> totals, T code, BigDecimal volume) {
        if (code != null && volume != null) totals.merge(code, volume, BigDecimal::add);
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static <T extends Enum<T>> List<ActualBucket> actualBuckets(Map<T, Long> counts, Map<T, BigDecimal> volumes, T[] codes) {
        return Arrays.stream(codes).map(code -> new ActualBucket(code.name(),
                Long.toString(counts.getOrDefault(code, 0L)), decimal(volumes.get(code)))).toList();
    }

    private static <T> void add(Map<T, Long> buckets, T code, long count) {
        if (code != null) buckets.merge(code, count, Math::addExact);
    }

    private static String missing(long total, Map<?, Long> buckets) {
        return Long.toString(total - buckets.values().stream().mapToLong(Long::longValue).sum());
    }

    private static <T extends Enum<T>> List<Bucket> buckets(Map<T, Long> counts, T[] codes) {
        return Arrays.stream(codes).map(code -> new Bucket(code.name(), Long.toString(counts.getOrDefault(code, 0L)))).toList();
    }
}
