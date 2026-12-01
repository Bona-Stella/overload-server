package com.overload.testfixture;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
class ApprovedCatalogNormalizationIntegrationTests {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test void normalizedSeedUsesOneShoulderExerciseAndIndependentEquipmentInBothRoutinePlacements() throws Exception {
        try(var environment=V22BrowserEnvironment.start(UUID.randomUUID(), false, (source, db, origin, sender) -> {
            var catalog = JSON.readTree(Path.of("docs/dev-data/overload-31-catalog/catalog.json").toFile()).get("exercises");
            var weights = catalog.valueStream().filter(row -> "WEIGHT".equals(row.get("type").asString())).toList();
            var shoulder = weights.stream().filter(row -> "push_machine_shoulder_press".equals(row.get("key").asString())).findFirst().orElseThrow();
            var otherWeights = weights.stream().filter(row -> row != shoulder).toList();
            var treadmill = catalog.valueStream().filter(row -> "TREADMILL".equals(row.path("cardioKind").asString(""))).findFirst().orElseThrow();
            var regions = JSON.createObjectNode();
            // Synthetic review data supplies explicit classification without a private handoff or account.
            var groups = Map.ofEntries(Map.entry("광배근", "BACK"), Map.entry("능형근", "BACK"),
                    Map.entry("후면삼각근", "SHOULDERS"), Map.entry("전면삼각근", "SHOULDERS"), Map.entry("측면삼각근", "SHOULDERS"),
                    Map.entry("이두근", "ARMS"), Map.entry("상완근", "ARMS"), Map.entry("삼두근", "ARMS"), Map.entry("굴곡근군", "ARMS"),
                    Map.entry("대흉근 상부", "CHEST"), Map.entry("대흉근 중부", "CHEST"), Map.entry("복직근", "CORE"),
                    Map.entry("대퇴사두근", "LEGS"), Map.entry("햄스트링", "LEGS"), Map.entry("비복근", "LEGS"), Map.entry("대둔근", "LEGS"));
            weights.forEach(row -> regions.put(row.get("key").asString(), groups.get(row.get("primary").get(0).asString())));
            var input = JSON.createObjectNode().put("formatVersion", 1).put("targetAccount", "catalog-seed@example.invalid")
                    .put("timeZone", "Asia/Seoul");
            var routines = input.putArray("routines");
            var days = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT");
            var durations = List.of(2100, 1200, 2100, 1200);
            int nextWeight = 0;
            for (int day = 0; day < days.size(); day++) {
                var routine = routines.addObject().put("day", days.get(day)).put("name", "Catalog test " + days.get(day));
                var placements = routine.putArray("weightPlacements");
                for (int i = 0; i < (day < 3 ? 6 : 5); i++) {
                    boolean shoulderPlacement = i == 0 && (day == 0 || day == 3);
                    JsonNode exercise = shoulderPlacement ? shoulder : otherWeights.get(nextWeight++ % otherWeights.size());
                    var placement = placements.addObject().put("exerciseKey", exercise.get("key").asString())
                            .put("standardExerciseIdCandidate", exercise.get("id").asString())
                            .put("loadType", day == 3 && shoulderPlacement ? "STACK" : "PLATE")
                            .put("setCount", 3).put("minReps", 6).put("maxReps", 10).put("initialWeightKg", "25");
                    if (shoulderPlacement) placement.put("manufacturer", day == 0 ? "Arsenal Strength" : "Hammer Strength");
                    else placement.putNull("manufacturer");
                }
                var cardio = routine.putArray("cardioPlacements");
                if (day < durations.size()) cardio.addObject().put("exerciseKey", treadmill.get("key").asString())
                        .put("standardExerciseIdCandidate", treadmill.get("id").asString())
                        .put("activityId", CatalogFixtures.TREADMILL.toString()).put("kind", "TREADMILL")
                        .put("name", treadmill.get("name").asString()).put("targetSeconds", durations.get(day))
                        .putNull("targetDistanceKm").putNull("intensity").putNull("inclinePercent").putNull("resistance");
            }
            return ApprovedCatalogReviewSeed.apply(source, db, origin, sender, input, regions.toString());
        })) {
            var jdbc=environment.context().getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM standard_exercise",Integer.class)).isEqualTo(30);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM standard_exercise WHERE name='머신 숄더 프레스'",Integer.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM (SELECT name FROM standard_exercise GROUP BY name HAVING count(*)>1) duplicates",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_weight_placements",Integer.class)).isEqualTo(33);
            assertThat(jdbc.queryForList("SELECT DISTINCT m.name FROM routine_weight_placements p JOIN standard_exercise e ON e.id=p.standard_exercise_id JOIN manufacturer m ON m.id=p.manufacturer_id WHERE e.name='머신 숄더 프레스' ORDER BY m.name",String.class))
                    .containsExactly("Arsenal Strength","Hammer Strength");
            assertThat(jdbc.queryForList("SELECT DISTINCT p.load_type FROM routine_weight_placements p JOIN standard_exercise e ON e.id=p.standard_exercise_id WHERE e.name='머신 숄더 프레스' ORDER BY p.load_type",String.class))
                    .containsExactly("PLATE","STACK");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_muscle m JOIN standard_exercise e ON e.id=m.standard_exercise_id WHERE e.name='머신 숄더 프레스' AND m.role='PRIMARY'",Integer.class)).isOne();
        }
    }
}
