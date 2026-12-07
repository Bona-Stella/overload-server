package com.overload.overload_server.catalog;

import java.util.*;

public final class CatalogResponses {
    private CatalogResponses() { }
    public record SearchData(int schemaVersion, List<Exercise> exercises) { }
    public record MuscleItem(UUID id,String groupCode,String name,String role) { }
    public record MuscleDefinition(UUID id, Muscle.Group groupCode, String name, Muscle.RecommendationBasis recommendationBasis,
                                   String recommendationSource, Muscle.GrowthGuide growthGuide) { }
    public record Exercise(UUID id, String name, List<String> aliases, List<MuscleItem> muscles,
                           StandardExercise.PplSplit pplSplit, StandardExercise.FrontBackSplit frontBackSplit,
                           Muscle.Group reviewedRegionCode, UUID firstPrimaryMuscleId, StandardExercise.LoadSemantics loadSemantics) { }
    public record Catalog(List<CatalogItem> exercises) { }
    public record CatalogItem(UUID id, String name, List<String> aliases, List<MuscleItem> muscles,
                              StandardExercise.ExerciseType exerciseType, StandardExercise.RecordMethod recordMethod,
                              String instructionsKo, String equipmentDescription,
                              StandardExercise.PplSplit pplSplit, StandardExercise.FrontBackSplit frontBackSplit,
                              Muscle.Group reviewedRegionCode, UUID firstPrimaryMuscleId, StandardExercise.LoadSemantics loadSemantics,
                              String cardioKind) { }
    public record Detail(UUID id, String name, List<String> aliases, StandardExercise.ExerciseType exerciseType,
                         StandardExercise.RecordMethod recordMethod, String equipmentDescription,
                         StandardExercise.JointType jointType, List<PrimaryMuscle> primaryMuscles,
                         List<SecondaryMuscle> secondaryMuscles, StandardExercise.PplSplit pplSplit,
                         StandardExercise.FrontBackSplit frontBackSplit, Muscle.Group reviewedRegionCode,
                         UUID firstPrimaryMuscleId, List<String> instructionSteps,
                         boolean selectableForRoutine, StandardExercise.LoadSemantics loadSemantics) { }
    public record PrimaryMuscle(UUID id, String groupCode, String name, int primaryOrder) { }
    public record SecondaryMuscle(UUID id, String groupCode, String name) { }
    public record CardioChoices(List<StandardCardioCatalog.Choice> activities) { }
    public record Manufacturers(List<ManufacturerItem> manufacturers) { }
    public record ManufacturerItem(UUID id, String name, String originRegion, String englishName) { }
}
