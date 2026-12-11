package com.overload.testfixture;

import com.overload.overload_server.auth.email.EmailOtpService;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;
import com.overload.overload_server.workoutsession.WorkoutTiming.Interval;
import com.overload.overload_server.workoutsession.WorkoutTiming.Phase;
import com.overload.overload_server.workoutsession.WorkoutTiming.Timeline;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.ArrayNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.*;
import java.util.*;

import static com.overload.testfixture.CommonReviewEnvironment.EMAIL;
import static com.overload.overload_server.workoutsession.WorkoutTiming.Phase.*;

/** Synthetic scenario definitions. The public API owns routine, session and assessment writes. */
final class CommonReviewScenarios {
    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> SCENARIOS = List.of("routines", "assessment", "cardio", "timing", "timing-feedback", "classification", "classification-complete", "taxonomy", "achievement", "recent-performance", "closed-records", "activity-statistics", "overview", "equipment-memos", "rest-alerts");
    private static final String ROUTINES = "/api/v1/routines";
    private static final String SESSIONS = "/api/v1/workout-sessions";
    private static final String TREADMILL = "러닝머신";
    private static final String BIKE = "실내 자전거";
    private static final String OUTDOOR = "야외 러닝";
    private static final String STAIRS = "계단 오르기";
    private static final String OTHER = "제자리 걷기";
    private static final UUID BENCH = id("catalog/bench"), PULLUP = id("catalog/pullup"), ROW = id("catalog/row");
    private static final UUID PLATE_MAKER = id("catalog/plate"), STACK_MAKER = id("catalog/stack");
    private static final UUID BIKE_ACTIVITY = UUID.fromString("ca000000-0000-4000-8000-000000000007");

    private final JdbcTemplate jdbc;
    private final HomeReviewEnvironment.ReviewClock clock;
    private final MockMvc mvc;
    private final LocalDate date;
    private final String generation;

    static List<String> select(String input) {
        if ("none".equals(input)) return List.of();
        if ("all".equals(input)) return SCENARIOS;
        var names = List.of(input.split(",", -1));
        if (!SCENARIOS.containsAll(names) || Set.copyOf(names).size() != names.size())
            throw new IllegalArgumentException("Select all or a comma-separated list of " + String.join(",", SCENARIOS));
        return SCENARIOS.stream().filter(names::contains).toList();
    }

    static List<String> pending(Path directory, List<String> selected) {
        return selected.stream().filter(name -> !Files.exists(directory.resolve("seed-" + name))).toList();
    }

