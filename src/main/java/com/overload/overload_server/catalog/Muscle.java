package com.overload.overload_server.catalog;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "muscle")
public class Muscle {
    public enum Group { CHEST, BACK, SHOULDERS, ARMS, LEGS, CORE }

    @Id @Column(nullable = false, updatable = false) private UUID id;
    @Enumerated(EnumType.STRING) @Column(name = "group_code", nullable = false, columnDefinition = "text") private Group group;
    @Column(nullable = false, columnDefinition = "text") private String name;
    @Column(name = "is_active", nullable = false) private boolean active;

    @Enumerated(EnumType.STRING) @Column(name = "default_ppl_split", columnDefinition = "text")
    private StandardExercise.PplSplit defaultPplSplit;
    @Enumerated(EnumType.STRING) @Column(name = "default_front_back_split", columnDefinition = "text")
    private StandardExercise.FrontBackSplit defaultFrontBackSplit;

    public enum RecommendationBasis { SOURCE, PRODUCT, EXCLUDED, MISSING }

    @Column(name = "display_order") private Short displayOrder;
    @Enumerated(EnumType.STRING) @Column(name = "recommendation_basis", columnDefinition = "text", nullable = false)
    private RecommendationBasis recommendationBasis = RecommendationBasis.MISSING;

    @Column(name = "baseline_min") private Short baselineMin;
    @Column(name = "baseline_max") private Short baselineMax;
    @Column(name = "focus_min") private Short focusMin;
    @Column(name = "focus_max") private Short focusMax;
    @Column(name = "guide_grade", columnDefinition = "text") private String guideGrade;
    @Column(name = "guide_source", columnDefinition = "text") private String guideSource;

    public record Range(short min, short max) { }
    public record GrowthGuide(Range baseline, Range focus, String grade) { }

    public GrowthGuide growthGuide() {
        return baselineMin == null ? null : new GrowthGuide(new Range(baselineMin, baselineMax),
                new Range(focusMin, focusMax), guideGrade);
    }

    public Short getDisplayOrder() { return displayOrder; }
    public RecommendationBasis getRecommendationBasis() { return recommendationBasis; }
    public String getRecommendationSource() { return guideSource; }

    protected Muscle() { }

    public void updateDefaultSplits(StandardExercise.PplSplit pplSplit, StandardExercise.FrontBackSplit frontBackSplit) {
        this.defaultPplSplit = pplSplit;
        this.defaultFrontBackSplit = frontBackSplit;
    }

    public StandardExercise.PplSplit getDefaultPplSplit() { return defaultPplSplit; }
    public StandardExercise.FrontBackSplit getDefaultFrontBackSplit() { return defaultFrontBackSplit; }

    public static Muscle create(UUID id, Group group, String name, boolean active) {
        var value = new Muscle();
        value.id = id; value.group = group; value.name = name; value.active = active;
        return value;
    }

    public UUID getId() { return id; }
    public Group getGroup() { return group; }
    public String getName() { return name; }
    public boolean isActive() { return active; }
}
