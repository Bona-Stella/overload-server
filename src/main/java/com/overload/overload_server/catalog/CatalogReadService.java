package com.overload.overload_server.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@Transactional(transactionManager = "workoutTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CatalogReadService {
    private final StandardExerciseRepository exercises;
    private final ExerciseAliasRepository aliases;
    private final ManufacturerRepository manufacturers;
    private final StandardCardioCatalog cardio;
    private final MuscleRepository muscles;

    CatalogReadService(StandardExerciseRepository exercises, ExerciseAliasRepository aliases, ManufacturerRepository manufacturers,
                       StandardCardioCatalog cardio, MuscleRepository muscles) {
        this.exercises = exercises; this.aliases = aliases; this.manufacturers = manufacturers; this.cardio = cardio; this.muscles = muscles;
    }

    public CatalogResponses.SearchData searchData() {
        var selectable = exercises.findAllByActiveTrueOrderByIdAsc().stream()
                .filter(StandardExercise::isSelectableForSetsReps).toList();
        var byExercise = aliasesByExercise();
        var muscles = musclesByExercise();
        return new CatalogResponses.SearchData(1, selectable.stream().map(exercise -> {
            var targets = muscles.getOrDefault(exercise.getId(), List.of());
            return new CatalogResponses.Exercise(exercise.getId(), exercise.getName(), byExercise.getOrDefault(exercise.getId(), List.of()),
                    targets, exercise.getPplSplit(), exercise.getFrontBackSplit(), exercise.getReviewedRegionCode(),
                    firstPrimary(targets), exercise.getLoadSemantics());
        }).toList());
    }

    public CatalogResponses.Catalog catalog() {
        var byExercise = aliasesByExercise();
        var muscles = musclesByExercise();
        var cardioKinds = new HashMap<UUID, String>();
        for (var choice : cardio.choices()) cardioKinds.put(choice.id(), choice.kind());
        return new CatalogResponses.Catalog(exercises.findAllByActiveTrueOrderByIdAsc().stream()
                .filter(StandardExercise::isPublished)
                .map(exercise -> {
                    var targets = muscles.getOrDefault(exercise.getId(), List.of());
                    return new CatalogResponses.CatalogItem(exercise.getId(), exercise.getName(),
                            byExercise.getOrDefault(exercise.getId(), List.of()), targets, exercise.getExerciseType(),
                            exercise.getRecordMethod(), exercise.getInstructionsKo(), exercise.getEquipmentDescription(),
                            exercise.getPplSplit(), exercise.getFrontBackSplit(), exercise.getReviewedRegionCode(), firstPrimary(targets), exercise.getLoadSemantics(),
                            cardioKinds.get(exercise.getId()));
                })
                .toList());
    }

    public CatalogResponses.CardioChoices cardioChoices() {
        var byExercise = aliasesByExercise();
        return new CatalogResponses.CardioChoices(cardio.choices().stream().map(c -> new StandardCardioCatalog.Choice(
                c.id(), c.activityId(), c.category(), c.name(), c.kind(), byExercise.getOrDefault(c.id(), List.of()))).toList());
    }

    public Optional<CatalogResponses.Detail> detail(UUID exerciseId) {
        return exercises.findById(exerciseId).filter(StandardExercise::isPublished).map(exercise -> {
            var exerciseAliases = aliases.findAllByStandardExerciseIdOrderByNormalizedAlias(exerciseId)
                    .stream().map(ExerciseAlias::getAlias).toList();
            var primary = new ArrayList<CatalogResponses.PrimaryMuscle>();
            var secondary = new ArrayList<CatalogResponses.SecondaryMuscle>();
            for (var row : exercises.muscleRows(exerciseId)) {
                if ("PRIMARY".equals(row.getRole())) {
                    primary.add(new CatalogResponses.PrimaryMuscle(row.getMuscleId(), row.getGroupCode(),
                            row.getMuscleName(), row.getPrimaryOrder()));
                } else {
                    secondary.add(new CatalogResponses.SecondaryMuscle(row.getMuscleId(), row.getGroupCode(), row.getMuscleName()));
                }
            }
            String instructions = exercise.getInstructionsKo();
            List<String> steps = instructions == null ? List.of()
                    : instructions.lines().map(String::strip).filter(step -> !step.isEmpty()).toList();
            boolean selectable = exercise.isSelectableForSetsReps()
                    || exercise.getRecordMethod() == StandardExercise.RecordMethod.CARDIO && cardio.selectable(exerciseId);
            return new CatalogResponses.Detail(exerciseId, exercise.getName(), exerciseAliases, exercise.getExerciseType(),
                    exercise.getRecordMethod(), exercise.getEquipmentDescription(), exercise.getJointType(),
                    List.copyOf(primary), List.copyOf(secondary), exercise.getPplSplit(), exercise.getFrontBackSplit(),
                    exercise.getReviewedRegionCode(), primary.isEmpty() ? null : primary.getFirst().id(), steps, selectable, exercise.getLoadSemantics());
        });
    }

    public record Classification(StandardExercise.FrontBackSplit frontBackSplit, StandardExercise.PplSplit pplSplit,
                                 Muscle.Group reviewedRegionCode, UUID firstPrimaryMuscleId,
                                 List<CatalogResponses.MuscleItem> muscles) { }

    public Map<UUID, Classification> classifications(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var targets = musclesByExercise(exercises.muscleRows(ids));
        var result = new HashMap<UUID, Classification>();
        for (var exercise : exercises.findAllById(ids)) {
            var reviewed = exercise.isMuscleTargetsReviewed()
                    ? List.copyOf(targets.getOrDefault(exercise.getId(), List.of())) : List.<CatalogResponses.MuscleItem>of();
            boolean splitsReviewed = exercise.isSplitsReviewed();
            result.put(exercise.getId(), new Classification(splitsReviewed ? exercise.getFrontBackSplit() : null,
                    splitsReviewed ? exercise.getPplSplit() : null, exercise.getReviewedRegionCode(), exercise.hasReviewedFirstPrimary() ? firstPrimary(reviewed) : null, reviewed));
        }
        return result;
    }

    public List<CatalogResponses.MuscleDefinition> muscleDirectory() {
        return muscles.findAll().stream().filter(Muscle::isActive)
                .sorted(Comparator.comparing(Muscle::getGroup)
                        .thenComparing(Muscle::getDisplayOrder, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(muscle -> muscle.getId().toString()))
                .map(muscle -> new CatalogResponses.MuscleDefinition(muscle.getId(), muscle.getGroup(), muscle.getName(), muscle.getRecommendationBasis(), muscle.getRecommendationSource(), muscle.growthGuide())).toList();
    }

    private static UUID firstPrimary(List<CatalogResponses.MuscleItem> targets) {
        return targets.stream().filter(target -> "PRIMARY".equals(target.role())).map(CatalogResponses.MuscleItem::id)
                .findFirst().orElse(null);
    }

    private Map<UUID, List<CatalogResponses.MuscleItem>> musclesByExercise() {
        return musclesByExercise(exercises.muscleRows());
    }

    private static Map<UUID, List<CatalogResponses.MuscleItem>> musclesByExercise(List<StandardExerciseRepository.MuscleRow> rows) {
        var muscles = new HashMap<UUID, List<CatalogResponses.MuscleItem>>();
        for (var row : rows) {
            muscles.computeIfAbsent(row.getExerciseId(), ignored -> new ArrayList<>())
                    .add(new CatalogResponses.MuscleItem(row.getMuscleId(), row.getGroupCode(), row.getMuscleName(), row.getRole()));
        }
        return muscles;
    }

    private Map<UUID, List<String>> aliasesByExercise() {
        var byExercise = new HashMap<UUID, List<String>>();
        for (var alias : aliases.findAllForActiveExercises()) {
            byExercise.computeIfAbsent(alias.getStandardExerciseId(), ignored -> new ArrayList<>()).add(alias.getAlias());
        }
        return byExercise;
    }

    public CatalogResponses.Manufacturers manufacturers() {
        return new CatalogResponses.Manufacturers(manufacturers.findAllByActiveTrueOrderByIdAsc().stream()
                .map(value -> new CatalogResponses.ManufacturerItem(value.getId(), value.getName(), value.getOriginRegion(), value.getEnglishName())).toList());
    }
}