    static void apply(JdbcTemplate jdbc, HomeReviewEnvironment.ReviewClock clock, EmailOtpService otp,
                      EmailOtpFixtures.FakeSender sender, WebApplicationContext app, Path directory,
                      LocalDate date, List<String> pending) throws Exception {
        if (pending.isEmpty()) return;
        var protection = app.getBean(com.overload.overload_server.auth.email.EmailProtection.class);
        UUID user = sampleUser(jdbc, clock, otp, sender, date, protection.lookup(EMAIL));
        // Only the fixture thread uses this principal. Browser login still goes through the normal filters and OTP.
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SessionPrincipal(user), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            var seed = new CommonReviewScenarios(jdbc, clock, app, date);
            var otherActive = jdbc.queryForList("SELECT id FROM workout_sessions WHERE status='ACTIVE'", UUID.class).stream()
                    .anyMatch(active -> !seed.ownsSampleWorkout(active));
            if (otherActive) throw new IllegalStateException("Finish the existing workout before adding review scenarios");
            for (String scenario : pending) {
                clock.at(date.minusDays(14), 9);
                switch (scenario) {
                    case "routines" -> seed.routines();
                    case "assessment" -> seed.assessment();
                    case "cardio" -> seed.cardio();
                    case "timing" -> seed.timing();
                    case "timing-feedback" -> seed.timingFeedback();
                    case "classification", "classification-complete" -> new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class))
                            .executeWithoutResult(status -> {
                                try { seed.classification(scenario.equals("classification-complete")); }
                                catch (Exception failure) { throw new IllegalStateException("Could not add classification review data", failure); }
                            });
                    case "taxonomy" -> seed.taxonomy();
                    case "achievement" -> seed.achievement();
                    case "recent-performance" -> seed.recentPerformance();
                    case "closed-records" -> seed.closedRecords();
                    case "activity-statistics" -> seed.activityStatistics();
                    case "overview" -> seed.overview();
                    case "equipment-memos" -> seed.equipmentMemos();
                    case "rest-alerts" -> seed.restAlerts();
                    default -> throw new IllegalArgumentException("Unknown review scenario");
                }
                Files.writeString(directory.resolve("seed-" + scenario), "", StandardOpenOption.CREATE_NEW);
                System.out.println("COMMON_REVIEW_SEEDED " + scenario);
            }
        } finally { SecurityContextHolder.clearContext(); }
    }

    private static UUID sampleUser(JdbcTemplate jdbc, HomeReviewEnvironment.ReviewClock clock, EmailOtpService otp,
                                   EmailOtpFixtures.FakeSender sender, LocalDate date, String lookup) {
        var existing = jdbc.queryForList("SELECT user_id FROM auth_identities WHERE provider='email' AND issuer='overload:email' AND subject=?",
                UUID.class, lookup);
        if (jdbc.queryForObject("SELECT count(*) FROM users", Integer.class) != existing.size()) {
            throw new IllegalStateException("Refused seed: only the synthetic review account can be present");
        }
        if (!existing.isEmpty()) return existing.getFirst();
        var lastIssue = jdbc.queryForObject("SELECT max(issued_at) FROM email_otp_challenges WHERE purpose='LOGIN' AND email_key=?", OffsetDateTime.class, lookup);
        if (lastIssue != null) clock.at(lastIssue.toInstant().plusSeconds(3600));
        if (!clock.instant().isBefore(date.minusDays(14).atTime(9, 0).atZone(ZONE).toInstant())) {
            throw new IllegalStateException("Synthetic account provisioning window exhausted");
        }
        String nonce = UUID.randomUUID().toString();
        UUID challenge = otp.request(EMAIL, "127.0.0.1", nonce);
        var message = Objects.requireNonNull(sender.messages.remove(challenge), "Synthetic OTP required");
        return otp.verify(EMAIL, challenge, message.code(), "127.0.0.1", nonce).id();
    }

    private CommonReviewScenarios(JdbcTemplate jdbc, HomeReviewEnvironment.ReviewClock clock, WebApplicationContext app,
                                  LocalDate date) throws Exception {
        this.jdbc = jdbc;
        this.clock = clock;
        this.mvc = MockMvcBuilders.webAppContextSetup(app).build();
        this.date = date;
        generation = get("/api/v1/workout-settings").get("dataGeneration").asString();
    }

    private void routines() throws Exception {
        classifiedReviewExercises();
        CatalogFixtures.manufacturer(jdbc, PLATE_MAKER, "검수 플레이트 장비");
        CatalogFixtures.manufacturer(jdbc, STACK_MAKER, "검수 스택 장비");
        var plate = weight("mixed/bench", BENCH, PLATE_MAKER, "PLATE", "60", 3);
        var pullup = weight("mixed/pullup", PULLUP, null, "BODYWEIGHT", "0", 2);
        var stack = weight("mixed/row", ROW, STACK_MAKER, "STACK", "35", 2);
        var mixed = routine("mixed", "전신 · 웨이트, 맨몸, 러닝머신", List.of(plate, pullup, stack),
                List.of(placement("mixed/treadmill", cardioPlan(TREADMILL))));
        var reorder = routine("reorder", "루틴 배치 삭제·복원·재정렬",
                List.of(weight("reorder/plate", ROW, PLATE_MAKER, "PLATE", "40", 3),
                        weight("reorder/stack", ROW, STACK_MAKER, "STACK", "35", 3),
                        weight("reorder/dumbbell", ROW, null, "DUMBBELL", "20", 2)), List.of());
        var detail = get(ROUTINES + "/" + reorder);
        if ("0".equals(detail.get("version").asString())) {
            var weights = detail.get("weightPlacements");
            detail = changeRoutine(detail, List.of(retain(weights.get(0), "EXISTING")), List.of());
        }
        if ("1".equals(detail.get("version").asString())) {
            var removed = get(ROUTINES + "/" + reorder + "/removed-placements").get("weightPlacements");
            var restored = removed.valueStream().filter(item -> key("placement/reorder/stack").toString().equals(item.get("id").asString()))
                    .findFirst().orElseThrow(() -> new IllegalStateException("Expected the removed stack placement"));
            changeRoutine(detail, List.of(retain(restored, "RESTORE"), retain(detail.get("weightPlacements").get(0), "EXISTING")), List.of());
        }
        routine("delete-routine", "삭제 연습용 단일 루틴", List.of(weight("delete-routine/bench", BENCH, null, null, "50", 2)), List.of());
        var schedule = get("/api/v1/weekly-schedule");
        if ("0".equals(schedule.get("stateVersion").asString())) {
            call("PUT", "/api/v1/weekly-schedule/presets/" + schedule.get("activePresetId").asString() + "/assignments",
                    Map.of("dataGeneration", generation, "expectedStateVersion", "0", "expectedPresetVersion", "0", "timeZone", ZONE.toString(),
                            "assignments", List.of(Map.of("dayOfWeek", 1, "routineId", mixed),
                                    Map.of("dayOfWeek", 3, "routineId", reorder), Map.of("dayOfWeek", 5, "routineId", mixed))), 200);
        }
        finish("mixed-history", mixed, date.minusDays(4), List.of(10, 9, 8), false);
    }

    private void restAlerts() throws Exception {
        classifiedReviewExercises();
        routine("rest-alerts", "휴식 알림 검수 · 4구간", List.of(
                weight("rest-alerts/1-5", BENCH, null, "PLATE", "40", 3).put("minReps", 3).put("maxReps", 5),
                weight("rest-alerts/6-10", ROW, null, "STACK", "30", 3),
                weight("rest-alerts/11-12", BENCH, null, "DUMBBELL", "15", 3).put("minReps", 11).put("maxReps", 12),
                weight("rest-alerts/13-plus", PULLUP, null, "BODYWEIGHT", "0", 3).put("minReps", 13).put("maxReps", 15)), List.of());
    }

    private void equipmentMemos() throws Exception {
        classifiedReviewExercises();
        CatalogFixtures.manufacturer(jdbc, PLATE_MAKER, "검수 플레이트 장비");
        CatalogFixtures.manufacturer(jdbc, STACK_MAKER, "검수 스택 장비");
        routine("equipment-memos", "기구 세팅 메모 검수 · 시티드 로우",
                List.of(weight("equipment-memos/first-stack", ROW, STACK_MAKER, "STACK", "35", 2),
                        weight("equipment-memos/second-stack", ROW, PLATE_MAKER, "STACK", "35", 2),
                        weight("equipment-memos/first-plate", ROW, STACK_MAKER, "PLATE", "40", 2)), List.of());
        seedEquipmentMemo(STACK_MAKER, "STACK", "의자 높이 3\n그립 눈금 2");
        seedEquipmentMemo(PLATE_MAKER, "STACK", "의자 높이 5\n발판 눈금 1");
        seedEquipmentMemo(STACK_MAKER, "PLATE", "가슴 패드 2\n그립 눈금 4");
    }

    private void seedEquipmentMemo(UUID manufacturer, String load, String text) throws Exception {
        String path = "/api/v1/exercise-combination-memos/" + ROW + "?manufacturerId=" + manufacturer + "&loadType=" + load;
        if ("0".equals(get(path).get("version").asString())) {
            call("PUT", path, Map.of("dataGeneration", generation, "writerId", key("equipment-memos/writer"),
                    "writerRevision", "1", "text", text), 200);
        }
    }

    private void assessment() throws Exception {
        classifiedReviewExercises();
        CatalogFixtures.manufacturer(jdbc, PLATE_MAKER, "검수 플레이트 장비");
        var routine = routine("assessment", "공식 평가 · Benchmark · 중량 승인",
                List.of(weight("assessment/bench", BENCH, PLATE_MAKER, "PLATE", "60", 3)), List.of());
        finish("benchmark-first", routine, date.minusDays(6), List.of(10, 10, 10), false);
        finish("benchmark-best", routine, date.minusDays(5), List.of(15, 8, 8), false);
        var compared = finish("benchmark-compared", routine, date.minusDays(3), List.of(8, 8, 8), false);
        if (!key("benchmark-best").toString().equals(compared.get("completionAssessment").at("/exercises/0/benchmarkEvidence/sessionId").asString()))
            throw new IllegalStateException("Expected the official Benchmark to use the highest first-three sum");
        var approval = finish("approval", routine, date.minusDays(2), List.of(8, 9, 10), true);
        if (!"62.5".equals(approval.get("completionAssessment").at("/exercises/0/comparisonContext/approvedWeightKg").asString()))
            throw new IllegalStateException("Review weight approval was not applied");
        String comparisonPath = SESSIONS + "/" + key("benchmark-compared");
        if (get(comparisonPath + "/record-change-events").get("events").isEmpty()) {
            clock.at(date.minusDays(2), 20);
            call("PATCH", comparisonPath + "/records", Map.of("dataGeneration", generation, "expectedVersion", compared.get("version").asString(),
                    "setCorrections", List.of(Map.of("id", key("benchmark-compared/set/0"), "weightKg", "60", "reps", 9)),
                    "cardioCorrections", List.of(), "deletedPerformedSetIds", List.of(), "deletedCardioResultIds", List.of()), 200);
            if (!compared.get("completionAssessment").equals(get(comparisonPath).get("completionAssessment")))
                throw new IllegalStateException("A review correction changed the original official assessment");
        }
    }

    private void recentPerformance() throws Exception {
        classifiedReviewExercises();
        UUID maker = id("catalog/recent-performance-maker");
        CatalogFixtures.manufacturer(jdbc, maker, "최근 수행 검수 장비");
        UUID unused = id("catalog/recent-performance-unused");
        CatalogFixtures.reviewedExercise(jdbc, unused, "검수 케이블 풀오버");
        addClassification(unused, "BACK", "PULL", "BACK", List.of(5), List.of(20));
        UUID routine = routine("recent-performance", "최근 수행 검수 · 시티드 로우",
                List.of(weight("recent-performance/plate", ROW, maker, "PLATE", "42.5", 3),
                        weight("recent-performance/stack", ROW, maker, "STACK", "32.5", 3)), List.of());
        String sample = "recent-performance/history";
        var previous = finish(sample, routine, date.minusDays(1), List.of(11,8,6), false);
        String path = SESSIONS + "/" + key(sample);
        if (get(path + "/record-change-events").get("events").isEmpty()) {
            clock.at(date.minusDays(1), 20);
            call("PATCH", path + "/records", Map.of("dataGeneration", generation, "expectedVersion", previous.get("version").asString(),
                    "setCorrections", List.of(Map.of("id",key(sample + "/set/0"),"weightKg","65","reps",11),
                            Map.of("id",key(sample + "/set/2"),"weightKg","37.125001","reps",6)),
                    "cardioCorrections",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of()), 200);
        }
        var detail = get(ROUTINES + "/" + routine);
        var weights = detail.get("weightPlacements").valueStream().map(item -> retain(item,"EXISTING")).toList();
        if (weights.getFirst().get("setCount").asInt() == 3) {
            weights.getFirst().put("setCount",5);
            changeRoutine(detail, weights, List.of());
        }
        routine("recent-performance/unused", "최근 수행 검수 · 무기록",
                List.of(weight("recent-performance/unused", unused, null, null, "0", 3)), List.of());
    }

    private void cardio() throws Exception {
        var plans = List.of(cardioPlan(TREADMILL), cardioPlan(BIKE), cardioPlan(OUTDOOR));
        for (var plan : plans) {
            String name = plan.get("name").asString();
            routine("cardio/" + name, "유산소 · " + name, List.of(), List.of(placement("cardio/" + name, plan)));
        }
        var routine = routine("cardio-batch", "유산소 · 직접 거리, 계산 거리, 미측정", List.of(),
                plans.stream().map(plan -> placement("cardio-batch/" + plan.get("name").asString(), plan)).toList());
        var timeOnly = routine("cardio-time-only", "유산소 · 계단 및 기타 시간 기록", List.of(),
                List.of(placement("cardio-time-only/stairs", cardioPlan(STAIRS)),
                        placement("cardio-time-only/other", cardioPlan(OTHER))));
        finish("cardio-time-only", timeOnly, date.minusDays(3), List.of(), false);
        var record = finish("cardio-correction", routine, date.minusDays(2), List.of(), false);
        var removable = finish("cardio-delete", routine, date.minusDays(1), List.of(), false);
        var deleted = finish("cardio-tombstone", routine, date.minusDays(1), List.of(), false, 19);
        String recordPath = SESSIONS + "/" + key("cardio-correction");
        if (get(recordPath + "/record-change-events").get("events").isEmpty()) {
            clock.at(date.minusDays(1), 20);
            call("PATCH", recordPath + "/records", Map.of("dataGeneration", generation, "expectedVersion", record.get("version").asString(),
                    "setCorrections", List.of(), "cardioCorrections", List.of(Map.of("id", key("cardio-correction/cardio/0"),
                            "activeMs", 660_000, "corrected", true, "averageBpm", 143,
                            "measurement", Map.of("actualInclinePercent", "2.812345"))),
                    "deletedPerformedSetIds", List.of(), "deletedCardioResultIds", List.of()), 200);
        }
        // Leave a visible sample for the user to delete, and a separate persisted deletion event.
        if (deleted.get("deletedAt").isNull()) {
            clock.at(date.minusDays(1), 21);
            call("DELETE", SESSIONS + "/" + key("cardio-tombstone"), Map.of("dataGeneration", generation,
                    "expectedVersion", deleted.get("version").asString()), 200);
        }
        if (!removable.get("deletedAt").isNull()) return;
        String removablePath = SESSIONS + "/" + key("cardio-delete");
        if (get(removablePath + "/record-change-events").get("events").isEmpty()) {
            clock.at(date.minusDays(1), 22);
            call("PATCH", removablePath + "/records", Map.of("dataGeneration", generation, "expectedVersion", removable.get("version").asString(),
                    "setCorrections", List.of(), "cardioCorrections", List.of(), "deletedPerformedSetIds", List.of(),
                    "deletedCardioResultIds", List.of(key("cardio-delete/cardio/2"))), 200);
        }
    }

    private void timing() throws Exception {
        classifiedReviewExercises();
        CatalogFixtures.manufacturer(jdbc, PLATE_MAKER, "검수 플레이트 장비");
        var routine = routine("timing", "시간 검수 · 웨이트, 맨몸, 러닝머신",
                List.of(weight("timing/bench", BENCH, PLATE_MAKER, "PLATE", "60", 2),
                        weight("timing/pullup", PULLUP, null, "BODYWEIGHT", "0", 1)),
                List.of(placement("timing/treadmill", cardioPlan(TREADMILL))));
        var result = finish("timing-history", routine, date.minusDays(1), List.of(8, 8), false, 17, true);
        if (!"1230000".equals(result.at("/timing/officialWorkoutMs").asString()))
            throw new IllegalStateException("Timing review duration did not exclude completion waits");
    }

    private void timingFeedback() throws Exception {
        classifiedReviewExercises();
        CatalogFixtures.manufacturer(jdbc, PLATE_MAKER, "검수 플레이트 장비");
        var routine = routine("timing-feedback", "시간 검수 · 벤치 프레스 3세트",
                List.of(weight("timing-feedback/bench", BENCH, PLATE_MAKER, "PLATE", "60", 3)), List.of());
        var result = finish("timing-feedback-bench", routine, date.minusDays(1), List.of(8, 8, 8), false, 16);
        if (!"180000".equals(result.at("/timing/officialWorkoutMs").asString())
                || !"60000".equals(result.at("/timing/observedWeightMs").asString()))
            throw new IllegalStateException("Missing measured bench review duration");
    }

    private void classification(boolean includeGrowthFixture) throws Exception {
        classifiedReviewExercises();
        UUID mixed = key("routine/mixed");
        boolean hasMixed = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM routines WHERE id=? AND deleted_at IS NULL)", Boolean.class, mixed));
        if (!hasMixed) mixed = routine("classification", "분류 검수 · 혼합 루틴", List.of(
                weight("classification/bench", BENCH, null, "PLATE", "60", 3),
                weight("classification/pullup", PULLUP, null, "BODYWEIGHT", "0", 2),
                weight("classification/row", ROW, null, "STACK", "30", 1)), List.of());

        var schedule = get("/api/v1/weekly-schedule");
        schedule = classificationPreset(schedule, "분류 검수 · 반복 배정",
                List.of(Map.of("dayOfWeek", 1, "routineId", mixed), Map.of("dayOfWeek", 4, "routineId", mixed)));
        schedule = classificationPreset(schedule, "분류 검수 · 빈 편성", List.of());
        if (includeGrowthFixture && schedule.get("presets").size() < 4) {
            UUID routine = mixed;
            classificationPreset(schedule, "근성장 검수 · 권장 초과",
                    java.util.stream.IntStream.of(1, 2, 4, 6)
                            .mapToObj(day -> Map.<String, Object>of("dayOfWeek", day, "routineId", routine)).toList());
        }
    }

    private void achievement() throws Exception {
        classifiedReviewExercises();
        UUID press = id("catalog/achievement/press");
        CatalogFixtures.reviewedExercise(jdbc, press, "검수용 덤벨 프레스");
        addClassification(press, "FRONT", "PUSH", "CHEST", List.of(1), List.of(12));
        var lift = routine("achievement/press", "달성 검수 · 벤치 프레스 4세트",
                List.of(weight("achievement/bench", BENCH, null, null, "60", 4)), List.of());
        var runPlan = cardioPlan(TREADMILL).put("targetSeconds", 1800).put("targetDistanceKm", "5");
        runPlan.putObject("intensity").put("mode", "SPEED").put("value", "14");
        var run = routine("achievement/run", "달성 검수 · 러닝머신 30분 5km", List.of(),
                List.of(placement("achievement/run", runPlan)));
        LocalDate day = date.minusDays(1);
        achievementRecord("achievement/distance-off", run, day, 9, null, 0, 0,
                new CardioValue(1800000L, 1800000L, false, null, null, new CardioMeasurement("9", null, null)), "FULL");
        achievementRecord("achievement/distance-on", run, day, 11, null, 0, 0,
                new CardioValue(1800000L, 1800000L, false, null, 100, new CardioMeasurement("9", "CALCULATED", "0")), "PARTIAL");
        achievementRecord("achievement/no-sum", lift, day, 13, press, 2, 2, null, "PARTIAL");
        achievementRecord("achievement/replacement-full", lift, day, 15, press, 0, 4, null, "FULL");
        var corrected = achievementRecord("achievement/corrected", lift, day, 17, null, 4, 0, null, "FULL");
        String path = SESSIONS + "/" + key("achievement/corrected");
        if (get(path + "/record-change-events").get("events").isEmpty()) {
            clock.at(day, 18);
            var ack = call("PATCH", path + "/records", Map.of("dataGeneration", generation,
                    "expectedVersion", corrected.get("version").asString(), "setCorrections", List.of(),
                    "cardioCorrections", List.of(), "deletedPerformedSetIds", List.of(key("achievement/corrected/original/4")),
                    "deletedCardioResultIds", List.of()), 200);
            expectAchievement(ack, "PARTIAL");
        }
    }

    private void overview() throws Exception {
        var monday = date.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
        var mixed = key("routine/mixed");
        var reorder = key("routine/reorder");
        String overview = "/api/v1/statistics/overview?fromDate=" + monday + "&toDateExclusive=" + monday.plusWeeks(1);
        var days = get(overview).get("plannedDays");
        if (!mixed.toString().equals(days.at("/0/plan/id").asString())
                || !reorder.toString().equals(days.at("/2/plan/id").asString())
                || !mixed.toString().equals(days.at("/4/plan/id").asString())) {
            throw new IllegalStateException("Overview review requires the existing routines scenario and its historical assignments");
        }
        var full = finish("overview/full", mixed, monday, List.of(8, 8, 8), false, 7);
        if (!"FULL".equals(full.at("/achievement/displayStatus").asString())) {
            clock.at(monday, 8);
            String path = SESSIONS + "/" + key("overview/full");
            var corrected = call("PATCH", path + "/records", Map.of("dataGeneration", generation,
                    "expectedVersion", full.get("version").asString(), "setCorrections", List.of(),
                    "cardioCorrections", List.of(Map.of("id", key("overview/full/cardio/0"), "distanceKm", "1.6",
                            "measurement", Map.of("distanceSource", "MANUAL"))),
                    "deletedPerformedSetIds", List.of(), "deletedCardioResultIds", List.of()), 200);
            expectAchievement(corrected, "FULL");
        }
        achievementRecord("overview/partial", reorder, monday.plusDays(2), 7, null, 3, 0, null, "PARTIAL");
        achievementRecord("overview/same-day-below", reorder, monday.plusDays(2), 9, null, 1, 0, null, "BELOW");
        achievementRecord("overview/below", mixed, monday.plusDays(4), 7, null, 1, 0, null, "BELOW");
        var confirmed = get(overview).get("plannedDays");
        if (!"FULL".equals(confirmed.at("/0/achievement/displayStatus").asString())
                || !"REST".equals(confirmed.at("/1/achievement/displayStatus").asString())
                || !"PARTIAL".equals(confirmed.at("/2/achievement/displayStatus").asString())
                || !"BELOW".equals(confirmed.at("/4/achievement/displayStatus").asString())) {
            throw new IllegalStateException("Expected scheduled Overview review achievements");
        }
    }

    private JsonNode achievementRecord(String sample, UUID routine, LocalDate day, int hour, UUID replacement,
                                      int originalSets, int replacementSets, CardioValue cardio, String expected) throws Exception {
        UUID session = key(sample), device = key("seed-device");
        String path = SESSIONS + "/" + session;
        clock.at(day, hour);
        Instant start = clock.instant();
        var existing = jdbc.queryForList("SELECT status FROM workout_sessions WHERE id=?", String.class, session);
        if (!existing.isEmpty() && "FINISHED".equals(existing.getFirst())) return get(path);
        var sessionData = existing.isEmpty() ? call("POST", SESSIONS, Map.of("id", session, "dataGeneration", generation,
                "routineId", routine, "editorDeviceId", device, "startedAt", start.toString(),
                "workoutDate", day.toString(), "startedTimeZone", ZONE.toString()), 201) : get(path);
        var snapshot = (ObjectNode) sessionData.at("/snapshot/state").deepCopy();
        var sets = new ArrayList<SetValue>();
        var results = new ArrayList<Cardio>();
        if (cardio == null) {
            var original = sessionData.at("/initialPlan/weightExercises/0");
            UUID root = UUID.fromString(original.get("sessionExerciseId").asString());
            UUID manufacturer = original.get("manufacturerId").isNull() ? null : UUID.fromString(original.get("manufacturerId").asString());
            String loadType = original.get("loadType").isNull() ? null : original.get("loadType").asString();
            addAchievementSets(sample + "/original", root, originalSets, start, sets, manufacturer, loadType);
            if (replacement != null) {
                UUID added = key(sample + "/replacement");
                ((ArrayNode) snapshot.get("sessionExercises")).addObject().put("id", added.toString())
                        .put("kind", "WEIGHT").put("standardExerciseId", replacement.toString()).put("replacesInitialExerciseId", root.toString());
                var weights = (ArrayNode) snapshot.at("/appliedPlan/weightExercises");
                if (originalSets == 0) weights.removeAll();
                weights.add(JSON.valueToTree(new WeightPlan(added, 4, 6, 10, null, null)));
                snapshot.put("originalCombinationChanged", true);
                addAchievementSets(sample + "/replacement", added, replacementSets, start, sets, null, null);
            }
        } else {
            UUID activity = UUID.fromString(sessionData.at("/initialPlan/cardioActivities/0/sessionActivityId").asString());
            results.add(new Cardio(key(sample + "/cardio"), activity, "COMPLETED", start, start.plusMillis(cardio.timerMs()), cardio));
        }
        recordSeedTiming(start, snapshot, sets, results);
        snapshot.set("performedSets", JSON.valueToTree(sets));
        snapshot.set("cardioResults", JSON.valueToTree(results));
        clock.at(day, hour + 1);
        var ack = call("POST", path + "/finish", Map.of("dataGeneration", generation, "editorDeviceId", device,
                "writerEpoch", "0", "localRevision", "1", "snapshot", snapshot, "endedAt", start.plusSeconds(2700).toString()), 200);
        expectAchievement(ack, expected);
        return get(path);
    }

    private void addAchievementSets(String sample, UUID id, int count, Instant started, List<SetValue> sets,
                                    UUID manufacturer, String loadType) {
        for (int i = 1; i <= count; i++) {
            sets.add(new SetValue(key(sample + "/" + i), id, i, "30", 8, started.plusSeconds(30L * (sets.size() + 1)),
                    new Context("TODAY_ONLY", null), manufacturer, loadType));
        }
    }

    private static void expectAchievement(JsonNode response, String expected) {
        if (!expected.equals(response.at("/achievement/displayStatus").asString()))
            throw new IllegalStateException("Expected achievement " + expected);
    }

    private void taxonomy() throws Exception {
        UUID rotation = id("catalog/shoulder-external-rotation");
        UUID deadBug = id("catalog/dead-bug");
        CatalogFixtures.reviewedExercise(jdbc, rotation, "케이블 어깨 외회전");
        CatalogFixtures.reviewedExercise(jdbc, deadBug, "데드버그");
        addClassification(rotation, "BACK", "PULL", "SHOULDERS", List.of(15), List.of());
        addClassification(deadBug, "FRONT", "LEGS", "CORE", List.of(38), List.of(40));
        jdbc.update("""
                UPDATE standard_exercise SET instructions_ko=CASE WHEN id=? THEN
                    '팔꿈치를 옆구리에 고정하고 아래팔을 바깥으로 회전한다.'
                    ELSE '누운 자세에서 몸통을 고정하고 반대쪽 팔과 다리를 번갈아 뻗는다.' END
                WHERE id IN (?,?) AND instructions_ko IS NULL
                """, rotation, rotation, deadBug);
        routine("taxonomy", "표준 근육 · 어깨와 코어", List.of(
                weight("taxonomy/external-rotation", rotation, null, "STACK", "5", 2),
                weight("taxonomy/dead-bug", deadBug, null, "BODYWEIGHT", "0", 2)), List.of());
    }

    private void classifiedReviewExercises() {
        CatalogFixtures.reviewedExercise(jdbc, BENCH, "벤치 프레스");
        CatalogFixtures.reviewedExercise(jdbc, PULLUP, "풀업");
        CatalogFixtures.reviewedExercise(jdbc, ROW, "시티드 로우");
        addClassification(BENCH, "FRONT", "PUSH", "CHEST", List.of(1, 2), List.of(12, 23));
        addClassification(PULLUP, "BACK", "PULL", "BACK", List.of(5), List.of(20));
        // The synthetic seated row is the upper-back variation used in these fixtures.
        addClassification(ROW, "BACK", "PULL", "BACK", List.of(6), List.of(8));
    }

    private void addClassification(UUID exercise, String frontBack, String ppl, String region,
                                   List<Integer> primary, List<Integer> secondary) {
        jdbc.update("""
                UPDATE standard_exercise SET front_back_split=coalesce(front_back_split, ?),
                    ppl_split=coalesce(ppl_split, ?), reviewed_region_code=?
                WHERE id=? AND splits_reviewed AND reviewed_region_code IS NULL
                """, frontBack, ppl, region, exercise);
        boolean empty = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT NOT EXISTS (SELECT FROM exercise_muscle WHERE standard_exercise_id=?)", Boolean.class, exercise));
        if (!empty) return;
        int position = 1;
        for (var muscle : primary) addTarget(exercise, muscle, "PRIMARY", position++);
        for (var muscle : secondary) addTarget(exercise, muscle, "SECONDARY", null);
    }

    private void addTarget(UUID exercise, int muscle, String role, Integer position) {
        UUID id = UUID.fromString("d3200000-0000-4000-8000-%012d".formatted(muscle));
        jdbc.update("""
                INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """, exercise, id, role, position);
    }

    private JsonNode classificationPreset(JsonNode schedule, String name, List<Map<String, Object>> assignments) throws Exception {
        String root = "/api/v1/weekly-schedule";
        if (schedule.get("presets").valueStream().anyMatch(preset -> name.equals(preset.get("name").asString()))) return schedule;
        var created = call("POST", root + "/presets", Map.of("dataGeneration", generation,
                "expectedStateVersion", schedule.get("stateVersion").asString()), 201);
        var preset = created.get("presets").get(created.get("presets").size() - 1);
        String path = root + "/presets/" + preset.get("id").asString();
        String stateVersion = created.get("stateVersion").asString();
        if (!assignments.isEmpty()) {
            created = call("PUT", path + "/assignments", Map.of(
                    "dataGeneration", generation, "expectedStateVersion", stateVersion,
                    "expectedPresetVersion", preset.get("presetVersion").asString(), "timeZone", ZONE.toString(),
                    "assignments", assignments), 200);
            var presetId = preset.get("id").asString();
            preset = created.get("presets").valueStream().filter(item -> presetId.equals(item.get("id").asString())).findFirst().orElseThrow();
        }
        return call("PUT", path + "/name", Map.of("dataGeneration", generation, "expectedStateVersion", stateVersion,
                "expectedPresetVersion", preset.get("presetVersion").asString(), "name", name), 200);
    }

    private ObjectNode cardioPlan(String name) {
        String kind;
        UUID activity;
        switch (name) {
            case TREADMILL -> { kind = "TREADMILL"; activity = CatalogFixtures.TREADMILL; }
            case BIKE -> { kind = "BIKE"; activity = BIKE_ACTIVITY; }
            case OUTDOOR -> { kind = "OUTDOOR"; activity = CatalogFixtures.OUTDOOR; }
            case STAIRS -> { kind = "STAIRS"; activity = walkingActivity(name, kind); }
            case OTHER -> { kind = "OTHER"; activity = walkingActivity(name, kind); }
            default -> throw new IllegalArgumentException("Unknown cardio activity");
        }
        boolean timeOnly = name.equals(STAIRS) || name.equals(OTHER);
        var plan = JSON.createObjectNode().put("kind", kind).put("name", name).put("targetSeconds", 600)
                .put("targetDistanceKm", timeOnly ? null : "1.5").put("activityId", activity.toString())
                .put("standardExerciseId", CatalogFixtures.reviewedCardio(jdbc, id("catalog/" + kind), name, activity).toString());
        plan.putObject("heartRateBpm").put("min", 120).put("max", 160);
        if (timeOnly) {
            plan.putNull("intensity").putNull("cadence");
        } else {
            plan.putObject("intensity").put("mode", name.equals(OUTDOOR) ? "PACE" : "SPEED")
                    .put("value", name.equals(OUTDOOR) ? "6.916667" : name.equals(BIKE) ? "15" : "9");
            plan.putObject("cadence").put("min", name.equals(BIKE) ? 70 : 155).put("max", name.equals(BIKE) ? 90 : 180);
        }
        plan.put("inclinePercent", name.equals(TREADMILL) ? "2.512345" : null);
        plan.put("resistance", name.equals(BIKE) ? "5" : null);
        return plan;
    }

    private UUID walkingActivity(String name, String kind) {
        UUID activity = id("catalog/activity/" + kind);
        jdbc.update("INSERT INTO cardio_activity_catalog (id,category,name,kind) VALUES (?,'WALKING',?,?) ON CONFLICT (id) DO NOTHING",
                activity, name, kind);
        return activity;
    }

    private void closedRecords() throws Exception {
        classifiedReviewExercises();
        UUID historicalExercise = id("catalog/record-search-weight");
        CatalogFixtures.reviewedExercise(jdbc, historicalExercise, "검수 기록 케이블 크로스");
        addClassification(historicalExercise, "FRONT", "PUSH", "CHEST", List.of(1), List.of());
        UUID plannedExercise = id("catalog/record-search-planned");
        CatalogFixtures.reviewedExercise(jdbc, plannedExercise, "검수 기록 플랜 전용 로우");
        addClassification(plannedExercise, "BACK", "PULL", "BACK", List.of(5), List.of());

        UUID historical = routine("closed-records/historical", "기록 검색 검수 · 지난달 혼합",
                List.of(weight("closed-records/weight", historicalExercise, null, null, "25", 1)),
                List.of(placement("closed-records/treadmill", cardioPlan(TREADMILL))));
        UUID planned = routine("closed-records/planned", "기록 검색 검수 · 계획 전용",
                List.of(weight("closed-records/planned", plannedExercise, null, null, "30", 1)), List.of());

        UUID current = routine("closed-records/current", "기록 검색 검수 · 자정 경계",
                List.of(weight("closed-records/current", BENCH, null, null, "45", 1)),
                List.of(placement("closed-records/current/treadmill", cardioPlan(TREADMILL))));
        LocalDate old = date.withDayOfMonth(1).minusDays(1);
        if (old.isAfter(date.minusDays(10))) old = old.minusMonths(1);
        var past = finish("closed-records/historical", historical, old, List.of(9), false);
        Instant orderAt = Instant.parse(past.get("endedAt").asString());
        int ahead = jdbc.queryForObject("""
                SELECT count(*) FROM workout_sessions
                WHERE user_id=(SELECT user_id FROM routines WHERE id=?) AND data_generation=?::bigint
                  AND deleted_at IS NULL AND status IN ('FINISHED','AUTO_CLOSED') AND coalesce(ended_at,closed_at)>?
                """, Integer.class, historical, generation, java.sql.Timestamp.from(orderAt));
        var archiveStart = date.minusDays(8).atTime(18, 0).atZone(ZONE).toInstant();
        for (int i = 0; ahead < 20 && i < 20; i++) {
            String sample = "closed-records/archive/" + i;
            if (!jdbc.queryForList("SELECT id FROM workout_sessions WHERE id=? AND status='FINISHED'", UUID.class, key(sample)).isEmpty()) continue;
            finish(sample, planned, archiveStart, List.of(), false, false, false);
            ahead++;
        }
        var excluded = date.minusDays(7).atTime(22, 30).atZone(ZONE).toInstant();
        var included = date.minusDays(7).atTime(23, 30).atZone(ZONE).toInstant();
        finish("closed-records/before-window", planned, excluded, List.of(), false, false, false);
        finish("closed-records/after-midnight", current, included, List.of(8), false, false, true);
        finish("closed-records/current", current, date.minusDays(1), List.of(10), false);
    }

    private void activityStatistics() throws Exception {
        UUID bench = id("catalog/statistics-bench");
        UUID pullup = id("catalog/statistics-pullup");
        UUID approval = id("catalog/statistics-approval");
        CatalogFixtures.reviewedExercise(jdbc, bench, "검수 통계 벤치 프레스");
        CatalogFixtures.reviewedExercise(jdbc, pullup, "검수 통계 맨몸 풀업");
        CatalogFixtures.reviewedExercise(jdbc, approval, "검수 통계 승인 로우");
        addClassification(bench, "FRONT", "PUSH", "CHEST", List.of(2), List.of(12,23));
        addClassification(pullup, "BACK", "PULL", "BACK", List.of(5), List.of(20));
        addClassification(approval, "BACK", "PULL", "BACK", List.of(5), List.of(20));
        jdbc.update("INSERT INTO exercise_alias VALUES (?,'통계 플랫 프레스','통계 플랫 프레스') ON CONFLICT DO NOTHING", bench);
        jdbc.update("INSERT INTO exercise_alias VALUES (?,'통계 승인 전용','통계 승인 전용') ON CONFLICT DO NOTHING", approval);
        UUID pressRoutine = routine("activity-statistics/press", "통계 검수 · 벤치 참여 세트",
                List.of(weight("activity-statistics/press", bench, null, "PLATE", "50", 4)), List.of());
        UUID pullRoutine = routine("activity-statistics/pull", "통계 검수 · 맨몸 풀업",
                List.of(weight("activity-statistics/pull", pullup, null, "BODYWEIGHT", "0", 2)), List.of());
        UUID approvalRoutine = routine("activity-statistics/approval", "통계 검수 · 승인 이력만 있음",
                List.of(weight("activity-statistics/approval", approval, null, null, "40", 3)), List.of());
        finish("activity-statistics/press", pressRoutine, date, List.of(8,8,8,8), false, 10);
        finish("activity-statistics/pull", pullRoutine, date.atTime(11,0).atZone(ZONE).toInstant(),
                List.of(8,8), false, false, true, "0");
        clock.at(date, 12);
        var detail = get(ROUTINES + "/" + approvalRoutine);
        var source = detail.get("weightPlacements").get(0);
        if ("40".equals(source.get("approvedWeightKg").asString())) {
            call("PUT", ROUTINES + "/" + approvalRoutine, Map.of("dataGeneration", generation,
                    "expectedVersion", detail.get("version").asString(), "name", detail.get("name").asString(),
                    "weightPlacements", List.of(retain(source, "EXISTING")), "cardioPlacements", List.of(),
                    "weightApprovals", List.of(Map.of("placementId", source.get("id").asString(),
                            "nextApprovedWeightKg", "42.5", "occurredAt", clock.instant().toString()))), 200);
        }
    }

    private JsonNode finish(String sample, UUID routine, LocalDate day, List<Integer> reps, boolean approve) throws Exception {
        return finish(sample, routine, day, reps, approve, 18);
    }

    private JsonNode finish(String sample, UUID routine, LocalDate day, List<Integer> reps, boolean approve, int hour) throws Exception {
        return finish(sample, routine, day, reps, approve, hour, false);
    }

    private JsonNode finish(String sample, UUID routine, LocalDate day, List<Integer> reps, boolean approve, int hour,
                            boolean withTimeline) throws Exception {
        return finish(sample, routine, day.atTime(hour, 0).atZone(ZONE).toInstant(), reps, approve, withTimeline, true);
    }

    private JsonNode finish(String sample, UUID routine, Instant started, List<Integer> reps, boolean approve,
                            boolean withTimeline, boolean perform) throws Exception {
        return finish(sample, routine, started, reps, approve, withTimeline, perform, "5");
    }

    private JsonNode finish(String sample, UUID routine, Instant started, List<Integer> reps, boolean approve,
                            boolean withTimeline, boolean perform, String bodyweightAdditionalKg) throws Exception {
        UUID session = key(sample);
        UUID device = key("seed-device");
        String path = SESSIONS + "/" + session;
        var day = started.atZone(ZONE).toLocalDate();
        clock.at(started);
        var existing = jdbc.queryForList("SELECT status FROM workout_sessions WHERE id=?", String.class, session);
        if (!existing.isEmpty() && existing.getFirst().equals("FINISHED")) return get(path);
        var initial = existing.isEmpty() ? call("POST", SESSIONS, Map.of("id", session, "dataGeneration", generation,
                "routineId", routine, "editorDeviceId", device, "startedAt", started.toString(),
                "workoutDate", day.toString(), "startedTimeZone", ZONE.toString()), 201) : get(path);
        var plan = initial.get("initialPlan");
        var state = (ObjectNode) initial.at("/snapshot/state").deepCopy();
        var sets = new ArrayList<SetValue>();
        var approvals = new ArrayList<Approval>();
        for (var exercise : perform ? plan.get("weightExercises") : JSON.createArrayNode()) {
            UUID exerciseId = UUID.fromString(exercise.get("sessionExerciseId").asString());
            String weight = exercise.get("approvedWeightKg").asString();
            String load = exercise.get("loadType").isNull() ? null : exercise.get("loadType").asString();
            UUID maker = exercise.get("manufacturerId").isNull() ? null : UUID.fromString(exercise.get("manufacturerId").asString());
            var context = new Context("INITIAL_APPROVED", null);
            if (approve) {
                UUID request = key(sample + "/approval");
                approvals.add(new Approval(request, exerciseId, 1, null, plan.get("routineVersion").asLong(), weight, "62.5", started.plusSeconds(10)));
                context = new Context("APPROVAL_REQUEST", request);
                weight = "62.5";
            }
            for (int i = 0; i < exercise.get("setCount").asInt(); i++) {
                sets.add(new SetValue(key(sample + "/set/" + sets.size()), exerciseId, i + 1, weight, reps.get(i),
                        started.plusSeconds(60L * (sets.size() + 1)), context, maker, load,
                        "BODYWEIGHT".equals(load) ? new BodyweightLoad(bodyweightAdditionalKg) : null));
            }
        }
        var results = new ArrayList<Cardio>();
        for (var activity : perform ? plan.get("cardioActivities") : JSON.createArrayNode()) {
            var value = switch (activity.at("/plan/kind").asString()) {
                case "TREADMILL" -> new CardioValue(600_000L, 600_000L, false, "1.45", 136, new CardioMeasurement("8", "MANUAL", "3.512345"));
                case "BIKE" -> new CardioValue(600_000L, 600_000L, false, null, 135, new CardioMeasurement("18", "CALCULATED", null));
                case "OUTDOOR", "STAIRS", "OTHER" -> new CardioValue(600_000L, 600_000L, false, null, null);
                default -> throw new IllegalStateException("Unsupported review cardio result");
            };
            var start = started.plusSeconds(600L + 600L * results.size());
            results.add(new Cardio(key(sample + "/cardio/" + results.size()), UUID.fromString(activity.get("sessionActivityId").asString()),
                    "COMPLETED", start, start.plusSeconds(600), value));
        }
        if (withTimeline) addTimeline(sample, started, state, sets, results.getFirst());
        else if (perform) recordSeedTiming(started, state, sets, results);
        state.set("performedSets", JSON.valueToTree(sets));
        state.set("cardioResults", JSON.valueToTree(results));
        state.set("approvalRequests", JSON.valueToTree(approvals));
        clock.at(started.plusSeconds(3600));
        call("POST", path + "/finish", Map.of("dataGeneration", generation, "editorDeviceId", device,
                "writerEpoch", "0", "localRevision", "1", "snapshot", state, "endedAt", started.plusSeconds(2700).toString()), 200);
        return get(path);
    }

    private static void recordSeedTiming(Instant start, ObjectNode state, List<SetValue> sets, List<Cardio> cardio) {
        var phases = new ArrayList<Interval>();
        var weights = new ArrayList<WeightInterval>();
        Instant cursor = start;
        UUID previous = null;
        for (var set : sets) {
            Instant workStart = set.completedAt().minusSeconds(20);
            boolean rest = set.sessionExerciseId().equals(previous);
            addPhase(phases,rest ? REST : PREPARE_OR_MOVE,cursor,workStart,set.sessionExerciseId());
            addPhase(phases,WEIGHT,workStart,set.completedAt(),set.sessionExerciseId());
            weights.add(new WeightInterval(workStart,set.completedAt(),set.sessionExerciseId(),set.ordinal(),set.id()));
            cursor = set.completedAt();
            previous = set.sessionExerciseId();
        }
        for (var activity : cardio) {
            if (cursor.isBefore(activity.startedAt())) addPhase(phases,PREPARE_OR_MOVE,cursor,activity.startedAt(),activity.sessionActivityId());
            addPhase(phases,CARDIO,activity.startedAt(),activity.occurredAt(),activity.sessionActivityId());
            cursor = activity.occurredAt();
        }
        Instant end = start.plusSeconds(2700);
        addPhase(phases,COMPLETED_WAIT,cursor,end,null);
        state.set("timeline",JSON.valueToTree(new Timeline(1,end,true,phases)));
        state.set("weightTiming",JSON.valueToTree(new WeightTiming(1,true,weights)));
    }

    private void addTimeline(String sample, Instant start, ObjectNode state, List<SetValue> sets, Cardio cardio) {
        var phases = new ArrayList<Interval>();
        var weights = new ArrayList<WeightInterval>();
        var first = sets.get(0);
        var second = sets.get(1);
        var third = sets.get(2);
        var resumed = new SetValue(key(sample + "/extra"),third.sessionExerciseId(),2,third.weightKg(),8,start.plusSeconds(1350),
                third.weightContext(),third.manufacturerId(),third.loadType(),third.bodyweightLoad());
        sets.add(resumed);
        ((ObjectNode) state.at("/appliedPlan/weightExercises/1")).put("setCount",2);
        addPhase(phases,PREPARE_OR_MOVE,start,start.plusSeconds(25),null);
        for (int i = 0; i < sets.size(); i++) {
            var set = sets.get(i);
            if (i == 3) {
                addPhase(phases,PREPARE_OR_MOVE,third.completedAt(),cardio.startedAt(),cardio.sessionActivityId());
                addPhase(phases,CARDIO,cardio.startedAt(),cardio.occurredAt(),cardio.sessionActivityId());
                addPhase(phases,COMPLETED_WAIT,cardio.occurredAt(),start.plusSeconds(1320),null);
            }
            Instant workStart = i == 0 ? start.plusSeconds(25) : set.completedAt().minusSeconds(30);
            addPhase(phases,WEIGHT,workStart,set.completedAt(),set.sessionExerciseId());
            weights.add(new WeightInterval(workStart,set.completedAt(),set.sessionExerciseId(),set.ordinal(),set.id()));
            if (i < 2) {
                addPhase(phases,i == 0 ? REST : PREPARE_OR_MOVE,set.completedAt(),
                        set.completedAt().plusSeconds(30),i == 0 ? first.sessionExerciseId() : second.sessionExerciseId());
            }
        }
        Instant end = start.plusSeconds(2700);
        addPhase(phases,COMPLETED_WAIT,resumed.completedAt(),end,null);
        state.set("timeline",JSON.valueToTree(new Timeline(1,end,true,phases)));
        state.set("weightTiming",JSON.valueToTree(new WeightTiming(1,true,weights)));
    }

    private static void addPhase(List<Interval> phases, Phase phase, Instant start, Instant end, UUID exercise) {
        phases.add(new Interval(phase,start,end,exercise));
    }

    private boolean ownsSampleWorkout(UUID active) {
        return List.of("mixed-history", "benchmark-first", "benchmark-best", "benchmark-compared", "approval",
                "cardio-correction", "cardio-delete", "cardio-tombstone", "cardio-time-only", "timing-history", "timing-feedback-bench", "achievement/distance-off", "achievement/distance-on",
                "achievement/no-sum", "achievement/replacement-full", "achievement/corrected", "recent-performance/history",
                "closed-records/historical", "closed-records/before-window", "closed-records/after-midnight", "closed-records/current",
                "overview/full", "overview/partial", "overview/same-day-below", "overview/below")
                .stream().map(this::key).anyMatch(active::equals)
                || java.util.stream.IntStream.range(0, 20).mapToObj(i -> key("closed-records/archive/" + i)).anyMatch(active::equals);
    }

    private UUID routine(String sample, String name, List<ObjectNode> weights, List<ObjectNode> cardio) throws Exception {
        UUID routine = key("routine/" + sample);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT FROM routines WHERE id=?)", Boolean.class, routine))) {
            call("POST", ROUTINES, Map.of("id", routine, "dataGeneration", generation, "name", name,
                    "weightPlacements", weights, "cardioPlacements", cardio), 201);
        }
        return routine;
    }

    private ObjectNode weight(String name, UUID exercise, UUID maker, String load, String weight, int sets) {
        return JSON.createObjectNode().put("id", key("placement/" + name).toString()).put("standardExerciseId", exercise.toString())
                .put("manufacturerId", maker == null ? null : maker.toString()).put("loadType", load)
                .put("initialWeightKg", weight).put("setCount", sets).put("minReps", 6).put("maxReps", 10);
    }

    private ObjectNode placement(String name, ObjectNode plan) {
        var placement = JSON.createObjectNode().put("id", key("placement/" + name).toString());
        placement.set("plan", plan);
        return placement;
    }

    private static ObjectNode retain(JsonNode source, String mode) {
        var result = JSON.createObjectNode().put("mode", mode);
        for (String field : List.of("id", "manufacturerId", "loadType", "setCount", "minReps", "maxReps")) result.set(field, source.get(field));
        return result;
    }

    private JsonNode changeRoutine(JsonNode detail, List<ObjectNode> weights, List<ObjectNode> cardio) throws Exception {
        return call("PUT", ROUTINES + "/" + detail.get("id").asString(), Map.of("dataGeneration", generation,
                "expectedVersion", detail.get("version").asString(), "name", detail.get("name").asString(),
                "weightPlacements", weights, "cardioPlacements", cardio, "weightApprovals", List.of()), 200);
    }

    private JsonNode get(String path) throws Exception {
        return call("GET", path, null, 200);
    }

    private JsonNode call(String method, String path, Object body, int expected) throws Exception {
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path).accept(MediaType.APPLICATION_JSON);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsBytes(body));
        var response = mvc.perform(request).andReturn().getResponse();
        String result = response.getContentAsString(StandardCharsets.UTF_8);
        if (response.getStatus() != expected) {
            throw new IllegalStateException("Review API failed: " + method + " " + path + " (" + response.getStatus() + ") " + result);
        }
        return result.isBlank() ? JSON.createObjectNode() : JSON.readTree(result);
    }

    private UUID key(String name) { return id(generation + "/" + name); }
    private static UUID id(String name) { return UUID.nameUUIDFromBytes(("overload-common-review/" + name).getBytes(StandardCharsets.UTF_8)); }
}
