package com.overload.overload_server.workoutsession;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.catalog.CatalogReviewService;
import com.overload.overload_server.account.*;
import com.overload.overload_server.routine.WeeklyScheduleRotation;
import com.overload.testfixture.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

@Tag("postgres")
@Testcontainers
class WorkoutSessionIntegrationTests {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String BASE = "/api/v1/workout-sessions";
    private static final Instant SCENARIO_START = Instant.parse("2026-11-08T03:00:00Z");
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_session_isolated_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    static ConfigurableApplicationContext app;
    static JdbcTemplate jdbc;
    Account owner; Browser browser; String csrf, email;
    UUID routine, exercise, placement, cardio, session, device, cardioStandard;

    @BeforeAll static void startApp() {
        assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432, 5433);
        assertThat(POSTGRES.getDatabaseName()).isEqualTo("overload_session_isolated_test");
        var key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
        app = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class, WorkoutReadFixtures.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(), "--server.address=127.0.0.1", "--server.port=0",
                        "--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(key), "--OTP_EMAIL_ENABLED=false", "--GOOGLE_OIDC_ENABLED=false",
                        "--overload.workout.review.enabled=false",
                        "--overload.workout.expiry.enabled=false", "--spring.session.jdbc.cleanup-cron=-", "--logging.level.root=WARN", "--spring.main.banner-mode=off");
        jdbc = app.getBean(JdbcTemplate.class); MixedPersistenceAssertions.verify(app);
        // Account creation anchors analysis history. Keep it before the scenario despite host/VM clock adjustments.
        jdbc.execute("ALTER TABLE users ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP - INTERVAL '5 minutes'");
    }
    @BeforeEach void prepare() throws Exception {
        WorkoutReadFixtures.observer = null;
        // Issue the real OTP session before the earliest calendar request in this scenario.
        setClock(SCENARIO_START);
        app.getBean(EmailOtpFixtures.FakeSender.class).reset();
        jdbc.update("DELETE FROM email_otp_rate_limits");
        email = UUID.randomUUID() + "@example.test";
        owner = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email), null);
        exercise = CatalogFixtures.reviewedExercise(jdbc);
        cardioStandard = CatalogFixtures.reviewedCardio(jdbc, "run", CatalogFixtures.TREADMILL);
        routine = UUID.randomUUID(); placement = UUID.randomUUID(); cardio = UUID.randomUUID(); session = UUID.randomUUID(); device = UUID.randomUUID();
        browser = new Browser(); browser.login(email); csrf = browser.csrf();
        assertThat(browser.send("POST", "/api/v1/routines", json(routineBody()), csrf).statusCode()).isEqualTo(201);
    }
    @AfterEach void cleanup() {
        WorkoutReadFixtures.observer = null;
        try {
            if (browser != null) browser.close();
        } finally {
            EmailOtpFixtures.CLOCK.reset();
        }
    }
    @AfterAll static void stop() { if (app != null) app.close(); }

    @Test void noticeOperatorSeedsIdempotentlyAndUpdatesRevisionOnlyWhenRequested(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var input = directory.resolve("notice.json");
        var approved = java.nio.file.Path.of("scripts/notice-data/APPROVED-INITIAL-NOTICES.json");
        try {
            var first = noticeCommand("seed", approved);
            assertThat(first.lines().count()).isEqualTo(4);
            assertThat(noticeCommand("seed", approved)).isEqualTo(first);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM notices", Long.class)).isEqualTo(4);
            for (var notice : JSON.readTree(java.nio.file.Files.readString(approved))) {
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM notices WHERE notice_key = ? AND title = ? AND body = ? AND type = ? AND importance = ?
                          AND status = 'PUBLISHED' AND published_at = ?::timestamptz AND effective_on IS NOT DISTINCT FROM ?::date
                        """, Long.class, notice.path("key").asString(), notice.path("title").asString(), notice.path("body").asString(),
                        notice.path("type").asString(), notice.path("importance").asString(), notice.path("publishedAt").asString(),
                        notice.path("effectiveOn").asString(null))).isEqualTo(1);
            }

            java.nio.file.Files.writeString(input, json(Map.of("key", "operator-draft", "title", "Draft",
                    "body", "Fixture", "type", "GENERAL")));
            var created = operatorNotice(noticeCommand("create", input), "operator-draft");
            assertThat(created.path("status").asString()).isEqualTo("DRAFT");
            java.nio.file.Files.writeString(input, json(Map.of("key", "operator-draft", "title", "Draft spelling",
                    "revisionChange", "KEEP", "expectedUpdatedAt", created.path("updatedAt").asString())));
            var corrected = operatorNotice(noticeCommand("edit", input), "operator-draft");
            assertThat(corrected.path("revision").asInt()).isEqualTo(1);
            java.nio.file.Files.writeString(input, json(Map.of("key", "operator-draft", "body", "Changed information",
                    "revisionChange", "INCREASE", "expectedUpdatedAt", corrected.path("updatedAt").asString())));
            var revised = operatorNotice(noticeCommand("edit", input), "operator-draft");
            assertThat(revised.path("revision").asInt()).isEqualTo(2);
            java.nio.file.Files.writeString(input, json(Map.of("key", "operator-draft",
                    "expectedUpdatedAt", revised.path("updatedAt").asString(), "publishedAt", "2026-12-20T00:00:00+09:00")));
            var published = operatorNotice(noticeCommand("publish", input), "operator-draft");
            assertThat(published.path("status").asString()).isEqualTo("PUBLISHED");
            assertThat(published.path("publishedAt").asString()).startsWith("2026-12-19T15:00:00");
        } finally {
            jdbc.update("DELETE FROM notices WHERE notice_key IN ('public-testbed','public-v1','legal-v1','about-and-guide','operator-draft')");
        }
    }

    private static String noticeCommand(String operation, java.nio.file.Path input) throws Exception {
        var process = new ProcessBuilder("node", "scripts/notices.mjs", operation, POSTGRES.getContainerId(),
                POSTGRES.getDatabaseName(), input.toString()).redirectErrorStream(true).start();
        if (!process.waitFor(40, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Notice operator command timed out");
        }
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(process.exitValue()).as(output).isZero();
        return output;
    }

    private static JsonNode operatorNotice(String output, String key) {
        return output.lines().map(JSON::readTree).filter(row -> key.equals(row.path("key").asString())).findFirst().orElseThrow();
    }

    @Test void noticesRespectPublicationRevisionAccountAndWorkoutLifecycles() throws Exception {
        String endpoint = "/api/v1/notices";
        var active = UUID.randomUUID();
        var next = UUID.randomUUID();
        var draft = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notices(id,notice_key,title,body,type,status,published_at)
                VALUES (?,?,'Review notice','Original body','POLICY','PUBLISHED',now() - interval '1 day'),
                       (?,?,'Future notice','Press Embargo','UPDATE','PUBLISHED',now() + interval '4 days'),
                       (?,?,'Draft notice','Draft text','GENERAL','DRAFT',NULL)
                """, active, "active-" + active, next, "next-" + next, draft, "draft-" + draft);
        String item = endpoint + "/" + active;
        String revisionOne = json(Map.of("expectedUserId", owner.id(), "revision", 1));
        try (var guest = new Browser(); var second = new Browser(); var other = new Browser(); var demo = new Browser()) {
            assertThat(guest.get(endpoint).statusCode()).isEqualTo(401);
            assertThat(node(browser.get(endpoint)).at("/items/0/id").asString()).isEqualTo(active.toString());
            assertThat(node(browser.get(endpoint)).path("items").size()).isEqualTo(1);
            assertThat(node(browser.get(item)).path("body").asString()).isEqualTo("Original body");
            assertThat(browser.get(endpoint + "/" + next).statusCode()).isEqualTo(404);
            assertThat(browser.get(endpoint + "/" + draft).statusCode()).isEqualTo(404);
            assertThat(browser.send("PUT", endpoint + "/" + next + "/read", revisionOne, csrf).statusCode()).isEqualTo(404);
            assertThat(browser.send("POST", endpoint, "{}", csrf).statusCode()).isEqualTo(405);
            assertThat(browser.send("PATCH", item, "{}", csrf).statusCode()).isEqualTo(405);
            assertThat(browser.send("DELETE", item, null, csrf).statusCode()).isEqualTo(405);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notice_reads WHERE notice_id=?", Long.class, active)).isZero();

            assertThat(browser.send("PUT", item + "/read", revisionOne, null).statusCode()).isEqualTo(403);
            assertThat(browser.send("PUT", item + "/read", revisionOne, csrf).statusCode()).isEqualTo(204);
            var firstRead = jdbc.queryForMap("SELECT * FROM account_notice_reads WHERE notice_id=?", active);
            assertThat(browser.send("PUT", item + "/read", revisionOne, csrf).statusCode()).isEqualTo(204);
            assertThat(jdbc.queryForMap("SELECT * FROM account_notice_reads WHERE notice_id=?", active)).isEqualTo(firstRead);

            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            second.login(email);
            assertThat(node(second.get(item)).at("/notice/read").asBoolean()).isTrue();
            String foreignEmail = UUID.randomUUID() + "@example.test";
            app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(foreignEmail), null);
            other.login(foreignEmail);
            assertThat(node(other.get(item)).at("/notice/read").asBoolean()).isFalse();
            assertThat(other.send("PUT", item + "/read", revisionOne, other.csrf()).statusCode()).isEqualTo(409);

            String demoEmail = UUID.randomUUID() + "@example.test";
            var transaction = new org.springframework.transaction.support.TransactionTemplate(
                    app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> BaselineAccountFixture.lockPublicDemo(app, 0));
            var emails = app.getBean(com.overload.overload_server.auth.email.EmailProtection.class);
            try {
                String lookup = emails.lookup(demoEmail);
                jdbc.update("UPDATE auth_identities SET subject=?,email_ciphertext=? WHERE user_id=?",lookup,emails.encrypt(demoEmail,lookup),PublicDemoAccount.ID);
                demo.login(demoEmail);
                assertThat(node(demo.get(item)).at("/notice/read").asBoolean()).isFalse();
                assertThat(demo.send("PUT", item + "/read", json(Map.of("expectedUserId", PublicDemoAccount.ID, "revision", 1)),
                        demo.csrf()).statusCode()).isEqualTo(403);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notice_reads WHERE user_id=?",
                        Long.class, PublicDemoAccount.ID)).isZero();
                assertThat(demo.send("POST", "/api/v1/auth/logout", "{}", demo.csrf()).statusCode()).isEqualTo(204);
            } finally {
                String lookup=emails.lookup(PublicDemoAccount.EMAIL);
                jdbc.update("UPDATE auth_identities SET subject=?,email_ciphertext=? WHERE user_id=?",lookup,emails.encrypt(PublicDemoAccount.EMAIL,lookup),PublicDemoAccount.ID);
            }

            jdbc.update("UPDATE notices SET body='Corrected spelling',updated_at=now() WHERE id=?", active);
            assertThat(node(second.get(item)).at("/notice/read").asBoolean()).isTrue();
            jdbc.update("UPDATE notices SET revision=2,updated_at=now() WHERE id=?", active);
            assertThat(node(second.get(item)).at("/notice/read").asBoolean()).isFalse();
            assertThat(browser.send("PUT", item + "/read", revisionOne, csrf).statusCode()).isEqualTo(409);
            assertThat(browser.send("PUT", item + "/read", json(Map.of("expectedUserId", owner.id(), "revision", 2)), csrf).statusCode()).isEqualTo(204);
            assertThat(node(second.get(item)).at("/notice/read").asBoolean()).isTrue();
            assertThat(jdbc.queryForObject("SELECT read_revision FROM account_notice_reads WHERE notice_id=?", Integer.class, active)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM account_signup_documents WHERE user_id=?", Long.class, owner.id())).isZero();

            assertThat(browser.send("POST", "/api/v1/auth/logout", "{}", csrf).statusCode()).isEqualTo(204);
            assertThat(browser.get(item).statusCode()).isEqualTo(401);
            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            browser.login(email);
            csrf = browser.csrf();
            assertThat(node(browser.get(item)).at("/notice/read").asBoolean()).isTrue();

            assertThat(node(resetWorkout(browser, csrf, "0")).path("dataGeneration").asString()).isEqualTo("1");
            assertThat(node(second.get(item)).at("/notice/read").asBoolean()).isTrue();
            assertThat(withdraw(browser, csrf, "1").statusCode()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notice_reads WHERE user_id=?", Long.class, owner.id())).isZero();
            assertThat(other.get(item).statusCode()).isEqualTo(200);
        } finally {
            jdbc.update("DELETE FROM notices WHERE id IN (?,?,?)", active, next, draft);
        }
    }

    @Test void publicDemoExpiresAtThirtyMinutesWithoutExtendingOnReadOrUnchangedSave() {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        var demo = transaction.execute(status -> BaselineAccountFixture.lockPublicDemo(app, 0)).id();
        var source = UUID.randomUUID();
        app.getBean(com.overload.overload_server.routine.RoutineService.class).create(demo,
                new com.overload.overload_server.routine.RoutineRequests.Create(source, 0, "공개 체험 루틴",
                        List.of(new com.overload.overload_server.routine.RoutineRequests.Weight(
                                com.overload.overload_server.routine.RoutineRequests.Mode.NEW, UUID.randomUUID(),
                                exercise, null, "STACK", 1, 5, 10, BigDecimal.TEN)), List.of(), "MIXED"));
        var service = app.getBean(WorkoutSessionService.class);
        var writes = app.getBean(WorkoutSnapshotService.class);
        var date = java.time.LocalDate.of(2026, 11, 8);
        var start = new WorkoutSessionRequests.Start(UUID.randomUUID(), 0, source, UUID.randomUUID(), SCENARIO_START, date, "Asia/Seoul");
        var normal = new WorkoutSessionRequests.Start(UUID.randomUUID(), 0, routine, device, SCENARIO_START, date, "Asia/Seoul");
        service.start(owner.id(), normal);
        var first = service.start(demo, start).session();
        setClock(SCENARIO_START.plusSeconds(1));
        var base = first.snapshot().state();
        var set = new SetValue(UUID.randomUUID(), base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),
                1, "10", 8, SCENARIO_START.plusSeconds(1), new Context("INITIAL_APPROVED", null), null, null);
        var performed = state(base, List.of(set), List.of(), List.of(), List.of(), List.of());
        var confirmed = writes.save(demo, first.id(), new Save(0, start.editorDeviceId(), 0, 1, performed));
        setClock(SCENARIO_START.plusSeconds(1800));
        var unchanged = new WorkoutSnapshotData.Save(0, start.editorDeviceId(), 0, 2, performed);
        assertThat(writes.save(demo, first.id(), unchanged).lastWorkoutSyncedAt()).isEqualTo(confirmed.lastWorkoutSyncedAt());
        assertThat(service.active(demo).session().id()).isEqualTo(first.id());
        setClock(SCENARIO_START.plusSeconds(1801));
        var next = new WorkoutSessionRequests.Start(UUID.randomUUID(), 0, source, UUID.randomUUID(),
                SCENARIO_START.plusSeconds(1801), date, "Asia/Seoul");
        assertThat(service.start(demo, next).created()).isTrue();
        var closed = service.detail(demo, first.id());
        assertThat(closed.status()).isEqualTo("AUTO_CLOSED");
        assertThat(closed.snapshot().state().performedSets()).containsExactly(set);
        assertThatThrownBy(() -> writes.save(demo, first.id(), unchanged))
                .isInstanceOf(WorkoutSessionFailure.class).hasMessage("SESSION_AUTO_CLOSED");
        assertThat(service.active(owner.id()).session().id()).isEqualTo(normal.id());
        setClock(SCENARIO_START.plus(Duration.ofHours(24)));
        assertThat(service.active(owner.id()).session()).isNull();
        assertThat(service.active(demo).session()).isNull();
    }

    @Test void otpSessionFollowsTheScenarioClockAndRejectsRequestsBeforeLogin() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        assertThat(node(browser.get("/api/v1/auth/session")).get("userId").asString()).isEqualTo(owner.id().toString());
        assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();

        setClock(SCENARIO_START.minusSeconds(1));
        error(browser.get(BASE + "/active"), 401, "AUTHENTICATION_REQUIRED");
    }

    @Test void startCopiesImmutablePlanDistinctIdsAndOriginalClientDate() throws Exception {
        assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();
        var response = start(startBody()); assertThat(response.statusCode()).isEqualTo(201); headers(response);
        assertThat(response.headers().firstValue("Location").orElseThrow()).isEqualTo(path());
        var result = node(response); var plan = result.get("initialPlan");
        assertThat(result.get("startedAt").asString()).isEqualTo("2026-10-31T16:00:00.123Z");
        assertThat(result.get("workoutDate").asString()).isEqualTo("2026-11-01");
        assertThat(result.get("writerEpoch").asString()).isEqualTo("0");
        assertThat(result.get("localRevision").asString()).isEqualTo("0");
        var weight = plan.get("weightExercises").get(0);
        assertThat(weight.get("sessionExerciseId").asString()).isNotEqualTo(placement.toString()).isNotEqualTo(exercise.toString());
        assertThat(weight.get("sourcePlacementId").asString()).isEqualTo(placement.toString());
        assertThat(weight.get("approvedWeightKg").asString()).isEqualTo("60");
        assertThat(plan.get("cardioActivities").get(0).get("sessionActivityId").asString()).isNotEqualTo(cardio.toString());
        assertThat(plan.get("cardioActivities").get(0).get("plan").get("targetDistanceKm").isNull()).isTrue();
        var before = row();
        assertThat(node(browser.get(BASE + "/active")).get("session")).isEqualTo(result);
        assertThat(node(browser.get(path()))).isEqualTo(result);
        assertThat(start(startBody()).statusCode()).isEqualTo(200);
        assertThat(row()).isEqualTo(before);
    }

    @Test void closedListIsOwnerGenerationBoundedStableAndReadOnly() throws Exception {
        var guideBefore = saveGuide();
        String allPath = BASE + "/closed?view=ALL";
        assertThat(node(browser.get(allPath)).get("sessions").size()).isZero();
        var state = initialState();
        var first = session;
        assertThat(node(browser.get(allPath)).get("sessions").size()).isZero();
        node(finish(1, state));
        var before = row();
        session = UUID.randomUUID();
        node(finish(1, initialState()));
        var second = session;
        var page = node(browser.get(allPath + "&limit=1"));
        assertThat(page.get("sessions").size()).isOne();
        assertThat(page.get("dataGeneration").asString()).isEqualTo("0");
        String cursor = "&cursor=" + page.get("nextCursor").asString();
        assertThat(page.get("nextCursor").isString()).isTrue();
        var last = node(browser.get(allPath + "&limit=1" + cursor));
        assertThat(last.get("nextCursor").isNull()).isTrue();
        assertThat(List.of(page.at("/sessions/0/id").asString(), last.at("/sessions/0/id").asString()))
                .containsExactlyElementsOf(java.util.stream.Stream.of(first, second).map(UUID::toString).sorted(Comparator.reverseOrder()).toList());
        assertThat(node(browser.get(allPath + "&limit=1"))).isEqualTo(page);
        error(browser.get(BASE + "/closed?view=MONTH&month=2026-11" + cursor), 400, "INVALID_REQUEST");
        try (var other = new Browser()) {
            other.login(UUID.randomUUID() + "@example.test");
            assertThat(node(other.get(allPath)).get("sessions").size()).isZero();
            error(other.get(allPath + cursor), 400, "INVALID_REQUEST");
        }
        try (var anonymous = new Browser()) { error(anonymous.get(allPath), 401, "AUTHENTICATION_REQUIRED"); }
        for (String invalid : List.of("&limit=0", "&limit=51", "&limit=01", "&limit=2&limit=3", "&beforeId=" + session,
                "&unknown=1", "&cursor=invalid", "&month=2026-11"))
            error(browser.get(allPath + invalid), 400, "INVALID_REQUEST");
        error(browser.get(BASE + "/closed"), 400, "INVALID_REQUEST");
        error(browser.send("GET", allPath, "{}", null), 400, "INVALID_REQUEST");
        node(browser.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", row().get("version").toString())), csrf));
        assertThat(guideRow()).isEqualTo(guideBefore);
        assertThat(node(browser.get(allPath)).at("/sessions/0/id").asString()).isEqualTo(first.toString());
        session = first;
        assertThat(row()).isEqualTo(before);
        // Disposable fixture reset only: preserve the current-generation FK instead of bypassing it.
        jdbc.update("DELETE FROM record_change_events WHERE session_id IN (SELECT id FROM workout_sessions WHERE user_id=?)",owner.id());
        for(String table:List.of("deload_weekly_assessments","deload_analysis_versions","daily_training_assessments","workout_calendar_control","session_exercises","workout_sessions","weekly_schedule_versions","routine_plan_history","routine_weight_placements","routine_cardio_placements","routines","user_workout_settings"))jdbc.update("DELETE FROM "+table+" WHERE user_id=?",owner.id());
        WeeklyPresetFixtures.clear(jdbc, owner.id());
        jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", owner.id()); jdbc.update("UPDATE users SET data_generation=1 WHERE id=?",owner.id());
        error(browser.get(allPath + cursor), 400, "INVALID_REQUEST");
        var reset=node(browser.get(allPath));assertThat(reset.get("dataGeneration").asString()).isEqualTo("1");assertThat(reset.get("sessions").size()).isZero();
        var recent = new RecentWorkoutPerformance.Lookup("after-reset",exercise,null,null,placement);
        var result = node(browser.send("POST",BASE+"/recent-performance/lookup",json(Map.of("items",List.of(recent))),csrf));
        assertThat(result.get("dataGeneration").asString()).isEqualTo("1");
        assertThat(result.at("/items/0/latestWeight").isNull()).isTrue();
    }

    @Test void closedSearchUsesHistoricalIdentifiersAndActualFactsBeforePagination() throws Exception {
        String root = BASE + "/closed?view=";
        var base = initialState();
        var performed = session.toString();
        var one = set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null));
        var two = set(base, UUID.randomUUID(), 2, "60", 8, new Context("INITIAL_APPROVED", null));
        var measured = completedCardio(base, UUID.randomUUID());
        node(finish(1, state(base, List.of(one, two), List.of(measured), List.of(), List.of(), List.of())));
        var candidates = node(browser.get("/api/v1/statistics/performed-exercises?kind=CARDIO&groupBy=COMBINATION&q=run"));
        assertThat(candidates.get("items").size()).isOne();
        assertThat(candidates.at("/items/0/standardExerciseId").asString()).isEqualTo(cardioStandard.toString());
        assertThat(candidates.at("/items/0/cardioActivityId").asString()).isEqualTo(CatalogFixtures.TREADMILL.toString());
        assertThat(candidates.at("/items/0/lastPerformedAt").asString()).isEqualTo(measured.occurredAt().toString());
        assertThat(node(browser.get("/api/v1/statistics/performed-exercises?kind=ALL")).get("items").size()).isEqualTo(2);
        var detail = node(browser.get(path()));
        String trend = "/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=EXERCISE&target="
                + detail.at("/initialPlan/weightExercises/0/standardExerciseId").asString();
        assertThat(node(browser.get(trend)).at("/totals/completedSets").asString()).isEqualTo("2");
        node(renameRoutine());
        session = UUID.randomUUID();
        var plannedOnly = session.toString();
        var finish = finishBody(1, initialState());
        finish.put("endedAt", "2026-10-31T16:11:00Z");
        node(sendFinish(finish));
        assertThat(node(browser.get(root + "ALL&limit=1")).at("/sessions/0/id").asString()).isEqualTo(plannedOnly);
        var month = node(browser.get(root + "MONTH&month=2026-11"));
        assertThat(month.at("/range/dateBasis").asString()).isEqualTo("WORKOUT_DATE");
        assertThat(month.get("sessions").size()).isEqualTo(2);
        assertThat(node(browser.get(root + "MONTH&month=2026-10")).get("sessions").size()).isZero();
        var recent = node(browser.get(root + "RECENT_PERFORMED&limit=3"));
        assertThat(recent.get("sessions").size()).isOne();
        assertThat(recent.at("/sessions/0/id").asString()).isEqualTo(performed);
        assertThat(recent.at("/sessions/0/timing")).isEqualTo(detail.get("timing"));
        assertThat(recent.at("/sessions/0/achievement")).isEqualTo(detail.get("achievement"));

        String routineSearch = root + "SEARCH&searchBy=ROUTINE&target=" + routine;
        String routineCandidates = BASE + "/closed/routine-candidates";
        String allExercises = "/api/v1/statistics/performed-exercises?kind=ALL&groupBy=EXERCISE";
        UUID sourceRoutine = routine;
        var historical = node(browser.get(routineCandidates + "?q=" + URLEncoder.encode("  ＳＥＳＳＩＯＮ　 Source ", java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(historical.get("items").size()).isOne();
        assertThat(historical.at("/items/0/key").asString()).isEqualTo(routine.toString());
        assertThat(historical.at("/items/0/name").asString()).isEqualTo("updated source");
        assertThat(node(browser.get(routineCandidates + "?q=updated")).get("items")).isEqualTo(historical.get("items"));
        assertThat(node(browser.get(routineCandidates)).get("items")).isEqualTo(historical.get("items"));
        assertThat(node(browser.get(routineSearch + "&sessionScope=GENERAL")).get("sessions"))
                .extracting(row -> row.get("id").asString()).containsExactly(performed);

        var latest = node(browser.get(routineSearch + "&limit=1"));
        assertThat(latest.at("/sessions/0/id").asString()).isEqualTo(plannedOnly);
        String cursor = "&cursor=" + latest.get("nextCursor").asString();
        assertThat(node(browser.get(routineSearch + "&limit=1" + cursor)).at("/sessions/0/id").asString()).isEqualTo(performed);
        error(browser.get(root + "SEARCH&searchBy=ROUTINE&target=" + UUID.randomUUID() + cursor), 400, "INVALID_REQUEST");
        assertThat(latest.has("suggestions")).isFalse();

        routine = UUID.randomUUID(); placement = UUID.randomUUID(); cardio = UUID.randomUUID(); session = UUID.randomUUID();
        var duplicate = routineBody();
        duplicate.put("name", "updated source");
        node(browser.send("POST", "/api/v1/routines", json(duplicate), csrf));
        node(finish(1, initialState()));
        var sameName = node(browser.get(routineCandidates + "?q=updated"));
        assertThat(node(browser.get(routineCandidates + "?q=updated&sessionScope=GENERAL")).get("items"))
                .extracting(row -> row.get("key").asString()).containsExactly(sourceRoutine.toString());
        assertThat(sameName.get("items").valueStream().map(item -> item.get("key").asString()))
                .containsExactlyInAnyOrder(sourceRoutine.toString(), routine.toString());
        assertThat(node(browser.get(root + "SEARCH&searchBy=ROUTINE&target=" + routine)).at("/sessions/0/id").asString()).isEqualTo(session.toString());
        routine = sourceRoutine;
        assertThat(browser.send("DELETE", routinePath(), json(Map.of("dataGeneration", "0", "expectedVersion", "1")), csrf).statusCode()).isEqualTo(204);
        assertThat(node(browser.get(routineCandidates + "?q=session")).at("/items/0/key").asString()).isEqualTo(routine.toString());
        assertThat(node(browser.get(routineSearch)).get("sessions").size()).isEqualTo(2);

        var exerciseOptions = node(browser.get(allExercises)).get("items");
        assertThat(exerciseOptions.size()).isEqualTo(2);
        String searchPrefix = root + "SEARCH&searchBy=EXERCISE&target=";
        var weightSearch = searchPrefix + exerciseOptions.valueStream().filter(item -> item.get("kind").asString().equals("WEIGHT"))
                .findFirst().orElseThrow().get("key").asString();
        var cardioSearch = searchPrefix + exerciseOptions.valueStream().filter(item -> item.get("kind").asString().equals("CARDIO"))
                .findFirst().orElseThrow().get("key").asString();
        for (String path : List.of(weightSearch, cardioSearch)) {
            var result = node(browser.get(path));
            assertThat(result.get("sessions").size()).isOne();
            assertThat(result.at("/sessions/0/id").asString()).isEqualTo(performed);
        }
        error(browser.get(cardioSearch + "&month=2026-11"), 400, "INVALID_REQUEST");
        error(browser.get(root + "SEARCH&searchBy=EXERCISE&q=run&match=EXACT"), 400, "INVALID_REQUEST");
        error(browser.get(routineCandidates + "?q=" + "a".repeat(101)), 400, "INVALID_REQUEST");

        session = UUID.fromString(performed);
        node(browser.send("PATCH", path() + "/records", json(Map.of("dataGeneration", "0",
                "expectedVersion", row().get("version").toString(), "setCorrections", List.of(),
                "cardioCorrections", List.of(), "deletedPerformedSetIds", List.of(one.id(), two.id()),
                "deletedCardioResultIds", List.of())), csrf));
        assertThat(node(browser.get(weightSearch)).get("sessions").size()).isZero();
        assertThat(node(browser.get(trend)).at("/totals/completedSets").asString()).isEqualTo("0");
        var afterErasure = node(browser.get(path())).get("completionAssessment");
        assertThat(afterErasure.get("assessedAt")).isEqualTo(detail.get("completionAssessment").get("assessedAt"));
        assertThat(afterErasure.at("/exercises/0/adviceReason").asString()).isEqualTo("PERFORMANCE_DELETED");
        assertThat(afterErasure.at("/exercises/0/evaluatedPerformedSetIds").isEmpty()).isTrue();
        // Recreate the nullable identity of a pre-catalog cardio row in this disposable database.
        assertThat(jdbc.update("""
                UPDATE session_exercises SET standard_exercise_id=NULL, cardio_activity_id=NULL,
                    cardio_kind=NULL, name_at_addition=NULL WHERE session_id=? AND kind='CARDIO'
                """, session)).isEqualTo(1);
        var oldCardio = node(browser.get(allExercises + "&q=run"));
        assertThat(oldCardio.at("/items/0/standardExerciseId").isNull()).isTrue();
        assertThat(oldCardio.at("/items/0/cardioActivityId").asString()).isEqualTo(CatalogFixtures.TREADMILL.toString());
        assertThat(node(browser.get(cardioSearch)).get("sessions").size()).isZero();
        String oldCardioSearch = searchPrefix + oldCardio.at("/items/0/key").asString();
        var corrected = node(browser.get(oldCardioSearch));
        assertThat(corrected.get("sessions").size()).isOne();
        assertThat(corrected.at("/sessions/0/recordCorrected").asBoolean()).isTrue();
        assertThat(corrected.at("/sessions/0/achievement")).isEqualTo(node(browser.get(path())).get("achievement"));
        node(browser.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", row().get("version").toString())), csrf));
        var after = node(browser.get(oldCardioSearch));
        assertThat(after.get("sessions").size()).isZero();
        assertThat(node(browser.get(allExercises)).get("items").size()).isZero();
    }

    @Test void closedCandidatesPageAcrossTwentyAndFenceCursorScope() throws Exception {
        String candidates = BASE + "/closed/routine-candidates";
        String exercises = "/api/v1/statistics/performed-exercises?kind=ALL&groupBy=EXERCISE";
        for (int index = 0; index < 22; index++) {
            if (index > 0) {
                routine = UUID.randomUUID(); placement = UUID.randomUUID(); cardio = UUID.randomUUID(); session = UUID.randomUUID();
                exercise = CatalogFixtures.reviewedExercise(jdbc);
                var body = routineBody();
                body.put("name", "history " + index);
                node(browser.send("POST", "/api/v1/routines", json(body), csrf));
            }
            var state = initialState();
            node(finish(1, confirmed(state, new int[]{8}, new Context("INITIAL_APPROVED", null))));
        }
        var first = node(browser.get(candidates));
        assertThat(first.get("items").size()).isEqualTo(20);
        var bookmark = first.get("nextCursor").asString();
        var last = node(browser.get(candidates + "?cursor=" + bookmark));
        assertThat(last.get("items").size()).isEqualTo(2);
        assertThat(last.get("nextCursor").isNull()).isTrue();
        assertThat(java.util.stream.Stream.concat(first.get("items").valueStream(), last.get("items").valueStream())
                .map(item -> item.get("key").asString())).doesNotHaveDuplicates();
        var exerciseFirst = node(browser.get(exercises));
        assertThat(exerciseFirst.get("items").size()).isEqualTo(20);
        var exerciseLast = node(browser.get(exercises + "&cursor=" + exerciseFirst.get("nextCursor").asString()));
        assertThat(exerciseLast.get("items").size()).isEqualTo(2);
        assertThat(java.util.stream.Stream.concat(exerciseFirst.get("items").valueStream(), exerciseLast.get("items").valueStream())
                .map(item -> item.get("key").asString())).doesNotHaveDuplicates();
        assertThat(node(browser.get(exercises + "&regionCode=CHEST")).get("items").size()).isEqualTo(20);
        assertThat(node(browser.get(exercises + "&regionCode=BACK")).get("items").size()).isZero();
        error(browser.get(candidates + "?q=history&cursor=" + bookmark), 400, "INVALID_REQUEST");
        try (var other = new Browser()) {
            other.login(UUID.randomUUID() + "@example.test");
            assertThat(node(other.get(candidates)).get("items").size()).isZero();
            error(other.get(candidates + "?cursor=" + bookmark), 400, "INVALID_REQUEST");
        }
    }

    @Test void closedSearchIncludesPerformedAdditionsAndExcludesUnperformedOriginals() throws Exception {
        var base = initialState();
        var added = UUID.randomUUID();
        var addedStandard = CatalogFixtures.reviewedExercise(jdbc);
        var registry = new ArrayList<>(base.sessionExercises());
        registry.add(new Exercise(added, "WEIGHT", addedStandard, null));
        var plans = new ArrayList<>(base.appliedPlan().weightExercises());
        plans.add(new WeightPlan(added, 3, 6, 10, null, null));
        var fact = new SetValue(UUID.randomUUID(), added, 1, "30", 8, Instant.parse("2026-10-31T16:02:00Z"),
                new Context("TODAY_ONLY", null), null, null);
        var plan = new Plan(2, plans, base.appliedPlan().cardioActivities());
        node(finish(1, new State(registry, plan, List.of(fact), List.of(), List.of(), List.of(), List.of())));
        var candidates = node(browser.get("/api/v1/statistics/performed-exercises?kind=ALL&groupBy=EXERCISE"));
        assertThat(candidates.get("items").size()).isOne();
        assertThat(candidates.at("/items/0/standardExerciseId").asString()).isEqualTo(addedStandard.toString());
        var key = candidates.at("/items/0/key").asString();
        assertThat(node(browser.get(BASE + "/closed?view=SEARCH&searchBy=EXERCISE&target=" + key))
                .at("/sessions/0/id").asString()).isEqualTo(session.toString());
    }

    @Test void closedRecentUsesHalfOpenLocalEndDatesAndAutoClosureOnlyForOrdering() throws Exception {
        String recent = BASE + "/closed?view=RECENT_7_DAYS&timeZone=Asia%2FSeoul";
        assertThat(node(browser.get(recent)).at("/range/timeZone").asString()).isEqualTo("Asia/Seoul");
        error(browser.get(BASE + "/closed?view=RECENT_7_DAYS"), 400, "INVALID_REQUEST");
        calendarAt("2026-11-08T03:05:00Z");
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));

        var outside = closeOnRecordedDates("2026-11-08T14:16:00Z", "2026-11-08", "2026-11-08T14:59:59.999Z", "Asia/Seoul");
        var midnight = closeOnRecordedDates("2026-11-08T14:59:59.999Z", "2026-11-08", "2026-11-08T15:00:00Z", "America/Los_Angeles");
        session = UUID.randomUUID();
        calendarAt("2026-11-13T02:00:00Z");
        var body = startBody();
        body.put("startedAt", "2026-11-13T02:00:00Z"); body.put("workoutDate", "2026-11-13");
        var state = JSON.treeToValue(node(start(body)).at("/snapshot/state"), State.class);
        calendarAt("2026-11-13T02:03:00Z");
        node(save(1, confirmed(state, new int[]{8}, new Context("INITIAL_APPROVED", null))));
        var auto = session.toString();
        calendarAt("2026-11-14T03:00:00Z");
        var expired = node(browser.get(path()));
        assertThat(expired.get("status").asString()).isEqualTo("AUTO_CLOSED");
        assertThat(expired.get("endedAt").isNull()).isTrue();
        var inclusiveEnd = closeOnRecordedDates("2026-11-15T14:00:00Z", "2026-11-15", "2026-11-15T14:59:59.999Z", "Asia/Seoul");
        var exclusiveEnd = closeOnRecordedDates("2026-11-15T14:59:59.999Z", "2026-11-15", "2026-11-15T15:00:00Z", "Asia/Seoul");

        calendarAt("2026-11-15T03:00:00Z");
        var page = node(browser.get(recent.replace("Asia%2FSeoul", "UTC")));
        assertThat(page.at("/range/fromDate").asString()).isEqualTo("2026-11-09");
        assertThat(page.at("/range/toDateExclusive").asString()).isEqualTo("2026-11-16");
        assertThat(page.at("/range/timeZone").asString()).isEqualTo("Asia/Seoul");
        assertThat(page.get("sessions").valueStream().map(row -> row.get("id").asString()).toList())
                .containsExactly(inclusiveEnd, auto, midnight).doesNotContain(outside, exclusiveEnd);
        assertThat(page.at("/sessions/1/endedAt").isNull()).isTrue();
        assertThat(page.at("/sessions/1/timing")).isEqualTo(expired.get("timing"));
        assertThat(page.at("/sessions/2/workoutDate").asString()).isEqualTo("2026-11-08");
        assertThat(page.at("/sessions/2/recordDate").asString()).isEqualTo("2026-11-09");
        assertThat(page.at("/sessions/2/displayTimeZone").asString()).isEqualTo("America/Los_Angeles");
        var performed = node(browser.get(BASE + "/closed?view=RECENT_PERFORMED&limit=3"));
        assertThat(performed.get("sessions").size()).isOne();
        assertThat(performed.at("/sessions/0/id").asString()).isEqualTo(auto);
    }

    private String closeOnRecordedDates(String started, String workoutDate, String ended, String startedZone) throws Exception {
        session = UUID.randomUUID();
        calendarAt(started);
        var start = startBody(); start.put("startedAt", started); start.put("workoutDate", workoutDate);
        start.put("startedTimeZone", startedZone);
        var state = JSON.treeToValue(node(start(start)).at("/snapshot/state"), State.class);
        calendarAt(ended);
        var finish = finishBody(1, state); finish.put("endedAt", ended);
        node(sendFinish(finish));
        return session.toString();
    }

    @Test void routineRenameApprovalAndDeletionNeverRewriteStartedPlanOrPreventStartRetry() throws Exception {
        var guideBefore = saveGuide();
        var original = node(start(startBody())).get("initialPlan");
        var update = updateRoutine(); update.put("name", "changed");
        update.put("weightApprovals", List.of(Map.of("placementId", placement, "nextApprovedWeightKg", "65", "occurredAt", "2026-10-31T10:00:00Z")));
        assertThat(browser.send("PUT", routinePath(), json(update), csrf).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE standard_exercise SET name='renamed' WHERE id=?", exercise);
        error(browser.send("DELETE",routinePath(),json(Map.of("dataGeneration","0","expectedVersion","1")),csrf),409,"ACTIVE_SESSION_EXISTS");
        node(finish(1,initialState()));
        assertThat(browser.send("DELETE", routinePath(), json(Map.of("dataGeneration", "0", "expectedVersion", "1")), csrf).statusCode()).isEqualTo(204);
        assertThat(guideRow()).isEqualTo(guideBefore);
        assertThat(node(browser.get(path())).get("initialPlan")).isEqualTo(original);
        assertThat(node(start(startBody())).get("initialPlan")).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM progress_change_events WHERE routine_id=?", Integer.class, routine)).isEqualTo(1);
    }

    @Test void takeoverIsExplicitEpochCheckedRetryableAndNeverExtendsSyncTime() throws Exception {
        node(start(startBody())); var before = row(); UUID next = UUID.randomUUID();
        try (var other = new Browser()) {
            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            other.login(email); String token = other.csrf();
            assertThat(node(other.get(path())).get("editorDeviceId").asString()).isEqualTo(device.toString());
            assertThat(row()).isEqualTo(before);
            var request = takeoverBody(next, "0");
            var taken = node(other.send("POST", path() + "/takeover", json(request), token));
            assertThat(taken.get("writerEpoch").asString()).isEqualTo("1");
            assertThat(taken.get("editorDeviceId").asString()).isEqualTo(next.toString());
            assertThat(taken.get("lastWorkoutSyncedAt").asString()).isEqualTo(node(browser.get(path())).get("lastWorkoutSyncedAt").asString());
            assertThat(row().get("last_workout_synced_at")).isEqualTo(before.get("last_workout_synced_at"));
            var accepted = row();
            assertThat(node(start(startBody())).get("editorDeviceId").asString()).isEqualTo(next.toString());
            assertThat(row()).isEqualTo(accepted);
            assertThat(other.send("POST", path() + "/takeover", json(request), token).statusCode()).isEqualTo(200);
            assertThat(row()).isEqualTo(accepted);
            error(browser.send("POST", path() + "/takeover", json(takeoverBody(device, "0")), csrf), 409, "EDITOR_OWNERSHIP_LOST");
            assertThat(row()).isEqualTo(accepted);
            assertThat(node(browser.send("POST", path() + "/takeover", json(takeoverBody(device, "1")), csrf)).get("writerEpoch").asString()).isEqualTo("2");
            error(other.send("POST", path() + "/takeover", json(request), token), 409, "EDITOR_OWNERSHIP_LOST");
        }
    }

    @Test void ownershipGenerationCsrfAndProtocolBoundaries() throws Exception {
        node(start(startBody())); var before = row();
        try (var anonymous = new Browser()) { error(anonymous.get(path()), 401, "AUTHENTICATION_REQUIRED"); }
        error(browser.send("POST", path() + "/takeover", json(takeoverBody(device, "0")), null), 403, "CSRF_INVALID");
        var stale = takeoverBody(device, "0"); stale.put("dataGeneration", "1");
        error(browser.send("POST", path() + "/takeover", json(stale), csrf), 409, "DATA_GENERATION_MISMATCH");
        try (var foreign = new Browser()) {
            foreign.login(UUID.randomUUID() + "@example.test"); var token = foreign.csrf();
            error(foreign.get(path()), 404, "SESSION_NOT_FOUND");
            error(foreign.send("POST", path() + "/takeover", json(takeoverBody(device, "0")), token), 404, "SESSION_NOT_FOUND");
            error(foreign.send("POST", BASE, json(startBody()), token), 409, "SESSION_ID_CONFLICT");
            var foreignStart = startBody(); foreignStart.put("id", UUID.randomUUID());
            error(foreign.send("POST", BASE, json(foreignStart), token), 404, "ROUTINE_NOT_FOUND");
        }
        error(browser.get(path() + "?editorDeviceId=" + device), 400, "INVALID_REQUEST");
        error(browser.send("GET", path(), "{}", null), 400, "INVALID_REQUEST");
        error(browser.get(BASE + "/bad-id"), 400, "INVALID_REQUEST");
        assertThat(browser.send("PUT", path(), "{}", csrf).statusCode()).isEqualTo(405);
        assertThat(row()).isEqualTo(before);
    }

    @Test void fixedIdCannotChangeStartFactsAndSecondActiveIsRejected() throws Exception {
        node(start(startBody())); var before = row();
        var changed = startBody(); changed.put("editorDeviceId", UUID.randomUUID());
        error(start(changed), 409, "SESSION_ID_CONFLICT");
        changed = startBody(); changed.put("id", UUID.randomUUID());
        error(start(changed), 409, "ACTIVE_SESSION_EXISTS");
        assertThat(row()).isEqualTo(before);
    }

    @Test void databaseProtectsInitialPlanOwnerGenerationAndOneActiveAccount() throws Exception {
        node(start(startBody()));
        assertThatThrownBy(() -> jdbc.update("UPDATE workout_sessions SET initial_plan_snapshot=initial_plan_snapshot || '{\"routineName\":\"tampered\"}'::jsonb WHERE id=?", session)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE workout_sessions SET started_at=started_at+interval '1 second' WHERE id=?", session)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET data_generation=1 WHERE id=?", owner.id())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO workout_sessions SELECT ?,user_id,data_generation,source_routine_id,status,version,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,writer_epoch,local_revision,initial_plan_snapshot,last_workout_synced_at,created_at,updated_at,applied_plan_snapshot,last_snapshot_hash,last_snapshot_saved_at,ended_at,closed_at,completion_assessment_snapshot,deleted_at,schedule_version_at_start FROM workout_sessions WHERE id=?", UUID.randomUUID(), session)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE workout_sessions SET writer_epoch=-1 WHERE id=?", session)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE workout_sessions SET local_revision=-1 WHERE id=?", session)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void concurrentStartsSerializeOnOwnerAndKeepOneActiveSession() throws Exception {
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var once=new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().toLowerCase(Locale.ROOT).startsWith("insert into workout_sessions") && once.compareAndSet(false,true)) {locked.countDown();await(release);}
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var second = startBody(); second.put("id", UUID.randomUUID());
            var one = executor.submit(() -> start(startBody()));assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
            var two = executor.submit(() -> start(second));
            try {assertLockWait("users");}finally{release.countDown();}
            assertThat(List.of(one.get(15, TimeUnit.SECONDS).statusCode(), two.get(15, TimeUnit.SECONDS).statusCode()))
                    .containsExactlyInAnyOrder(201, 409);
        } finally { release.countDown();WorkoutReadFixtures.observer = null; }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, owner.id())).isEqualTo(1);
    }

    @Test void competingTakeoversChangeEpochOnce() throws Exception {
        node(start(startBody())); var barrier = new CyclicBarrier(2);
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (event.before() && sql.contains("from workout_sessions ") && sql.contains("for ")) await(barrier);
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> browser.send("POST", path() + "/takeover", json(takeoverBody(UUID.randomUUID(), "0")), csrf));
            var two = executor.submit(() -> browser.send("POST", path() + "/takeover", json(takeoverBody(UUID.randomUUID(), "0")), csrf));
            assertThat(List.of(one.get(15, TimeUnit.SECONDS).statusCode(), two.get(15, TimeUnit.SECONDS).statusCode()))
                    .containsExactlyInAnyOrder(200, 409);
        } finally { WorkoutReadFixtures.observer = null; }
        assertThat(row().get("writer_epoch")).isEqualTo(1L);
    }

    @ParameterizedTest @ValueSource(strings = {"PUT", "DELETE", "SCHEDULE"})
    void startLocksCurrentRoutineUntilInitialPlanIsCommitted(String method) throws Exception {
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1); var observed = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (!event.before() && sql.contains("from routines ") && sql.contains("for share") && observed.compareAndSet(false, true)) {
                locked.countDown(); await(release);
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var starting = executor.submit(() -> start(startBody()));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var editing = executor.submit(() -> editRoutine(method));
            try { assertLockWait("users"); } finally { release.countDown(); }
            var result = node(starting.get(15, TimeUnit.SECONDS));
            error(editing.get(15, TimeUnit.SECONDS),409,"ACTIVE_SESSION_EXISTS");
            assertThat(result.get("initialPlan").get("routineVersion").asString()).isEqualTo("0");
            assertThat(result.get("initialPlan").get("weightExercises").get(0).get("setCount").asInt()).isEqualTo(3);
        } finally { release.countDown(); WorkoutReadFixtures.observer = null; }
    }

    @ParameterizedTest @ValueSource(strings = {"PUT", "DELETE", "SCHEDULE"})
    void concurrentSourceChangeCannotProduceAMixedInitialPlan(String method) throws Exception {
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1); var observed = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (!event.before() && sql.contains("from users ") && sql.contains("for update") && observed.compareAndSet(false, true)) {
                locked.countDown(); await(release);
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var editing = executor.submit(() -> editRoutine(method));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var starting = executor.submit(() -> start(startBody()));
            try { assertLockWait("users"); } finally { release.countDown(); }
            assertThat(editing.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(method.equals("DELETE") ? 204 : 200);
            var result=starting.get(15,TimeUnit.SECONDS);
            if(method.equals("DELETE"))error(result,404,"ROUTINE_NOT_FOUND");
            else {
                var plan=node(result).get("initialPlan");
                assertThat(result.statusCode()).isEqualTo(201);
                assertThat(plan.get("routineVersion").asString()).isEqualTo(method.equals("PUT")?"1":"0");
                assertThat(plan.get("weightExercises").get(0).get("setCount").asInt()).isEqualTo(method.equals("PUT")?4:3);
            }
        } finally { release.countDown(); WorkoutReadFixtures.observer = null; }
        if (method.equals("PUT")) {
            var plan = node(start(startBody())).get("initialPlan");
            assertThat(plan.get("routineVersion").asString()).isEqualTo("1");
            assertThat(plan.get("weightExercises").get(0).get("setCount").asInt()).isEqualTo(4);
        } else if(method.equals("DELETE"))error(start(startBody()), 404, "ROUTINE_NOT_FOUND");
    }

    @ParameterizedTest @ValueSource(strings={"SETS","REPS","REMOVE","ADD","CARDIO"})
    void activeSourceRejectsActualPlanChangesWithoutWritingAnyPartialState(String change) throws Exception {
        initialState();var original=row();var source=jdbc.queryForMap("SELECT * FROM routines WHERE id=?",routine);
        var input=updateRoutine();
        if(change.equals("SETS")||change.equals("REPS"))input.put("weightPlacements",List.of(equipment(Map.of("mode","EXISTING","id",placement,"setCount",change.equals("SETS")?4:3,"minReps",change.equals("REPS")?7:6,"maxReps",10))));
        if(change.equals("REMOVE"))input.put("weightPlacements",List.of());
        if(change.equals("ADD"))input.put("weightPlacements",List.of(equipment(Map.of("mode","EXISTING","id",placement,"setCount",3,"minReps",6,"maxReps",10)),equipment(Map.of("mode","NEW","id",UUID.randomUUID(),"standardExerciseId",exercise,"setCount",1,"minReps",6,"maxReps",10,"initialWeightKg","20"))));
        if(change.equals("CARDIO")){var target=cardioPlan();target.put("targetSeconds",1200);input.put("cardioPlacements",List.of(Map.of("mode","EXISTING","id",cardio,"plan",target)));}
        input.put("weightApprovals",change.equals("REMOVE")?List.of():List.of(Map.of("placementId",placement,"nextApprovedWeightKg","65","occurredAt","2026-10-31T16:01:00Z")));
        error(browser.send("PUT",routinePath(),json(input),csrf),409,"ACTIVE_SESSION_EXISTS");
        assertThat(row()).isEqualTo(original);assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id=?",routine)).isEqualTo(source);
        assertThat(routineVersion()).isZero();assertThat(eventCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history WHERE routine_id=?",Integer.class,routine)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void startAndManualActivationSerializeWithOneScheduleOrigin(boolean startFirst) throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT", schedulePath(), json(scheduleBody("0", List.of())), csrf));
        var current = node(browser.get("/api/v1/weekly-schedule"));
        var created = node(browser.send("POST", "/api/v1/weekly-schedule/presets", json(Map.of(
                "dataGeneration", "0", "expectedStateVersion", current.get("stateVersion").asString())), csrf));
        String target = created.get("presets").get(1).get("id").asString();
        var edited = node(browser.send("PUT", "/api/v1/weekly-schedule/presets/" + target + "/assignments",
                json(scheduleBody("0", List.of(Map.of("dayOfWeek", 1, "routineId", routine)))), csrf));
        String activate = json(Map.of("dataGeneration", "0", "expectedStateVersion", edited.get("stateVersion").asString(), "presetId", target));

        calendarAt("2026-11-09T03:00:00Z");
        var start = startBody();
        start.put("startedAt", "2026-11-09T03:00:00Z");
        start.put("workoutDate", "2026-11-09");
        Callable<HttpResponse<String>> starting = () -> start(start);
        Callable<HttpResponse<String>> activating = () -> browser.send("PUT", "/api/v1/weekly-schedule/active", activate, csrf);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var observed = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (!event.before() && sql.contains("from users ") && sql.contains("for update") && observed.compareAndSet(false, true)) {
                locked.countDown();
                await(release);
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(startFirst ? starting : activating);
            try {
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var second = pool.submit(startFirst ? activating : starting);
                assertLockWait("users");
                release.countDown();
                var started = (startFirst ? first : second).get(15, TimeUnit.SECONDS);
                var applied = (startFirst ? second : first).get(15, TimeUnit.SECONDS);
                assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
                assertThat(node(started).get("initialPlan").get("routineVersion").asString()).isEqualTo("0");
                if (startFirst) error(applied, 409, "ACTIVE_SESSION_EXISTS");
                else assertThat(node(applied).get("activePresetId").asString()).isEqualTo(target);
                assertThat(row().get("schedule_version_at_start")).isEqualTo(startFirst ? 1L : 2L);
            } finally {
                release.countDown();
            }
        } finally {
            WorkoutReadFixtures.observer = null;
        }
    }

    private JsonNode enableRotationWithBlankPreset(JsonNode schedule) throws Exception {
        String root="/api/v1/weekly-schedule";
        var two=node(browser.send("POST",root+"/presets",json(Map.of("dataGeneration","0",
                "expectedStateVersion",schedule.get("stateVersion").asString())),csrf));
        return node(browser.send("PUT",root+"/rotation",json(Map.of("dataGeneration","0",
                "expectedStateVersion",two.get("stateVersion").asString(),"autoEnabled",true,
                "presets",List.of(Map.of("id",two.get("presets").get(0).get("id").asString(),"rotationIncluded",true),
                        Map.of("id",two.get("presets").get(1).get("id").asString(),"rotationIncluded",true)))),csrf));
    }

    @Test void dueRotationSkipsInFlightStartWithoutConsumingTheWeek() throws Exception {
        String root="/api/v1/weekly-schedule";
        calendarAt("2026-11-09T00:00:00Z");
        var first=node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var on=enableRotationWithBlankPreset(first);
        calendarAt("2026-11-16T03:00:00Z");
        var input=startBody();input.put("startedAt","2026-11-16T03:00:00Z");input.put("workoutDate","2026-11-16");
        var locked=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var observed=new AtomicBoolean();
        WorkoutReadFixtures.observer=event->{
            String sql=event.sql().toLowerCase(Locale.ROOT);
            if(!event.before()&&sql.contains("from routines ")&&sql.contains("for share")&&observed.compareAndSet(false,true)) {
                locked.countDown();
                await(release);
            }
        };
        var rotation=app.getBean(WeeklyScheduleRotation.class);
        try(var pool=Executors.newFixedThreadPool(2)) {
            try {
                var starting=pool.submit(()->start(input));
                assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
                pool.submit(rotation::runBatch).get(5,TimeUnit.SECONDS);
                assertThat(node(browser.get(root))).isEqualTo(on);
                release.countDown();
                node(starting.get(10,TimeUnit.SECONDS));
            } finally { release.countDown(); }
        } finally { WorkoutReadFixtures.observer=null; }

        rotation.runBatch();
        assertThat(node(browser.get(root))).isEqualTo(on);
        assertThat(row().get("schedule_version_at_start")).isEqualTo(1L);
        assertThat(daily("2026-11-16").get("first_session_id")).isEqualTo(session);
    }

    @ParameterizedTest
    @ValueSource(strings={"FINISH","AUTO_CLOSED","MULTI_WEEK"})
    void rotationDefersToExistingWorkoutLifecycleAndRecoversTheCurrentWeek(String exit) throws Exception {
        String root="/api/v1/weekly-schedule";
        calendarAt("2026-11-09T00:00:00Z");
        var view=node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",7,"routineId",routine)))),csrf));
        for(int i=0;i<2;i++)view=node(browser.send("POST",root+"/presets",json(Map.of("dataGeneration","0",
                "expectedStateVersion",view.get("stateVersion").asString())),csrf));
        String a=view.get("presets").get(0).get("id").asString();
        String b=view.get("presets").get(1).get("id").asString();
        String c=view.get("presets").get(2).get("id").asString();
        var on=node(browser.send("PUT",root+"/rotation",json(Map.of("dataGeneration","0",
                "expectedStateVersion",view.get("stateVersion").asString(),"autoEnabled",true,
                "presets",List.of(Map.of("id",a,"rotationIncluded",true),Map.of("id",b,"rotationIncluded",true),
                        Map.of("id",c,"rotationIncluded",true)))),csrf));
        calendarAt("2026-11-15T14:00:00Z");
        var input=startBody();input.put("startedAt","2026-11-15T14:00:00Z");input.put("workoutDate","2026-11-15");
        var started=node(start(input));
        var snapshot=JSON.treeToValue(started.get("snapshot").get("state"),State.class);
        var initial=row();
        assertThat(initial.get("schedule_version_at_start")).isEqualTo(1L);

        var rotation=app.getBean(WeeklyScheduleRotation.class);
        calendarAt("2026-11-15T15:00:00Z");
        rotation.runBatch();
        assertThat(node(browser.get(root))).isEqualTo(on);
        assertThat(row()).isEqualTo(initial);
        if(exit.equals("FINISH")) {
            var finish=finishBody(1,snapshot);finish.put("endedAt","2026-11-15T14:59:00Z");
            node(sendFinish(finish));
        } else {
            calendarAt(exit.equals("MULTI_WEEK")?"2026-11-22T16:00:00Z":"2026-11-16T14:00:00Z");
            rotation.runBatch();
            assertThat(node(browser.get(root))).isEqualTo(on);
            app.getBean(WorkoutSessionService.class).expireBatch();
            assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");
        }

        rotation.runBatch();
        var after=node(browser.get(root));
        assertThat(after.get("activePresetId").asString()).isEqualTo(exit.equals("MULTI_WEEK")?c:b);
        assertThat(after.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(row().get("initial_plan_snapshot")).isEqualTo(initial.get("initial_plan_snapshot"));
        assertThat(row().get("schedule_version_at_start")).isEqualTo(1L);
    }

    @Test void activeSourceAndScheduleNoopsKeepVersionsAndStaleVersionsStillFail() throws Exception {
        var guideBefore = saveGuide();
        var assigned=List.of(Map.of("dayOfWeek",1,"routineId",routine));
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",assigned)),csrf));
        initialState();var original=row();var input=updateRoutine();input.put("name","session source");
        node(browser.send("PUT",routinePath(),json(input),csrf));assertThat(routineVersion()).isZero();
        input.put("expectedVersion","1");error(browser.send("PUT",routinePath(),json(input),csrf),409,"ROUTINE_VERSION_CONFLICT");
        assertThat(node(browser.send("PUT",schedulePath(),json(scheduleBody("1",assigned)),csrf)).get("appliedScheduleVersion").asString()).isEqualTo("1");
        error(browser.send("PUT",schedulePath(),json(scheduleBody("0",assigned)),csrf),409,"PRESET_VERSION_CONFLICT");
        error(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf),409,"ACTIVE_SESSION_EXISTS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,owner.id())).isEqualTo(1);
        assertThat(row()).isEqualTo(original);
        node(finish(1,initialState()));
        assertThat(node(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf)).get("presets").get(0).get("assignments").isEmpty()).isTrue();
        assertThat(guideRow()).isEqualTo(guideBefore);
    }

    @Test void activeSourceDoesNotBlockManagingAnUnrelatedRoutine() throws Exception {
        initialState();var original=row();UUID other=UUID.randomUUID(),activity=UUID.randomUUID();
        var create=new LinkedHashMap<String,Object>(Map.of("id",other,"dataGeneration","0","name","other","weightPlacements",List.of(),"cardioPlacements",List.of(Map.of("id",activity,"plan",cardioPlan()))));
        node(browser.send("POST","/api/v1/routines",json(create),csrf));
        var target=cardioPlan();target.put("targetSeconds",1200);
        node(browser.send("PUT","/api/v1/routines/"+other,json(Map.of("dataGeneration","0","expectedVersion","0","name","other","weightPlacements",List.of(),"cardioPlacements",List.of(Map.of("mode","EXISTING","id",activity,"plan",target)),"weightApprovals",List.of())),csrf));
        assertThat(browser.send("DELETE","/api/v1/routines/"+other,json(Map.of("dataGeneration","0","expectedVersion","1")),csrf).statusCode()).isEqualTo(204);
        assertThat(row()).isEqualTo(original);
    }

    @Test void activeSessionBlocksDeletingAnotherAssignedRoutineWithoutPartialHistoryOrScheduleChanges() throws Exception {
        UUID other=UUID.randomUUID(),activity=UUID.randomUUID();
        node(browser.send("POST","/api/v1/routines",json(Map.of("id",other,"dataGeneration","0","name","assigned other","weightPlacements",List.of(),"cardioPlacements",List.of(Map.of("id",activity,"plan",cardioPlan())))),csrf));
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",2,"routineId",other)))),csrf));
        initialState();var original=row();var source=jdbc.queryForMap("SELECT * FROM routines WHERE id=?",other);
        var delete=json(Map.of("dataGeneration","0","expectedVersion","0"));
        error(browser.send("DELETE","/api/v1/routines/"+other,delete,csrf),409,"ACTIVE_SESSION_EXISTS");
        assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id=?",other)).isEqualTo(source);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history WHERE routine_id=?",Integer.class,other)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,owner.id())).isEqualTo(1);
        assertThat(row()).isEqualTo(original);
        node(finish(1,initialState()));
        assertThat(browser.send("DELETE","/api/v1/routines/"+other,delete,csrf).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,owner.id())).isEqualTo(2);
    }

    private static void setClock(Instant at) {
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(), at));
    }

    void calendarAt(String at) { setClock(Instant.parse(at)); }
    void reviewDates(){for(int n=0;n<12;n++)app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch();}
    HttpResponse<String> scheduleWithClock(String at,Map<String,Object> body) throws Exception {
        var original=EmailOtpFixtures.CLOCK.instant();var once=new AtomicBoolean();
        // Move the domain clock after normal authentication, without weakening session/OTP policy.
        WorkoutReadFixtures.observer=e->{if(e.before()&&e.sql().contains("FROM users")&&e.sql().contains("FOR UPDATE")&&once.compareAndSet(false,true))calendarAt(at);};
        try{return browser.send("PUT",schedulePath(),json(body),csrf);}
        finally{WorkoutReadFixtures.observer=null;setClock(original);}
    }
    Map<String,Object> daily(String day){return jdbc.queryForMap("SELECT * FROM daily_training_assessments WHERE user_id=? AND workout_date=?::date",owner.id(),day);}
    State startOn(String day) throws Exception {
        // The server refuses a start that lies ahead of its own clock.
        var at=Instant.parse(day+"T03:00:00Z");if(EmailOtpFixtures.CLOCK.instant().isBefore(at))setClock(at);
        var body=startBody();body.put("startedAt",at.toString());body.put("workoutDate",day);
        return JSON.treeToValue(node(start(body)).get("snapshot").get("state"),State.class);
    }
    SetValue calendarSet(State base,String day,int ordinal){return new SetValue(UUID.randomUUID(),base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),ordinal,"60",8,Instant.parse(day+"T03:01:00Z"),new Context("INITIAL_APPROVED",null),null,null);}
    Map<String,Object> finishOn(State base,String day,List<SetValue> sets) throws Exception {
        var body=finishBody(1,state(base,sets,List.of(),List.of(),List.of(),List.of()));body.put("endedAt",day+"T03:30:00Z");node(sendFinish(body));return body;
    }
    @Test void nextDayTwoAmEditCannotErasePriorDayMissAndReviewIsIdempotent() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        calendarAt("2026-11-09T17:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf));reviewDates();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=?",Integer.class,owner.id())).isZero();
        calendarAt("2026-11-09T19:00:00Z");reviewDates();var original=daily("2026-11-09");assertThat(original.get("state")).isEqualTo("MISSED");assertThat(original.get("missed_schedule_version")).isEqualTo(1L);
        reviewDates();assertThat(daily("2026-11-09")).isEqualTo(original);
    }
    @Test void analysisOffPreservesStartFinishDailyReviewAndGeneralStatistics() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        var settings=Map.of("dataGeneration","0","expectedVersion","0","enabled",false,"timeZone","Asia/Seoul");
        assertThat(browser.send("PUT","/api/v1/deload-analysis/settings",json(settings),csrf).statusCode()).isEqualTo(200);
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine),Map.of("dayOfWeek",2,"routineId",routine)))),csrf));
        var base=startOn("2026-11-09");var initial=row().get("initial_plan_snapshot");
        finishOn(base,"2026-11-09",List.of(calendarSet(base,"2026-11-09",1)));
        calendarAt("2026-11-10T19:00:00Z");reviewDates();
        assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");assertThat(daily("2026-11-10").get("state")).isEqualTo("MISSED");
        var overview=node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-09&toDateExclusive=2026-11-11"));
        assertThat(overview.get("statistics").get("summary").get("completedSets").asString()).isEqualTo("1");
        assertThat(row().get("initial_plan_snapshot")).isEqualTo(initial);
        var setting=node(browser.get("/api/v1/deload-analysis"));assertThat(setting.get("enabled").asBoolean()).isFalse();assertThat(setting.get("epoch").asString()).isEqualTo("0");
    }
    @Test void failedStartRollsBackFirstAnalysisTimeZoneAndRetryPreservesAcknowledgement() throws Exception {
        jdbc.execute("CREATE FUNCTION fail_g4_start() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'isolated START failure' USING ERRCODE='23514'; END $$");
        jdbc.execute("CREATE TRIGGER fail_g4_start BEFORE INSERT ON workout_sessions FOR EACH ROW EXECUTE FUNCTION fail_g4_start()");
        try { assertThat(start(startBody()).statusCode()).isEqualTo(500); }
        finally { jdbc.execute("DROP TRIGGER fail_g4_start ON workout_sessions");jdbc.execute("DROP FUNCTION fail_g4_start()"); }
        assertThat(node(browser.get("/api/v1/deload-analysis")).get("version").asString()).isEqualTo("0");
        node(start(startBody()));var bound=node(browser.get("/api/v1/deload-analysis"));assertThat(bound.get("timeZone").asString()).isEqualTo("Asia/Seoul");
        node(start(startBody()));assertThat(node(browser.get("/api/v1/deload-analysis"))).isEqualTo(bound);
    }
    @Test void settingAndStartRaceBindExactlyOneZoneWithoutRewritingSessionClock() throws Exception {
        var go=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var writing=pool.submit(()->{go.await();return browser.send("PUT","/api/v1/deload-analysis/settings",json(Map.of("dataGeneration","0","expectedVersion","0","enabled",false,"timeZone","UTC")),csrf);});
            var starting=pool.submit(()->{go.await();return start(startBody());});go.countDown();
            assertThat(starting.get(20,TimeUnit.SECONDS).statusCode()).isEqualTo(201);int status=writing.get(20,TimeUnit.SECONDS).statusCode();assertThat(status).isIn(200,409);
            var result=node(browser.get("/api/v1/deload-analysis"));assertThat(result.get("version").asString()).isEqualTo("1");assertThat(result.get("epoch").asString()).isEqualTo("0");
            assertThat(result.get("timeZone").asString()).isEqualTo(status==200?"UTC":"Asia/Seoul");assertThat(row().get("started_time_zone")).isEqualTo("Asia/Seoul");
        } finally {go.countDown();}
    }
    @Test void initialAnalysisZoneAndScheduleApplicationRespectTheWinningWrite() throws Exception {
        String analysisPath = "/api/v1/deload-analysis";
        var initial = node(browser.get(analysisPath));
        var settings = json(Map.of("dataGeneration", "0", "expectedVersion", "0", "enabled", true, "timeZone", "America/Los_Angeles"));
        String schedulePath = schedulePath();
        var schedule = json(scheduleBody("0", List.of(Map.of("dayOfWeek", 1, "routineId", routine))));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var autoZone = pool.submit(() -> {
                start.await();
                return browser.send("PUT", analysisPath + "/settings", settings, csrf);
            });
            var applySchedule = pool.submit(() -> {
                start.await();
                return browser.send("PUT", schedulePath, schedule, csrf);
            });
            start.countDown();
            var savedAnalysis = autoZone.get(20, TimeUnit.SECONDS);
            var savedSchedule = applySchedule.get(20, TimeUnit.SECONDS);
            if (savedSchedule.statusCode() == 200) {
                error(savedAnalysis, 409, "DELOAD_VERSION_CONFLICT");
            } else {
                node(savedAnalysis);
                error(savedSchedule, 409, "SCHEDULE_TIME_ZONE_CONFLICT");
            }
            var current = node(browser.get(analysisPath));
            assertThat(current.path("version").asString()).isEqualTo("1");
            assertThat(current.path("epochStartedAt")).isEqualTo(initial.path("epochStartedAt"));
            assertThat(current.path("epoch")).isEqualTo(initial.path("epoch"));
            assertThat(current.path("timeZone").asString())
                    .isEqualTo(savedSchedule.statusCode() == 200 ? "Asia/Seoul" : "America/Los_Angeles");
            assertThat(node(browser.get("/api/v1/weekly-schedule")).path("timeZone")).isEqualTo(current.path("timeZone"));
        } finally {
            start.countDown();
        }
    }
    @Test void sameDayRestCreatesNoMissOrPermanentRestRowsAndRollbackCanCatchUp() throws Exception {
        calendarAt("2026-11-12T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",4,"routineId",routine)))),csrf));
        calendarAt("2026-11-12T06:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf));calendarAt("2026-11-12T19:00:00Z");
        WorkoutReadFixtures.observer=e->{if(e.before()&&e.sql().startsWith("UPDATE workout_calendar_control"))throw new org.springframework.dao.DataAccessResourceFailureException("isolated cursor failure");};
        try{reviewDates();}finally{WorkoutReadFixtures.observer=null;}
        assertThat(jdbc.queryForObject("SELECT reviewed_through FROM workout_calendar_control WHERE user_id=?",java.time.LocalDate.class,owner.id())).isEqualTo(java.time.LocalDate.parse("2026-11-11"));
        reviewDates();assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=?",Integer.class,owner.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT reviewed_through FROM workout_calendar_control WHERE user_id=?",java.time.LocalDate.class,owner.id())).isEqualTo(java.time.LocalDate.parse("2026-11-12"));
    }
    @Test void firstScheduledStartKeepsOriginalPlanAfterFinishAndImmediateReassignment() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var base=startOn("2026-11-09");var frozen=row().get("initial_plan_snapshot");var finished=finishOn(base,"2026-11-09",List.of(calendarSet(base,"2026-11-09",1)));
        node(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf));
        var monday=node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-09&toDateExclusive=2026-11-16")).get("plannedDays").get(0);
        assertThat(monday.get("plan").get("id").asString()).isEqualTo(routine.toString());assertThat(monday.get("plan").get("weightPlacements").get(0).get("setCount").asInt()).isEqualTo(3);
        assertThat(row().get("initial_plan_snapshot")).isEqualTo(frozen);assertThat(daily("2026-11-09").get("first_session_id")).isEqualTo(session);
        calendarAt("2026-11-09T19:00:00Z");reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");
        var revision=daily("2026-11-09").get("revision");node(sendFinish(finished));assertThat(daily("2026-11-09").get("revision")).isEqualTo(revision);assertThat(daily("2026-11-09").get("needs_recheck")).isEqualTo(false);
    }
    @Test void cancellingErasesAWorkoutInProgressAsIfItNeverStarted() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var before=plannedMonday();
        var base=startOn("2026-11-09");
        var recorded=state(base,List.of(calendarSet(base,"2026-11-09",1)),List.of(),List.of(),List.of(),List.of());
        node(save(1,recorded));
        assertThat(plannedMonday().get("achievement").get("displayStatus").asString()).isEqualTo("PENDING");

        var body=cancelBody();
        var stale=new LinkedHashMap<>(body);stale.put("localRevision","0");
        error(cancel(stale),409,"REVISION_STALE");
        var otherDevice=new LinkedHashMap<>(body);otherDevice.put("editorDeviceId",UUID.randomUUID().toString());
        error(cancel(otherDevice),409,"EDITOR_OWNERSHIP_LOST");
        assertThat(row().get("status")).isEqualTo("ACTIVE");

        var cancelled=node(cancel(body));
        assertThat(cancelled.get("status").asString()).isEqualTo("AUTO_CLOSED");
        assertThat(cancelled.get("deletedAt").isNull()).isFalse();
        assertThat(cancelled.get("snapshot").get("state").get("performedSets").size()).isZero();
        assertThat(node(cancel(body))).isEqualTo(cancelled);
        assertThat(row()).containsEntry("version",2L).containsEntry("abandoned_at",null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=? AND deleted_at IS NULL",Integer.class,session)).isZero();

        assertThat(node(browser.get(BASE+"/active")).get("session").isNull()).isTrue();
        assertThat(node(browser.get(BASE+"/closed?view=MONTH&month=2026-11")).get("sessions").size()).isZero();
        var after=plannedMonday();
        assertThat(after.get("status")).isEqualTo(before.get("status"));
        assertThat(after.get("plan")).isEqualTo(before.get("plan"));
        assertThat(after.get("achievement")).isEqualTo(before.get("achievement"));
        error(save(2,recorded),409,"SESSION_DELETED");
        error(sendFinish(finishBody(2,recorded)),409,"SESSION_DELETED");

        calendarAt("2026-11-09T19:00:00Z");reviewDates();
        assertThat(daily("2026-11-09")).containsEntry("state","MISSED").containsEntry("first_session_id",null);
    }
    @Test void aWorkoutStartedAfterACancelledOneIsAssessedNormally() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        startOn("2026-11-09");node(cancel(cancelBody()));
        session=UUID.randomUUID();var again=startOn("2026-11-09");
        var sets=List.of(calendarSet(again,"2026-11-09",1),calendarSet(again,"2026-11-09",2),calendarSet(again,"2026-11-09",3));
        finishOn(again,"2026-11-09",sets);
        // The planned cardio is left out, so the second workout itself is a partial result.
        assertThat(plannedMonday().get("achievement").get("displayStatus").asString()).isEqualTo("PARTIAL");
        assertThat(daily("2026-11-09").get("first_session_id")).isEqualTo(session);
        error(cancel(cancelBody()),409,"SESSION_NOT_ACTIVE");
    }
    @Test void growthStartsAtTheHeaviestSetOfAPlacementsFirstClosedWorkout() throws Exception {
        String growth="/api/v1/statistics/growth/exercises",history=growth+"/"+exercise+"?period=all&timeZone=UTC";
        calendarAt("2026-11-09T00:00:00Z");
        startOn("2026-11-09");node(cancel(cancelBody()));
        error(browser.get(history),404,"GROWTH_EXERCISE_NOT_FOUND");

        session=UUID.randomUUID();var first=startOn("2026-11-09");
        error(browser.get(history),404,"GROWTH_EXERCISE_NOT_FOUND");
        var item=first.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        var heavier=new SetValue(UUID.randomUUID(),item,2,"62.5",8,Instant.parse("2026-11-09T03:05:00Z"),new Context("INITIAL_APPROVED",null),null,null);
        finishOn(first,"2026-11-09",List.of(calendarSet(first,"2026-11-09",1),heavier));
        var firstSession=session;
        calendarAt("2026-11-10T00:00:00Z");session=UUID.randomUUID();var second=startOn("2026-11-10");
        finishOn(second,"2026-11-10",List.of(calendarSet(second,"2026-11-10",1)));

        var points=node(browser.get(history)).get("points");
        assertThat(points.size()).isOne();
        var start=points.get(0);
        assertThat(start.get("source").asString()).isEqualTo("FIRST_WORKOUT");
        assertThat(start.get("performedWeightKg").asString()).isEqualTo("62.5");
        assertThat(start.get("previousWeightKg").isNull()&&start.get("approvedWeightKg").isNull()).isTrue();
        assertThat(start.get("occurredAt").asString()).isEqualTo("2026-11-09T03:01:00Z");
        assertThat(start.get("sessionId").asString()).isEqualTo(firstSession.toString());
        var found=node(browser.get(growth+"?period=all&timeZone=UTC")).get("exercises");
        assertThat(found.size()).isOne();
        assertThat(found.get(0).get("lastApprovalAt").isNull()).isTrue();
    }
    private JsonNode plannedMonday() throws Exception {
        return node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-09&toDateExclusive=2026-11-16")).get("plannedDays").get(0);
    }
    private Map<String,Object> cancelBody() {
        var current=row();
        return new LinkedHashMap<>(Map.of("dataGeneration","0","expectedVersion",current.get("version").toString(),"editorDeviceId",current.get("editor_device_id").toString(),
                "writerEpoch",current.get("writer_epoch").toString(),"localRevision",current.get("local_revision").toString(),"confirm",true));
    }
    private HttpResponse<String> cancel(Map<String,Object> body) throws Exception { return browser.send("POST",path()+"/abandon",json(body),csrf); }
    @Test void swappingPastWeekdayKeepsTheCompletedFactsAndAddsOneAppliedVersion() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT", schedulePath(), json(scheduleBody("0", List.of(
                Map.of("dayOfWeek", 1, "routineId", routine), Map.of("dayOfWeek", 3, "routineId", routine)))), csrf));
        var started = startOn("2026-11-09");
        finishOn(started, "2026-11-09", List.of(calendarSet(started, "2026-11-09", 1)));
        var before = row();
        var sets = jdbc.queryForList("SELECT to_jsonb(p)::text FROM performed_sets p WHERE session_id=? ORDER BY id", String.class, session);
        assertThat(sets).hasSize(1);
        calendarAt("2026-11-10T03:00:00Z");
        var swap = new LinkedHashMap<>(scheduleBody("1", List.of(
                Map.of("dayOfWeek", 3, "routineId", routine), Map.of("dayOfWeek", 5, "routineId", routine))));
        swap.put("swapWeekStart", "2026-11-09");
        var saved = node(browser.send("PUT", schedulePath(), json(swap), csrf));
        assertThat(saved.at("/presets/0/assignments/0/dayOfWeek").asInt()).isEqualTo(3);
        assertThat(saved.at("/presets/0/assignments/1/dayOfWeek").asInt()).isEqualTo(5);
        assertThat(saved.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(row()).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT to_jsonb(p)::text FROM performed_sets p WHERE session_id=? ORDER BY id", String.class, session)).isEqualTo(sets);
        error(browser.send("PUT", schedulePath(), json(swap), csrf), 409, "PRESET_VERSION_CONFLICT");
        swap.put("expectedPresetVersion", "2");
        swap.put("swapWeekStart", "2026-11-16");
        error(browser.send("PUT", schedulePath(), json(swap), csrf), 409, "SCHEDULE_WEEK_CONFLICT");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void startAndWeekSwapSerializeWithIndependentOrigins(boolean startFirst) throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT", schedulePath(), json(scheduleBody("0", List.of(Map.of("dayOfWeek", 1, "routineId", routine)))), csrf));
        String path = schedulePath();
        var swappedBody = new LinkedHashMap<>(scheduleBody("1", List.of(Map.of("dayOfWeek", 5, "routineId", routine))));
        swappedBody.put("swapWeekStart", "2026-11-09");
        String swap = json(swappedBody);
        calendarAt("2026-11-09T03:00:00Z");
        var start = startBody();
        start.put("startedAt", "2026-11-09T03:00:00Z");
        start.put("workoutDate", "2026-11-09");
        Callable<HttpResponse<String>> starting = () -> start(start);
        Callable<HttpResponse<String>> swapping = () -> browser.send("PUT", path, swap, csrf);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var observed = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (!event.before() && sql.contains("from users ") && sql.contains("for update") && observed.compareAndSet(false, true)) {
                locked.countDown();
                await(release);
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(startFirst ? starting : swapping);
            try {
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var second = pool.submit(startFirst ? swapping : starting);
                assertLockWait("users");
                release.countDown();
                var started = (startFirst ? first : second).get(15, TimeUnit.SECONDS);
                var saved = (startFirst ? second : first).get(15, TimeUnit.SECONDS);
                assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
                assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
                assertThat(row().get("schedule_version_at_start")).isEqualTo(startFirst ? 1L : 2L);
                assertThat(node(started).get("status").asString()).isEqualTo("ACTIVE");
                assertThat(node(saved).at("/presets/0/assignments/0/dayOfWeek").asInt()).isEqualTo(5);
            } finally {
                release.countDown();
            }
        } finally {
            WorkoutReadFixtures.observer = null;
        }
    }

    @Test void activeDateIsDeferredAndExistingExpiryWakesTheSameDateWithoutRewritingItsOrigin() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        startOn("2026-11-09");var frozen=row().get("initial_plan_snapshot");calendarAt("2026-11-09T19:00:00Z");reviewDates();
        assertThat(daily("2026-11-09").get("state")).isEqualTo("PENDING_ACTIVE");assertThat(daily("2026-11-09").get("first_missed_at")).isNull();
        calendarAt("2026-11-10T03:00:00Z");app.getBean(WorkoutSessionService.class).expireBatch();reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("MISSED");assertThat(row().get("initial_plan_snapshot")).isEqualTo(frozen);
    }
    @Test void concurrentExpiryWaitsForTheReviewOwnerLockAndWakesTheDateAfterCommit() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var base=startOn("2026-11-09");node(save(1,state(base,List.of(calendarSet(base,"2026-11-09",1)),List.of(),List.of(),List.of(),List.of())));
        calendarAt("2026-11-10T03:00:00Z");
        // Restrict this barrier to its own account in the disposable shared fixture DB.
        jdbc.update("UPDATE workout_calendar_control SET reviewed_through=greatest(reviewed_through,'2026-11-10'::date) WHERE user_id<>?",owner.id());
        jdbc.update("UPDATE daily_training_assessments SET needs_recheck=false WHERE user_id<>?",owner.id());
        jdbc.update("UPDATE workout_sessions SET last_workout_synced_at='2026-11-10T00:00:00Z' WHERE user_id<>? AND status='ACTIVE'",owner.id());
        var once=new AtomicBoolean();var ownerAttempted=new CountDownLatch(1);var expiry=new AtomicReference<Future<Integer>>();
        try(var pool=Executors.newSingleThreadExecutor()){
            WorkoutReadFixtures.observer=e->{
                if(e.before()&&e.sql().equals("SELECT data_generation FROM users WHERE id=? FOR SHARE"))ownerAttempted.countDown();
                if(e.before()&&e.sql().contains("SELECT ws.id, ws.workout_date, ws.initial_plan_snapshot::text")&&once.compareAndSet(false,true)){
                    try{
                        assertThat(e.connection().getTransactionIsolation()).isEqualTo(java.sql.Connection.TRANSACTION_READ_COMMITTED);
                        expiry.set(pool.submit(()->app.getBean(WorkoutSessionService.class).expireBatch()));
                        assertThat(ownerAttempted.await(5,TimeUnit.SECONDS)).isTrue();assertThat(expiry.get().isDone()).isFalse();
                    }catch(Exception failure){throw new IllegalStateException(failure);}
                }
            };
            try{
                app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch();
                assertThat(once).isTrue();assertThat(daily("2026-11-09").get("state")).isEqualTo("PENDING_ACTIVE");
                assertThat(expiry.get().get(10,TimeUnit.SECONDS)).isEqualTo(1);
            }finally{WorkoutReadFixtures.observer=null;}
        }
        assertThat(daily("2026-11-09").get("needs_recheck")).isEqualTo(true);assertThat(daily("2026-11-09").get("next_check_at")).isNull();
        reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");assertThat(daily("2026-11-09").get("first_missed_at")).isNull();
    }
    @Test void lateFactsAfterDelayedRotationKeepFirstMissThroughCorrectionDeletionAndRecovery() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        var first=node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var on=enableRotationWithBlankPreset(first);
        calendarAt("2026-11-09T19:00:00Z");reviewDates();var missed=daily("2026-11-09").get("first_missed_at");
        assertThat(missed).isNotNull();
        calendarAt("2026-11-16T03:00:00Z");
        app.getBean(WeeklyScheduleRotation.class).runBatch();
        var rotated=node(browser.get("/api/v1/weekly-schedule"));
        assertThat(rotated.get("activePresetId")).isEqualTo(on.get("presets").get(1).get("id"));
        assertThat(rotated.get("appliedAt").asString()).isEqualTo("2026-11-16T03:00:00Z");
        var base=startOn("2026-11-09");reviewDates();
        assertThat(row().get("schedule_version_at_start")).isEqualTo(1L);
        assertThat(daily("2026-11-09").get("missed_schedule_version")).isEqualTo(1L);
        assertThat(daily("2026-11-09").get("state")).isEqualTo("PENDING_ACTIVE");
        assertThat(daily("2026-11-09").get("first_missed_at")).isEqualTo(missed);
        assertThatThrownBy(()->jdbc.update("UPDATE daily_training_assessments SET first_session_id=? WHERE user_id=? AND workout_date='2026-11-09'",session,owner.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        var fact=calendarSet(base,"2026-11-09",1);var second=calendarSet(base,"2026-11-09",2);finishOn(base,"2026-11-09",List.of(fact,second));reviewDates();
        assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");assertThat(daily("2026-11-09").get("first_missed_at")).isEqualTo(missed);
        node(patchRecords(List.of(),List.of(),List.of(fact.id()),List.of()));reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");
        var revision=daily("2026-11-09").get("revision");node(browser.get(path()));reviewDates();assertThat(daily("2026-11-09").get("revision")).isEqualTo(revision);
        node(browser.send("DELETE",path(),json(recordScope()),csrf));reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("MISSED");assertThat(daily("2026-11-09").get("first_missed_at")).isEqualTo(missed);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void actualOffScheduleOrRestDayPartialFactsArePreservedWithoutFillingThePlannedRoutine(boolean planned) throws Exception {
        calendarAt("2026-11-09T00:00:00Z");UUID other=UUID.randomUUID();
        node(browser.send("POST","/api/v1/routines",json(Map.of("id",other,"dataGeneration","0","name","other plan","weightPlacements",List.of(),"cardioPlacements",List.of(Map.of("id",UUID.randomUUID(),"plan",cardioPlan())))),csrf));
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",planned?List.of(Map.of("dayOfWeek",1,"routineId",other)):List.of())),csrf));
        var base=startOn("2026-11-09");finishOn(base,"2026-11-09",List.of(calendarSet(base,"2026-11-09",1)));calendarAt("2026-11-09T19:00:00Z");
        try(var pool=Executors.newFixedThreadPool(2)){var one=pool.submit(()->app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch());var two=pool.submit(()->app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch());one.get(15,TimeUnit.SECONDS);two.get(15,TimeUnit.SECONDS);}
        reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");assertThat(daily("2026-11-09").get("first_missed_at")).isNull();
        var data=node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-09&toDateExclusive=2026-11-16"));assertThat(data.get("statistics").get("summary").get("completedSets").asString()).isEqualTo("1");
        var day = data.get("plannedDays").get(0);
        assertThat(day.get("status").asString()).isEqualTo(planned ? "PLANNED" : "REST");
        assertThat(day.at("/achievement/plannedExercises").asInt()).isEqualTo(planned ? 1 : 0);
        assertThat(day.at("/achievement/completedExercises").asInt()).isZero();
        assertThat(day.at("/achievement/selectedSessionId").isNull()).isTrue();
    }
    @Test void missingPlanEvidenceDefersInsteadOfInventingZero() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        // Missing historical evidence fixture, only in this disposable DB.
        jdbc.update("DELETE FROM routine_plan_history WHERE routine_id=?",routine);calendarAt("2026-11-09T19:00:00Z");reviewDates();
        assertThat(daily("2026-11-09").get("state")).isEqualTo("UNKNOWN");assertThat(daily("2026-11-09").get("first_missed_at")).isNull();
    }
    @Test void actualCardioBelowItsGoalStillCountsAsPerformanceInsteadOfAnEmptyWorkout() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        var base=startOn("2026-11-09");UUID activity=base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        var cardioFact=new Cardio(UUID.randomUUID(),activity,"COMPLETED",Instant.parse("2026-11-09T03:01:00Z"),Instant.parse("2026-11-09T03:02:00Z"),new CardioValue(60000L,60000L,false,null,null));
        var body=finishBody(1,state(base,List.of(),List.of(cardioFact),List.of(),List.of(),List.of()));body.put("endedAt","2026-11-09T03:30:00Z");node(sendFinish(body));
        calendarAt("2026-11-09T19:00:00Z");reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("PERFORMED");assertThat(daily("2026-11-09").get("first_missed_at")).isNull();
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"2026-11-10T07:59:00Z,2026-11-09","2026-11-10T08:01:00Z,2026-11-10","2026-11-10T11:30:00Z,2026-11-10"})
    void storedCalendarAndDeviceZoneKeepTheOriginalStartDateAcrossMidnight(String started,String day) throws Exception {
        calendarAt("2026-11-09T00:00:00Z");
        node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine),Map.of("dayOfWeek",2,"routineId",routine)))),csrf));
        calendarAt("2026-11-10T12:00:00Z");var body=startBody();body.put("startedAt",started);body.put("startedTimeZone","America/Los_Angeles");body.put("workoutDate",day);
        var startedNode=node(start(body));var base=JSON.treeToValue(startedNode.get("snapshot").get("state"),State.class);
        var frozen=row().get("initial_plan_snapshot");var finish=finishBody(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of()));finish.put("endedAt",Instant.parse(started).plusSeconds(120).toString());node(sendFinish(finish));
        assertThat(row().get("workout_date").toString()).isEqualTo(day);assertThat(row().get("initial_plan_snapshot")).isEqualTo(frozen);
        assertThat(daily(day).get("first_session_id")).isEqualTo(session);assertThat(row().get("schedule_version_at_start")).isEqualTo(1L);
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET schedule_version_at_start=NULL WHERE id=?",session)).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void ownerLockCrossingMidnightUsesPostLockDateAndDoesNotMoveThePreviousDay() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        calendarAt("2026-11-09T14:59:59Z");
        // A transaction begins before midnight and obtains its owner lock after midnight.
        node(scheduleWithClock("2026-11-09T15:00:01Z",scheduleBody("1",List.of())));
        assertThat(jdbc.queryForObject("SELECT effective_from FROM weekly_schedule_versions WHERE user_id=? AND version=2",java.time.LocalDate.class,owner.id())).isEqualTo(java.time.LocalDate.parse("2026-11-10"));
        calendarAt("2026-11-09T19:00:00Z");reviewDates();assertThat(daily("2026-11-09").get("state")).isEqualTo("MISSED");assertThat(daily("2026-11-09").get("missed_schedule_version")).isEqualTo(1L);
    }
    @Test void realReviewJobCatchesUpPersistedDatesWhenAnApplicationStarts() throws Exception {
        calendarAt("2026-11-09T00:00:00Z");node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));calendarAt("2026-11-09T19:00:00Z");
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        try(var restarted=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,WorkoutReadFixtures.class).web(WebApplicationType.NONE)
            .run("--spring.profiles.active=local,integration","--spring.datasource.url="+POSTGRES.getJdbcUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
                "--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false","--GOOGLE_OIDC_ENABLED=false","--overload.workout.review.enabled=true","--overload.workout.review.delay-ms=25","--spring.session.jdbc.cleanup-cron=-","--logging.level.root=WARN","--spring.main.banner-mode=off")){
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(System.nanoTime()<end&&jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND state='MISSED'",Integer.class,owner.id())==0)Thread.sleep(20);
            assertThat(daily("2026-11-09").get("state")).isEqualTo("MISSED");
        }
    }
    @Test void savedClockPrecisionAndVersionOrderAreExactAndBackwardWritesFailClosed() throws Exception {
        calendarAt("2026-11-09T00:00:00.999999999Z");var first=node(browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf));
        assertThat(first.get("appliedAt").asString()).isEqualTo("2026-11-09T00:00:00.999999Z");
        node(browser.send("PUT",schedulePath(),json(scheduleBody("1",List.of())),csrf));
        assertThat(jdbc.queryForList("SELECT recorded_at FROM weekly_schedule_versions WHERE user_id=?",Object.class,owner.id()).stream().distinct().count()).isEqualTo(1);
        error(scheduleWithClock("2026-11-08T23:59:59Z",scheduleBody("2",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),409,"WRITE_CONFLICT");
        assertThat(jdbc.queryForObject("SELECT max(version) FROM weekly_schedule_versions WHERE user_id=?",Long.class,owner.id())).isEqualTo(2L);
        assertThat(browser.send("PUT","/api/v1/weekly-schedule",json(scheduleBody("2",List.of())),csrf).statusCode()).isEqualTo(405);
        calendarAt("2026-11-09T19:00:00Z");reviewDates();
        error(scheduleWithClock("2026-11-09T14:59:59Z",scheduleBody("2",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),409,"WRITE_CONFLICT");
    }

    @Test void insertFailureRollsBackWithoutChangingSourceOrProvisioningAnything() throws Exception {
        var source = jdbc.queryForMap("SELECT * FROM routines WHERE id=?", routine);
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().toLowerCase(Locale.ROOT).startsWith("insert into workout_sessions"))
                throw new org.springframework.dao.DataAccessResourceFailureException("isolated failure");
        };
        try { error(start(startBody()), 503, "WORKOUT_DATA_UNAVAILABLE"); } finally { WorkoutReadFixtures.observer = null; }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, owner.id())).isZero();
        assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id=?", routine)).isEqualTo(source);
        assertThat(start(startBody()).statusCode()).isEqualTo(201);
    }

    @Test void counterOverflowRollsBackTakeoverAndLargeGenerationIsExact() throws Exception {
        node(start(startBody())); jdbc.update("UPDATE workout_sessions SET writer_epoch=?,version=? WHERE id=?", Long.MAX_VALUE, Long.MAX_VALUE, session);
        var before = row();
        error(browser.send("POST", path() + "/takeover", json(takeoverBody(UUID.randomUUID(), Long.toString(Long.MAX_VALUE))), csrf), 409, "WRITE_CONFLICT");
        assertThat(row()).isEqualTo(before);
        // Isolated reset fixture only, not a product reset endpoint or developer database mutation.
        jdbc.update("DELETE FROM session_exercises WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM daily_training_assessments WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM workout_calendar_control WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM workout_sessions WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM weekly_schedule_versions WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM routine_plan_history WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM routine_weight_placements WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM routine_cardio_placements WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM routines WHERE user_id=?", owner.id());
        jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?", owner.id());
        WeeklyPresetFixtures.clear(jdbc, owner.id());
        jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", owner.id()); jdbc.update("UPDATE users SET data_generation=9007199254740993 WHERE id=?", owner.id());
        app.getBean(com.overload.overload_server.deload.DeloadAnalysisRepository.class).initializeWorkoutGeneration(owner.id(),9007199254740993L);
        error(start(startBody()), 409, "DATA_GENERATION_MISMATCH");
        assertThat(node(browser.get(BASE + "/active")).get("dataGeneration").asString()).isEqualTo("9007199254740993");
        error(browser.get(path()), 404, "SESSION_NOT_FOUND");
        String generation = "9007199254740993";
        exercise = UUID.randomUUID(); routine = UUID.randomUUID(); placement = UUID.randomUUID(); cardio = UUID.randomUUID(); session = UUID.randomUUID();
        exercise = CatalogFixtures.reviewedExercise(jdbc);
        var source = routineBody(); source.put("dataGeneration", generation);
        assertThat(browser.send("POST", "/api/v1/routines", json(source), csrf).statusCode()).isEqualTo(201);
        var input = startBody(); input.put("dataGeneration", generation);
        assertThat(node(start(input)).get("dataGeneration").asString()).isEqualTo(generation);
        var second = new LinkedHashMap<>(input); second.put("id", UUID.randomUUID());
        error(start(second), 409, "ACTIVE_SESSION_EXISTS");
    }

    @Test void startSharesOneReadCommittedJpaJdbcTransactionWithoutMaterializingPlannedSets() throws Exception {
        var update = updateRoutine();
        update.put("weightPlacements", List.of(equipment(Map.of("mode", "EXISTING", "id", placement, "setCount", 100,
                "minReps", 1, "maxReps", 999))));
        assertThat(browser.send("PUT", routinePath(), json(update), csrf).statusCode()).isEqualTo(200);
        var backends = new HashSet<Integer>(); var transactions = new HashSet<Long>();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (event.before() && !sql.contains("auth_device_sessions")
                    && (sql.contains("from users") || sql.contains("from routines ") || sql.startsWith("insert into workout_sessions"))) {
                try (var statement = event.connection().createStatement(); var result = statement.executeQuery("SELECT pg_backend_pid(),txid_current(),current_setting('transaction_isolation')")) {
                    result.next(); backends.add(result.getInt(1)); transactions.add(result.getLong(2));
                    assertThat(result.getString(3)).isEqualTo("read committed");
                    assertThat(event.connection().isReadOnly()).isFalse();
                } catch (java.sql.SQLException failure) { throw new IllegalStateException(failure); }
            }
        };
        JsonNode plan;
        try { plan = node(start(startBody())).get("initialPlan"); } finally { WorkoutReadFixtures.observer = null; }
        assertThat(backends).hasSize(1); assertThat(transactions).hasSize(1);
        assertThat(plan.get("weightExercises").size()).isEqualTo(1);
        assertThat(plan.get("weightExercises").get(0).get("setCount").asInt()).isEqualTo(100);
        assertThat(row().get("initial_plan_snapshot").toString().length()).isLessThan(2000);
    }

    @Test void failedTakeoverFlushRollsBackDeviceEpochAndCountersTogether() throws Exception {
        node(start(startBody())); var before = row();
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().toLowerCase(Locale.ROOT).startsWith("update workout_sessions"))
                throw new org.springframework.dao.DataAccessResourceFailureException("isolated takeover failure");
        };
        try { error(browser.send("POST", path() + "/takeover", json(takeoverBody(UUID.randomUUID(), "0")), csrf), 503, "WORKOUT_DATA_UNAVAILABLE"); }
        finally { WorkoutReadFixtures.observer = null; }
        assertThat(row()).isEqualTo(before);
    }

    @Test void generationResetWaitsForStartOwnerLockAndOldRequestCannotCrossTheBoundary() throws Exception {
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1); var observed = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            String sql = event.sql().toLowerCase(Locale.ROOT);
            if (!event.before() && sql.contains("from routines ") && sql.contains("for share") && observed.compareAndSet(false, true)) {
                locked.countDown(); await(release);
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var starting = executor.submit(() -> start(startBody()));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var reset = executor.submit(() -> {
                // Separate test-only reset transaction, entirely inside this disposable database.
                var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var isolated = new JdbcTemplate(source);
                new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.support.JdbcTransactionManager(source))
                        .executeWithoutResult(status -> {
                            isolated.queryForObject("SELECT data_generation FROM users WHERE id=? FOR UPDATE", Long.class, owner.id());
                            isolated.update("DELETE FROM session_exercises WHERE user_id=?", owner.id());
                            for (String table : List.of("deload_weekly_assessments","deload_analysis_versions","daily_training_assessments", "workout_calendar_control", "workout_sessions", "weekly_schedule_versions", "routine_plan_history", "routine_weight_placements", "routine_cardio_placements", "routines", "user_workout_settings"))
                                isolated.update("DELETE FROM " + table + " WHERE user_id=?", owner.id());
                            WeeklyPresetFixtures.clear(isolated, owner.id());
                            isolated.update("UPDATE users SET data_generation=1 WHERE id=?", owner.id());
                        });
            });
            try { assertLockWait("users"); } finally { release.countDown(); }
            assertThat(starting.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
            reset.get(15, TimeUnit.SECONDS);
        } finally { release.countDown(); WorkoutReadFixtures.observer = null; }
        error(start(startBody()), 409, "DATA_GENERATION_MISMATCH");
        assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, owner.id())).isZero();
    }

    @Test void snapshotStoresFactsAndInitialPlanSurvivesCorrectionsAndNoOpRevisions() throws Exception {
        var base = initialState(); var initial = node(browser.get(path())).get("initialPlan");
        var set = set(base, UUID.randomUUID(), 4, "60", 9, new Context("INITIAL_APPROVED", null));
        var result = completedCardio(base, UUID.randomUUID());
        var value = state(base, List.of(set), List.of(result), List.of(), List.of(), List.of());
        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(1));
        var ack = node(save(1, value)); assertThat(ack.get("duplicate").asBoolean()).isFalse();
        assertThat(ack.get("acceptedLocalRevision").asString()).isEqualTo("1");
        var saved = row(); assertThat(saved.get("last_workout_synced_at")).isNotEqualTo(saved.get("created_at"));
        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(1));
        assertThat(node(save(1, value)).get("duplicate").asBoolean()).isTrue(); assertThat(row()).isEqualTo(saved);
        var reordered = new State(value.sessionExercises().reversed(), value.appliedPlan(), value.performedSets(), value.cardioResults(), value.deletedPerformedSetIds(), value.deletedCardioResultIds(), value.approvalRequests());
        assertThat(node(save(1, reordered)).get("duplicate").asBoolean()).isTrue(); assertThat(row()).isEqualTo(saved);
        assertThat(node(save(2, value)).get("duplicate").asBoolean()).isFalse();
        assertThat(row().get("last_workout_synced_at")).isEqualTo(saved.get("last_workout_synced_at"));
        assertThat(row().get("last_snapshot_saved_at")).isNotEqualTo(saved.get("last_snapshot_saved_at"));
        var detail = node(browser.get(path())); assertThat(detail.get("initialPlan")).isEqualTo(initial);
        assertThat(detail.get("snapshot").get("state").get("performedSets").get(0).get("ordinal").asInt()).isEqualTo(4);
        assertThat(detail.get("snapshot").get("recordedContexts").get(0).get("approvedWeightKgAtRecording").asString()).isEqualTo("60");
        var changed = new SetValue(set.id(), set.sessionExerciseId(), 4, "61.25", 11, set.completedAt(), set.weightContext(),null,null);
        var corrected = new Cardio(result.id(), result.sessionActivityId(), result.status(), result.startedAt(), result.occurredAt(), new CardioValue(60000L, 55000L, true, "0.5", 125));
        node(save(3, state(base, List.of(changed), List.of(corrected), List.of(), List.of(), List.of())));
        assertThat(count("record_change_events")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT before_value->>'weightKg' FROM record_change_events WHERE record_id=?", String.class, set.id())).isEqualTo("60");
        assertThat(node(browser.get(path())).get("initialPlan")).isEqualTo(initial);
    }

    @Test void snapshotMissingFactsIsRejectedAndExplicitDeletionCannotResurrect() throws Exception {
        var guideBefore = saveGuide();
        var base = initialState(); var set = set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null));
        var cardioResult = completedCardio(base, UUID.randomUUID());
        var full = state(base, List.of(set), List.of(cardioResult), List.of(), List.of(), List.of()); node(save(1, full));
        var before = row(); error(save(2, base), 422, "SNAPSHOT_INCOMPLETE"); assertThat(row()).isEqualTo(before);
        var removedPlan = new Plan(2, List.of(), base.appliedPlan().cardioActivities());
        var stillPerformed = new State(base.sessionExercises(), removedPlan, List.of(set), List.of(cardioResult), List.of(), List.of(), List.of());
        error(save(2, stillPerformed), 422, "PERFORMED_EXERCISE_IN_USE");
        var deleted = new State(base.sessionExercises(), removedPlan, List.of(), List.of(), List.of(set.id()), List.of(cardioResult.id()), List.of());
        node(save(2, deleted)); assertThat(count("record_change_events")).isEqualTo(2);
        assertThat(guideRow()).isEqualTo(guideBefore);
        var tombstones = node(browser.get(path())).get("snapshot").get("state");
        assertThat(tombstones.get("deletedPerformedSetIds").get(0).asString()).isEqualTo(set.id().toString());
        error(save(3, full), 422, "RECORD_DELETED");
        var replacement = set(base, UUID.randomUUID(), 1, "60", 10, set.weightContext());
        node(save(3, state(base, List.of(replacement), List.of(), List.of(set.id()), List.of(cardioResult.id()), List.of())));
        assertThat(count("performed_sets")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=? AND deleted_at IS NULL", Integer.class, session)).isEqualTo(1);
    }

    @Test void snapshotCannotChangeCompletionOrdinalOrApprovalContextAndRejectsClockContradictions() throws Exception {
        var base = initialState(); var set = set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null));
        node(save(1, state(base, List.of(set), List.of(), List.of(), List.of(), List.of())));
        for (var changed : List.of(new SetValue(set.id(), set.sessionExerciseId(), 2, "60", 8, set.completedAt(), set.weightContext(),null,null),
                new SetValue(set.id(), set.sessionExerciseId(), 1, "60", 8, set.completedAt().plusSeconds(1), set.weightContext(),null,null),
                new SetValue(set.id(), set.sessionExerciseId(), 1, "60", 8, set.completedAt(), new Context("TODAY_ONLY", null),null,null))) {
            error(save(2, state(base, List.of(changed), List.of(), List.of(), List.of(), List.of())), 422, "IMMUTABLE_RECORD_CONTEXT");
        }
        var early = new SetValue(UUID.randomUUID(), set.sessionExerciseId(), 2, "60", 8, java.time.Instant.parse("2026-10-31T15:59:59Z"), set.weightContext(),null,null);
        error(save(2, state(base, List.of(set, early), List.of(), List.of(), List.of(), List.of())), 422, "CLOCK_CONTEXT_INVALID");
        var c = completedCardio(base, UUID.randomUUID());
        var impossible = new Cardio(c.id(), c.sessionActivityId(), c.status(), c.occurredAt(), c.startedAt(), c.result());
        error(save(2, state(base, List.of(set), List.of(impossible), List.of(), List.of(), List.of())), 422, "CLOCK_CONTEXT_INVALID");
        assertThat(count("performed_sets")).isEqualTo(1); assertThat(count("record_change_events")).isZero();
    }

    @Test void sequentialApprovalsInOneUploadAndAfterLostAckPreserveEveryIntent() throws Exception {
        var base = initialState(); var first = approval(base, 1, null, 0, "60", "62.5");
        var second = approval(base, 2, first.id(), 0, "62.5", "65");
        var set = set(base, UUID.randomUUID(), 1, "65", 10, new Context("APPROVAL_REQUEST", second.id()));
        var one = state(base, List.of(set), List.of(), List.of(), List.of(), List.of(first, second));
        var result = node(save(1, one));
        assertThat(result.get("approvalResults").get(0).get("status").asString()).isEqualTo("APPLIED");
        assertThat(result.get("approvalResults").get(1).get("status").asString()).isEqualTo("APPLIED");
        assertThat(routineVersion()).isEqualTo(1); assertThat(eventCount()).isEqualTo(2);
        assertThat(node(save(1, one)).get("duplicate").asBoolean()).isTrue(); assertThat(eventCount()).isEqualTo(2);
        // The client did not see the ACK: original expected version still follows our own durable edge.
        var third = approval(base, 3, second.id(), 0, "65", "67.5");
        var next = state(base, List.of(set), List.of(), List.of(), List.of(), List.of(first, second, third));
        result = node(save(2, next)); assertThat(result.get("approvalResults").get(2).get("status").asString()).isEqualTo("APPLIED");
        assertThat(routineVersion()).isEqualTo(2); assertThat(eventCount()).isEqualTo(3);
        var detail = node(browser.get(path())).get("snapshot");
        assertThat(detail.get("state").get("approvalRequests").get(0).get("sequence").isString()).isTrue();
        assertThat(detail.get("recordedContexts").get(0).get("approvedWeightKgAtRecording").asString()).isEqualTo("65");
        // Omitting request inputs is not deletion or reapplication.
        node(save(3, state(base, List.of(set), List.of(), List.of(), List.of(), List.of())));
        assertThat(count("session_weight_approval_requests")).isEqualTo(3); assertThat(eventCount()).isEqualTo(3);
        var beforeGrowth=row();
        var growth=node(browser.get("/api/v1/statistics/growth/exercises/"+exercise+"?period=all&timeZone=UTC"));
        assertThat(growth.get("points").size()).isEqualTo(3);
        for(var point:growth.get("points")){assertThat(point.get("source").asString()).isEqualTo("WORKOUT");assertThat(point.get("sessionId").asString()).isEqualTo(session.toString());}
        assertThat(row()).isEqualTo(beforeGrowth);assertThat(eventCount()).isEqualTo(3);
    }

    @Test void roundTripApprovalsStillIncrementParentAndNoOpApprovalDoesNotCreateAnEvent() throws Exception {
        var base = initialState(); var first = approval(base, 1, null, 0, "60", "62.5");
        var second = approval(base, 2, first.id(), 0, "62.5", "60");
        node(save(1, state(base, List.of(), List.of(), List.of(), List.of(), List.of(first, second))));
        assertThat(routineVersion()).isEqualTo(1); assertThat(eventCount()).isEqualTo(2);
        var syncedAt = row().get("last_workout_synced_at"); EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(1));
        var third = approval(base, 3, second.id(), 1, "60", "60");
        node(save(2, state(base, List.of(), List.of(), List.of(), List.of(), List.of(third))));
        assertThat(routineVersion()).isEqualTo(1); assertThat(eventCount()).isEqualTo(2);
        assertThat(row().get("last_workout_synced_at")).isEqualTo(syncedAt);
    }

    @Test void externalRoutineChangeLeavesApprovalsPendingButCommitsFactsAndKeepIsQueryableAfterLostResponse() throws Exception {
        var base = initialState(); assertThat(renameRoutine().statusCode()).isEqualTo(200);
        var first = approval(base, 1, null, 0, "60", "62.5"); var second = approval(base, 2, first.id(), 0, "62.5", "65");
        var set = set(base, UUID.randomUUID(), 1, "65", 8, new Context("APPROVAL_REQUEST", second.id()));
        var result = node(save(1, state(base, List.of(set), List.of(completedCardio(base, UUID.randomUUID())), List.of(), List.of(), List.of(first, second))));
        assertThat(result.get("approvalResults").get(0).get("reason").asString()).isEqualTo("ROUTINE_CHANGED");
        assertThat(result.get("approvalResults").get(1).get("status").asString()).isEqualTo("PENDING");
        assertThat(count("performed_sets")).isEqualTo(1); assertThat(count("cardio_results")).isEqualTo(1); assertThat(eventCount()).isZero();
        var before = row().get("last_workout_synced_at");
        var resolution = resolutionBody(base, List.of(first.id(), second.id()), "KEEP_CURRENT", null);
        node(resolve(resolution)); var terminal = row();
        var detail = node(browser.get(path())).get("snapshot");
        assertThat(detail.get("approvalResults").get(0).get("status").asString()).isEqualTo("NOT_APPLIED");
        assertThat(detail.get("approvalResults").get(0).get("reason").asString()).isEqualTo("KEPT_CURRENT");
        assertThat(detail.get("approvalResults").get(0).get("resolvedAt").asString()).isEqualTo("2026-10-31T16:05:00Z");
        node(resolve(resolution)); assertThat(row()).isEqualTo(terminal);
        assertThat(row().get("last_workout_synced_at")).isEqualTo(before);
        assertThat(detail.get("recordedContexts").get(0).get("approvalStateAtRecording").asString()).isEqualTo("PENDING");
        assertThat(detail.get("recordedContexts").get(0).get("approvedWeightKgAtRecording").isNull()).isTrue();
    }

    @Test void reapprovalIsANewCurrentEventAndNeverRetroactivelyRewritesPerformance() throws Exception {
        var base = initialState(); assertThat(renameRoutine().statusCode()).isEqualTo(200);
        var first = approval(base, 1, null, 0, "60", "65");
        var set = set(base, UUID.randomUUID(), 1, "65", 8, new Context("APPROVAL_REQUEST", first.id()));
        node(save(1, state(base, List.of(set), List.of(), List.of(), List.of(), List.of(first))));
        UUID newId = UUID.randomUUID(); var next = Map.<String,Object>of("id", newId, "sequence", "2", "expectedRoutineVersion", "1", "previousApprovedWeightKg", "60", "nextApprovedWeightKg", "65");
        var request = resolutionBody(base, List.of(first.id()), "REAPPROVE", next); node(resolve(request));
        var terminal = row(); node(resolve(request)); assertThat(row()).isEqualTo(terminal);
        assertThat(eventCount()).isEqualTo(1); assertThat(routineVersion()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT occurred_at FROM progress_change_events WHERE approval_request_id=?", java.sql.Timestamp.class, newId).toInstant()).isEqualTo(java.time.Instant.parse("2026-10-31T16:05:00Z"));
        var detail = node(browser.get(path())).get("snapshot");
        assertThat(detail.get("approvalResults").get(0).get("resolvedByRequestId").asString()).isEqualTo(newId.toString());
        assertThat(detail.get("recordedContexts").get(0).get("approvalStateAtRecording").asString()).isEqualTo("PENDING");
        assertThat(detail.get("state").get("performedSets").get(0).get("weightContext").get("requestId").asString()).isEqualTo(first.id().toString());
    }

    @Test void newSessionExerciseWithoutRoutinePlacementPreservesPerformanceAndNeverChangesRoutineApproval() throws Exception {
        var base = initialState(); UUID added = UUID.randomUUID();
        var items = new ArrayList<>(base.sessionExercises()); items.add(new Exercise(added, "WEIGHT", exercise));
        var weights = new ArrayList<>(base.appliedPlan().weightExercises()); weights.add(new WeightPlan(added, 1, 6, 10,null,null));
        base = new State(items, new Plan(2, weights, base.appliedPlan().cardioActivities()), List.of(), List.of(), List.of(), List.of(), List.of());
        var request = new Approval(UUID.randomUUID(), added, 1, null, 0, "60", "65", java.time.Instant.parse("2026-10-31T16:01:00Z"));
        var set = new SetValue(UUID.randomUUID(), added, 1, "65", 8, java.time.Instant.parse("2026-10-31T16:02:00Z"), new Context("APPROVAL_REQUEST", request.id()),null,null);
        var actual = state(base, List.of(set), List.of(), List.of(), List.of(), List.of(request));
        var result = node(save(1, actual));
        assertThat(result.get("approvalResults").get(0).get("reason").asString()).isEqualTo("NO_SOURCE_PLACEMENT");
        node(finish(1, actual));
        var trend = node(browser.get("/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=EXERCISE&target="+exercise));
        assertThat(trend.at("/totals/completedSets").asString()).isEqualTo("1");
        assertThat(trend.at("/totals/volumeKg").asString()).isEqualTo("520");
        assertThat(count("performed_sets")).isEqualTo(1); assertThat(routineVersion()).isZero(); assertThat(eventCount()).isZero();
    }

    @Test void deletedSourceStillAllowsPerformanceWhileApprovalRemainsPending() throws Exception {
        var base = initialState();error(editRoutine("DELETE"),409,"ACTIVE_SESSION_EXISTS");
        // Preserve coverage of an already removed source from before the management guard.
        // This is fixture data in the disposable test DB, not an allowed management API write.
        jdbc.update("UPDATE routines SET deleted_at=now(),version=version+1 WHERE id=?",routine);
        var request = approval(base, 1, null, 0, "60", "65");
        var set = set(base, UUID.randomUUID(), 1, "65", 8, new Context("APPROVAL_REQUEST", request.id()));
        var result = node(save(1, state(base, List.of(set), List.of(), List.of(), List.of(), List.of(request))));
        assertThat(result.get("approvalResults").get(0).get("reason").asString()).isEqualTo("SOURCE_REMOVED");
        assertThat(count("performed_sets")).isEqualTo(1); assertThat(eventCount()).isZero();
        var next = Map.<String,Object>of("id", UUID.randomUUID(), "sequence", "2", "expectedRoutineVersion", "1", "previousApprovedWeightKg", "60", "nextApprovedWeightKg", "65");
        error(resolve(resolutionBody(base, List.of(request.id()), "REAPPROVE", next)), 409, "SOURCE_NOT_APPROVABLE");
        node(resolve(resolutionBody(base, List.of(request.id()), "KEEP_CURRENT", null)));
    }

    @Test void revisionReversalDifferentPayloadAndApprovalIdentityAreRejectedAtomically() throws Exception {
        var base = initialState(); var request = approval(base, 1, null, 0, "60", "65");
        var value = state(base, List.of(), List.of(), List.of(), List.of(), List.of(request)); node(save(2, value)); var saved = row();
        error(save(1, value), 409, "REVISION_STALE"); error(save(2, base), 409, "REVISION_PAYLOAD_MISMATCH");
        var changed = new Approval(request.id(), request.sessionExerciseId(), 1, null, 0, "60", "70", request.occurredAt());
        error(save(3, state(base, List.of(), List.of(), List.of(), List.of(), List.of(changed))), 409, "APPROVAL_REQUEST_ID_CONFLICT");
        var gap = approval(base, 3, request.id(), 1, "65", "70");
        error(save(3, state(base, List.of(), List.of(), List.of(), List.of(), List.of(gap))), 422, "APPROVAL_SEQUENCE_GAP");
        assertThat(row()).isEqualTo(saved); assertThat(eventCount()).isEqualTo(1);
    }

    @Test void snapshotEnforcesAuthenticationCsrfOwnershipGenerationAndCurrentEditor() throws Exception {
        var base = initialState(); var body = saveBody(1, base); var before = row();
        try (var anonymous = new Browser()) { error(anonymous.send("PUT", path()+"/snapshot", json(body), null), 401, "AUTHENTICATION_REQUIRED"); }
        error(browser.send("PUT", path()+"/snapshot", json(body), null), 403, "CSRF_INVALID");
        body.put("dataGeneration", "1"); error(browser.send("PUT", path()+"/snapshot", json(body), csrf), 409, "DATA_GENERATION_MISMATCH"); body.put("dataGeneration", "0");
        body.put("editorDeviceId", UUID.randomUUID()); error(browser.send("PUT", path()+"/snapshot", json(body), csrf), 409, "EDITOR_OWNERSHIP_LOST");
        try (var foreign = new Browser()) {
            foreign.login(UUID.randomUUID()+"@example.test");
            error(foreign.send("PUT", path()+"/snapshot", json(saveBody(1, base)), foreign.csrf()), 404, "SESSION_NOT_FOUND");
        }
        assertThat(row()).isEqualTo(before);
        var taken = node(browser.send("POST", path()+"/takeover", json(takeoverBody(UUID.randomUUID(), "0")), csrf));
        error(save(1, base), 409, "EDITOR_OWNERSHIP_LOST");
        assertThat(taken.get("snapshot").get("state").get("appliedPlan")).isEqualTo(JSON.valueToTree(base.appliedPlan()));
    }

    @ParameterizedTest @ValueSource(strings={"insert into progress_change_events", "insert into performed_sets", "insert into record_change_events", "update workout_sessions"})
    void actualPostgresFailureRollsBackApprovalPerformanceAuditAndRevisionTogether(String failingSql) throws Exception {
        var base = initialState();
        var existing = set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null));
        node(save(1, state(base, List.of(existing), List.of(), List.of(), List.of(), List.of())));
        var corrected = new SetValue(existing.id(), existing.sessionExerciseId(), 1, "61", 10, existing.completedAt(), existing.weightContext(),null,null);
        var original = row(); long version = routineVersion();
        var request = approval(base, 1, null, 0, "60", "65");
        var set = set(base, UUID.randomUUID(), 2, "65", 8, new Context("APPROVAL_REQUEST", request.id()));
        var value = state(base, List.of(corrected, set), List.of(completedCardio(base, UUID.randomUUID())), List.of(), List.of(), List.of(request));
        var once = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().toLowerCase(Locale.ROOT).startsWith(failingSql) && once.compareAndSet(false, true)) {
                try (var statement = event.connection().createStatement()) { statement.execute("SELECT 1/0"); }
                catch (java.sql.SQLException e) { throw new org.springframework.dao.DataAccessResourceFailureException("isolated SQL failure", e); }
            }
        };
        try { error(save(2, value), 503, "WORKOUT_DATA_UNAVAILABLE"); }
        finally { WorkoutReadFixtures.observer = null; }
        assertThat(row()).isEqualTo(original); assertThat(routineVersion()).isEqualTo(version);
        assertThat(count("performed_sets")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT weight FROM performed_sets WHERE id=?", java.math.BigDecimal.class, existing.id())).isEqualByComparingTo("60");
        assertThat(jdbc.queryForObject("SELECT reps FROM performed_sets WHERE id=?", Integer.class, existing.id())).isEqualTo(8);
        for (String table : List.of("cardio_results", "session_weight_approval_requests", "record_change_events")) assertThat(count(table)).isZero();
        assertThat(eventCount()).isZero();
        node(save(2, value)); assertThat(count("record_change_events")).isEqualTo(1);
    }

    @Test void concurrentDifferentSnapshotsAtSameRevisionSerializeAndOnlyOneWins() throws Exception {
        var base = initialState(); var barrier = new CyclicBarrier(2);
        WorkoutReadFixtures.observer = event -> { if(event.before() && event.sql().contains("from workout_sessions ") && event.sql().contains("for ")) await(barrier); };
        var first = state(base, List.of(set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null))), List.of(), List.of(), List.of(), List.of());
        var second = state(base, List.of(set(base, UUID.randomUUID(), 1, "60", 9, new Context("INITIAL_APPROVED", null))), List.of(), List.of(), List.of(), List.of());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> save(1, first)); var b = executor.submit(() -> save(1, second));
            assertThat(List.of(a.get(15, TimeUnit.SECONDS).statusCode(), b.get(15, TimeUnit.SECONDS).statusCode())).containsExactlyInAnyOrder(200, 409);
        } finally { WorkoutReadFixtures.observer = null; }
        assertThat(count("performed_sets")).isEqualTo(1); assertThat(row().get("local_revision")).isEqualTo(1L);
    }

    @Test void takeoverWaitsForSnapshotAndOldEpochCannotOverwriteIt() throws Exception {
        var base = initialState(); var locked = new CountDownLatch(1); var release = new CountDownLatch(1); var once = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> { if (!event.before() && event.sql().contains("from workout_sessions ") && event.sql().contains("for ") && once.compareAndSet(false,true)) { locked.countDown(); await(release); } };
        var value = state(base, List.of(set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null))), List.of(), List.of(), List.of(), List.of());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var saving = executor.submit(() -> save(1, value)); assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var takeover = executor.submit(() -> browser.send("POST", path()+"/takeover", json(takeoverBody(UUID.randomUUID(), "0")), csrf));
            try { assertLockWait("workout_sessions"); } finally { release.countDown(); }
            assertThat(saving.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(200); assertThat(takeover.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        } finally { release.countDown(); WorkoutReadFixtures.observer = null; }
        error(save(2, base), 409, "EDITOR_OWNERSHIP_LOST"); assertThat(count("performed_sets")).isEqualTo(1);
        assertThat(row().get("local_revision")).isEqualTo(0L); assertThat(row().get("last_snapshot_hash")).isNull();
    }

    @Test void approvalLocksRoutineBeforeSessionAndConcurrentEditorSeesVersionConflict() throws Exception {
        var base = initialState(); var locked = new CountDownLatch(1); var release = new CountDownLatch(1); var once = new AtomicBoolean();
        WorkoutReadFixtures.observer = event -> { if(!event.before() && event.sql().contains("from routines ") && event.sql().contains("for no key update") && once.compareAndSet(false,true)) { locked.countDown(); await(release); } };
        var request = approval(base, 1, null, 0, "60", "65");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var saving = executor.submit(() -> save(1, state(base,List.of(),List.of(),List.of(),List.of(),List.of(request)))); assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
            var editing = executor.submit(() -> editRoutine("PUT"));
            try { assertLockWait("users"); } finally { release.countDown(); }
            assertThat(saving.get(15,TimeUnit.SECONDS).statusCode()).isEqualTo(200); error(editing.get(15,TimeUnit.SECONDS),409,"ROUTINE_VERSION_CONFLICT");
        } finally { release.countDown(); WorkoutReadFixtures.observer=null; }
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test void identicalConcurrentSnapshotsReturnOneCommitAndOneDuplicateAck() throws Exception {
        var base=initialState();var barrier=new CyclicBarrier(2);
        var value=state(base,List.of(set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null))),List.of(),List.of(),List.of(),List.of());
        WorkoutReadFixtures.observer=event->{if(event.before()&&event.sql().contains("from workout_sessions ")&&event.sql().contains("for "))await(barrier);};
        try(var executor=Executors.newFixedThreadPool(2)){
            var one=executor.submit(()->save(1,value));var two=executor.submit(()->save(1,value));
            assertThat(List.of(node(one.get(15,TimeUnit.SECONDS)).get("duplicate").asBoolean(),node(two.get(15,TimeUnit.SECONDS)).get("duplicate").asBoolean())).containsExactlyInAnyOrder(false,true);
        }finally{WorkoutReadFixtures.observer=null;}
        assertThat(row().get("version")).isEqualTo(1L);assertThat(count("performed_sets")).isEqualTo(1);
    }

    @Test void outsideApprovalAfterOwnLostAckCreatesPendingWithoutErasingAnyEventOrFact() throws Exception {
        var base=initialState();var first=approval(base,1,null,0,"60","62.5");
        node(save(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of(first))));
        var external=updateRoutine();external.put("expectedVersion","1");
        external.put("weightApprovals",List.of(Map.of("placementId",placement,"nextApprovedWeightKg","70","occurredAt","2026-10-31T16:01:01Z")));
        node(browser.send("PUT",routinePath(),json(external),csrf));
        var second=approval(base,2,first.id(),0,"62.5","65");var set=set(base,UUID.randomUUID(),1,"65",9,new Context("APPROVAL_REQUEST",second.id()));
        var ack=node(save(2,state(base,List.of(set),List.of(),List.of(),List.of(),List.of(first,second))));
        assertThat(ack.get("approvalResults").get(1).get("status").asString()).isEqualTo("PENDING");
        assertThat(count("performed_sets")).isEqualTo(1);assertThat(eventCount()).isEqualTo(2);assertThat(routineVersion()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT approved_weight FROM routine_weight_placements WHERE id=?",java.math.BigDecimal.class,placement)).isEqualByComparingTo("70");
        var before=row();var changed=approval(base,2,first.id(),2,"70","75");
        error(save(3,state(base,List.of(set),List.of(),List.of(),List.of(),List.of(changed))),409,"APPROVAL_SEQUENCE_CONFLICT");assertThat(row()).isEqualTo(before);
    }

    @Test void resolutionValidatesCsrfOwnershipGenerationDeviceAndExactPendingSet() throws Exception {
        var base=initialState();assertThat(renameRoutine().statusCode()).isEqualTo(200);
        var first=approval(base,1,null,0,"60","65");var second=approval(base,2,first.id(),0,"65","67.5");
        node(save(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of(first,second))));
        var body=resolutionBody(base,List.of(first.id(),second.id()),"KEEP_CURRENT",null);var before=row();
        error(browser.send("POST",path()+"/approval-resolutions",json(body),null),403,"CSRF_INVALID");
        try(var foreign=new Browser()){
            foreign.login(UUID.randomUUID()+"@example.test");
            error(foreign.send("POST",path()+"/approval-resolutions",json(body),foreign.csrf()),404,"SESSION_NOT_FOUND");
        }
        body.put("dataGeneration","1");error(resolve(body),409,"DATA_GENERATION_MISMATCH");body.put("dataGeneration","0");
        body.put("editorDeviceId",UUID.randomUUID());error(resolve(body),409,"EDITOR_OWNERSHIP_LOST");body.put("editorDeviceId",device);
        body.put("pendingRequestIds",List.of(first.id()));error(resolve(body),409,"RESOLUTION_CONFLICT");body.put("pendingRequestIds",List.of(first.id(),second.id()));
        body.put("expectedLocalRevision","0");error(resolve(body),409,"RESOLUTION_CONFLICT");assertThat(row()).isEqualTo(before);
        var next=Map.<String,Object>of("id",UUID.randomUUID(),"sequence","3","expectedRoutineVersion","0","previousApprovedWeightKg","60","nextApprovedWeightKg","70");
        error(resolve(resolutionBody(base,List.of(first.id(),second.id()),"REAPPROVE",next)),409,"RESOLUTION_CONFLICT");
        assertThat(row()).isEqualTo(before);assertThat(eventCount()).isZero();
    }

    @Test void deletionAndReplacementInOneSnapshotVacateActiveUniquenessAndAuditOnce() throws Exception {
        var base=initialState();var first=set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null));var oldCardio=completedCardio(base,UUID.randomUUID());
        node(save(1,state(base,List.of(first),List.of(oldCardio),List.of(),List.of(),List.of())));
        var replacement=set(base,UUID.randomUUID(),1,"61",9,new Context("TODAY_ONLY",null));
        var skipped=new Cardio(UUID.randomUUID(),oldCardio.sessionActivityId(),"SKIPPED",null,oldCardio.occurredAt(),null);
        var value=state(base,List.of(replacement),List.of(skipped),List.of(first.id()),List.of(oldCardio.id()),List.of());
        node(save(2,value));assertThat(count("record_change_events")).isEqualTo(2);assertThat(count("performed_sets")).isEqualTo(2);assertThat(count("cardio_results")).isEqualTo(2);
        node(save(3,value));assertThat(count("record_change_events")).isEqualTo(2);
    }

    @Test void ownApprovalSequenceCannotRunBackwardsInDeviceTime() throws Exception {
        var base=initialState();var first=approval(base,1,null,0,"60","65");node(save(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of(first))));
        var next=new Approval(UUID.randomUUID(),first.sessionExerciseId(),2,null,1,"65","70",first.occurredAt().minusMillis(1));
        error(save(2,state(base,List.of(),List.of(),List.of(),List.of(),List.of(next))),422,"CLOCK_CONTEXT_INVALID");
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test void finishCommitsFinalStateAndFirstAssessmentOnceAndSealsBothPlans() throws Exception {
        var base=initialState();var initial=node(browser.get(path())).get("initialPlan");
        var value=confirmed(base,new int[]{10,10,10,1},new Context("INITIAL_APPROVED",null));
        var result=node(finish(1,value));assertThat(result.get("status").asString()).isEqualTo("FINISHED");
        assertThat(result.get("version").asString()).isEqualTo("1");assertThat(result.get("duplicate").asBoolean()).isFalse();
        var assessment=result.get("completionAssessment");var evaluated=assessment.get("exercises").get(0);
        assertThat(evaluated.get("eligible").asBoolean()).isTrue();assertThat(evaluated.get("advice").asString()).isEqualTo("INCREASE");
        assertThat(evaluated.get("evaluatedPerformedSetIds").size()).isEqualTo(3);assertThat(count("performed_sets")).isEqualTo(4);
        var original=row();EmailOtpFixtures.CLOCK.advance(Duration.ofHours(25));
        assertThat(node(finish(1,value)).get("duplicate").asBoolean()).isTrue();assertThat(row()).isEqualTo(original);
        assertThat(node(browser.get(path())).get("initialPlan")).isEqualTo(initial);
        assertThat(node(browser.get(BASE+"/active")).get("session").isNull()).isTrue();
        var changed=finishBody(1,value);changed.put("endedAt","2026-10-31T16:11:00Z");error(sendFinish(changed),409,"FINISH_REQUEST_MISMATCH");
        error(finish(2,value),409,"FINISH_REQUEST_MISMATCH");error(save(2,value),409,"SESSION_NOT_ACTIVE");
        error(browser.send("POST",path()+"/takeover",json(takeoverBody(UUID.randomUUID(),"0")),csrf),409,"SESSION_NOT_ACTIVE");
        for(String assignment:List.of("applied_plan_snapshot='{}'::jsonb","completion_assessment_snapshot='{}'::jsonb","status='ACTIVE'","ended_at=ended_at+interval '1 second'"))
            assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET "+assignment+" WHERE id=?",session)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(row()).isEqualTo(original);
        // A future correction's root version must not change the original finish ACK.
        jdbc.update("UPDATE workout_sessions SET version=version+1 WHERE id=?",session);
        assertThat(node(finish(1,value)).get("version").asString()).isEqualTo("1");
        assertThat(node(browser.get(path())).get("completionAssessment")).isEqualTo(assessment);
    }

    @Test void finishRetryPreservesServerTimestampsAcrossPostgresPrecisionRoundTrip() throws Exception {
        EmailOtpFixtures.CLOCK.advance(Duration.ofNanos(123456789));
        var started=node(start(startBody()));
        assertThat(node(browser.get(path())).get("lastWorkoutSyncedAt")).isEqualTo(started.get("lastWorkoutSyncedAt"));
        var base=JSON.treeToValue(started.get("snapshot").get("state"),State.class);
        var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));
        EmailOtpFixtures.CLOCK.advance(Duration.ofNanos(123456789));
        var first=node(finish(1,value));var retry=node(finish(1,value));
        for(String field:List.of("closedAt","snapshotSavedAt","lastWorkoutSyncedAt","endedAt","completionAssessment"))
            assertThat(retry.get(field)).as(field).isEqualTo(first.get(field));
        assertThat(retry.get("duplicate").asBoolean()).isTrue();
    }

    @Test void finishOfAlreadySyncedStateDoesNotDoubleIncrementOrExtendNoOpSync() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));node(save(1,value));
        var saved=row();EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(2));
        var ack=node(finish(1,value));assertThat(ack.get("version").asString()).isEqualTo("2");
        assertThat(row().get("last_workout_synced_at")).isEqualTo(saved.get("last_workout_synced_at"));
        assertThat(row().get("last_snapshot_saved_at")).isEqualTo(saved.get("last_snapshot_saved_at"));
        assertThat(count("performed_sets")).isEqualTo(3);
    }

    @Test void finishKeepsPendingApprovalAndPartialCardioWithoutCreatingMissingPerformances() throws Exception {
        var base=initialState();assertThat(renameRoutine().statusCode()).isEqualTo(200);
        var request=approval(base,1,null,0,"60","65");
        var one=set(base,UUID.randomUUID(),1,"65",8,new Context("APPROVAL_REQUEST",request.id()));
        var value=state(base,List.of(one),List.of(),List.of(),List.of(),List.of(request));
        var ack=node(finish(1,value));assertThat(ack.get("approvalResults").get(0).get("status").asString()).isEqualTo("PENDING");
        assertThat(count("performed_sets")).isEqualTo(1);assertThat(count("cardio_results")).isZero();assertThat(eventCount()).isZero();
        assertThat(ack.get("completionAssessment").get("overallWeightPlanComplete").asBoolean()).isFalse();
        assertThat(ack.get("completionAssessment").get("exercises").get(0).get("advice").asString()).isEqualTo("UNAVAILABLE");
        assertThat(node(browser.get(path())).get("snapshot").get("recordedContexts").get(0).get("approvalStateAtRecording").asString()).isEqualTo("PENDING");
    }

    @Test void finishApprovesSequentialRequestsAtomicallyAndPreservesEachPerformedContext() throws Exception {
        var base=initialState();var a=approval(base,1,null,0,"60","62.5");var b=approval(base,2,a.id(),0,"62.5","65");
        var value=confirmed(base,new int[]{8,8,8},new Context("APPROVAL_REQUEST",b.id()));
        var sets=value.performedSets().stream().map(s->new SetValue(s.id(),s.sessionExerciseId(),s.ordinal(),"65",s.reps(),s.completedAt(),s.weightContext(),null,null)).toList();
        value=state(base,sets,List.of(),List.of(),List.of(),List.of(a,b));
        var result=node(finish(1,value));assertThat(eventCount()).isEqualTo(2);assertThat(routineVersion()).isEqualTo(1);
        assertThat(result.get("completionAssessment").get("exercises").get(0).get("comparisonContext").get("approvedWeightKg").asString()).isEqualTo("65");
        var old=row().get("completion_assessment_snapshot");
        var update=updateRoutine();update.put("expectedVersion","1");update.put("weightApprovals",List.of(Map.of("placementId",placement,"nextApprovedWeightKg","70","occurredAt","2026-10-31T16:12:00Z")));
        node(browser.send("PUT",routinePath(),json(update),csrf));
        assertThat(row().get("completion_assessment_snapshot")).isEqualTo(old);node(finish(1,value));assertThat(eventCount()).isEqualTo(3);
    }

    @Test void deletedPreApprovalPerformanceScrubsValuesWithoutDisqualifyingNewApprovedSets() throws Exception {
        var base=initialState();var old=set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null));
        node(save(1,state(base,List.of(old),List.of(),List.of(),List.of(),List.of())));
        var request=new Approval(UUID.randomUUID(),old.sessionExerciseId(),1,null,0,"60","62.5",java.time.Instant.parse("2026-10-31T16:03:00Z"));
        var sets=new ArrayList<SetValue>();for(int i=1;i<=3;i++)sets.add(new SetValue(UUID.randomUUID(),old.sessionExerciseId(),i,"62.5",8,
                java.time.Instant.parse("2026-10-31T16:04:00Z").plusSeconds(i),new Context("APPROVAL_REQUEST",request.id()),null,null));
        var result=node(finish(2,state(base,sets,List.of(),List.of(old.id()),List.of(),List.of(request))));
        var exerciseAssessment=result.get("completionAssessment").get("exercises").get(0);
        assertThat(exerciseAssessment.get("eligible").asBoolean()).isTrue();
        assertThat(exerciseAssessment.get("comparisonContext").get("approvedWeightKg").asString()).isEqualTo("62.5");
        var original=jdbc.queryForMap("SELECT weight,approved_weight_at_recording,approval_state_at_recording,deleted_at FROM performed_sets WHERE id=?",old.id());
        assertThat((java.math.BigDecimal)original.get("weight")).isZero();
        assertThat(original.get("approved_weight_at_recording")).isNull();
        assertThat(original.get("approval_state_at_recording")).isEqualTo("UNVERIFIED");assertThat(original.get("deleted_at")).isNotNull();
        assertThat(count("performed_sets")).isEqualTo(4);assertThat(count("record_change_events")).isEqualTo(1);assertThat(eventCount()).isEqualTo(1);
    }

    @Test void recentPerformanceUsesActualEndAndOneBatchWhileReadingCurrentFacts() throws Exception {
        String lookup = BASE + "/recent-performance/lookup";
        var secondPlacement = UUID.randomUUID();
        var update = updateRoutine();
        var placements = new ArrayList<Object>((List<?>)update.get("weightPlacements"));
        placements.add(equipment(Map.of("mode","NEW","id",secondPlacement,"standardExerciseId",exercise,
                "setCount",4,"minReps",6,"maxReps",10,"initialWeightKg","60")));
        update.put("weightPlacements",placements);
        node(browser.send("PUT",routinePath(),json(update),csrf));

        UUID winningSession = session = UUID.fromString("00000000-0000-4000-8000-000000000001");
        var base = initialState();
        UUID first = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        UUID second = base.appliedPlan().weightExercises().getLast().sessionExerciseId();
        UUID smallestBatch = first.toString().compareTo(second.toString()) < 0 ? first : second;
        Instant at = Instant.parse("2026-10-31T16:03:00Z");
        var today = new Context("TODAY_ONLY",null);
        UUID firstThird = UUID.fromString("00000000-0000-4000-8000-000000000011");
        UUID secondThird = UUID.fromString("00000000-0000-4000-8000-000000000012");
        UUID manufacturer = CatalogFixtures.manufacturer(jdbc);
        var facts = List.of(
                new SetValue(UUID.randomUUID(),first,1,"90",14,at.minusSeconds(1),today,null,null),
                new SetValue(firstThird,first,3,"47.123456",7,at,today,null,null),
                new SetValue(secondThird,second,3,"48",9,at,today,null,null),
                new SetValue(UUID.randomUUID(),second,2,"49",13,at,today,null,null),
                new SetValue(UUID.randomUUID(),first,2,"86",6,at.minusSeconds(1),today,manufacturer,"PLATE"),
                new SetValue(UUID.randomUUID(),second,4,"85",10,at,today,manufacturer,"PLATE"),
                bodyweight(new SetValue(UUID.randomUUID(),second,1,"35",11,at,today,null,null),new BodyweightLoad("0")));
        var cardioResult = completedCardio(base,UUID.randomUUID());
        cardioResult = new Cardio(cardioResult.id(),cardioResult.sessionActivityId(),cardioResult.status(),
                cardioResult.startedAt(),cardioResult.occurredAt(),new CardioValue(60000L,60000L,false,"0.2",133));
        node(finish(1,state(base,facts,List.of(cardioResult),List.of(),List.of(),List.of())));

        var cardioItems = List.of(Map.of("key","run","standardExerciseId",cardioStandard,
                "activityId",CatalogFixtures.TREADMILL,"kind","TREADMILL"));
        var cardioLookup = BASE + "/recent-cardio/lookup";
        assertThat(node(browser.send("POST",cardioLookup,json(Map.of("items",cardioItems)),csrf))
                .at("/items/0/previous/distanceKm").asString()).isEqualTo("0.2");

        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(1));
        session = UUID.fromString("ffffffff-ffff-4fff-bfff-ffffffffffff");
        base = initialState();
        node(finish(1,confirmed(base,new int[]{16,16,16},today)));
        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(1));
        session = UUID.randomUUID();
        base = initialState();
        var older = finishBody(1,confirmed(base,new int[]{17,17,17},today));
        older.put("endedAt","2026-10-31T16:08:00Z");
        node(sendFinish(older));

        session = UUID.randomUUID();
        base = initialStateAt("2026-10-31T17:00:00Z");
        node(save(1,confirmed(base,new int[]{19,19,19},today)));
        var request = json(Map.of("items",List.of(
                new RecentWorkoutPerformance.Lookup("preferred",exercise,null,null,placement),
                new RecentWorkoutPerformance.Lookup("fallback",exercise,null,null,UUID.randomUUID()),
                new RecentWorkoutPerformance.Lookup("plate",exercise,manufacturer,"PLATE",placement),
                new RecentWorkoutPerformance.Lookup("other maker",exercise,null,"PLATE",null),
                new RecentWorkoutPerformance.Lookup("other load",exercise,manufacturer,null,null),
                new RecentWorkoutPerformance.Lookup("bodyweight",exercise,null,"BODYWEIGHT",null))));
        assertThat(node(browser.send("POST",lookup,request,csrf)).at("/items/0/latestWeight/sessionId").asString())
                .isEqualTo(winningSession.toString());
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        node(browser.get(path()));
        assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");
        jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?",exercise);
        jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?",manufacturer);

        var response = browser.send("POST",lookup,request,csrf);
        headers(response);
        var found = node(response);
        assertThat(found.get("userId").asString()).isEqualTo(owner.id().toString());
        assertThat(found.get("dataGeneration").asString()).isEqualTo("0");
        assertThat(found.at("/items").valueStream().map(item -> item.get("key").asString()).toList())
                .containsExactly("preferred","fallback","plate","other maker","other load","bodyweight");
        assertThat(found.at("/items/0/latestWeight/sessionId").asString()).isEqualTo(winningSession.toString());
        assertThat(found.at("/items/0/latestWeight/endedAt").asString()).isEqualTo("2026-10-31T16:10:00Z");
        assertThat(found.at("/items/0/latestWeight/performedSetId").asString()).isEqualTo(firstThird.toString());
        assertThat(found.at("/items/0/latestWeight/weightKg").asString()).isEqualTo("47.123456");
        assertThat(found.at("/items/0/previousRepetitions/sourcePlacementId").asString()).isEqualTo(placement.toString());
        assertThat(found.at("/items/0/previousRepetitions/sets").toString()).isEqualTo("[{\"ordinal\":1,\"reps\":14},{\"ordinal\":3,\"reps\":7}]");
        assertThat(found.at("/items/1/previousRepetitions/sessionExerciseId").asString()).isEqualTo(smallestBatch.toString());
        assertThat(found.at("/items/2/latestWeight/weightKg").asString()).isEqualTo("85");
        assertThat(found.at("/items/2/previousRepetitions/sessionExerciseId").asString()).isEqualTo(first.toString());
        assertThat(found.at("/items/3/latestWeight").isNull()).isTrue();
        assertThat(found.at("/items/4/previousRepetitions").isNull()).isTrue();
        assertThat(found.at("/items/5/latestWeight/weightKg").asString()).isEqualTo("0");

        session = winningSession;
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(firstThird,"51",12)),List.of(),List.of(),List.of()));
        var corrected = node(browser.send("POST",lookup,request,csrf));
        assertThat(corrected.at("/items/0/latestWeight/weightKg").asString()).isEqualTo("51");
        assertThat(corrected.at("/items/0/previousRepetitions/sets/1/reps").asInt()).isEqualTo(12);
        node(patchRecords(List.of(),List.of(),List.of(firstThird),List.of()));
        assertThat(node(browser.send("POST",lookup,request,csrf)).at("/items/0/latestWeight/performedSetId").asString())
                .isEqualTo(secondThird.toString());
        node(browser.send("DELETE",path(),json(recordScope()),csrf));
        assertThat(node(browser.send("POST",lookup,request,csrf)).at("/items/0/latestWeight/sessionId").asString())
                .isEqualTo("ffffffff-ffff-4fff-bfff-ffffffffffff");
        error(browser.send("POST",lookup,request,null),403,"CSRF_INVALID");
        try (var other = new Browser()) {
            other.login(UUID.randomUUID()+"@example.test");
            assertThat(node(other.send("POST",lookup,request,other.csrf())).at("/items/0/latestWeight").isNull()).isTrue();
        }
        try (var anonymous = new Browser()) {
            error(anonymous.send("POST",lookup,request,null),401,"AUTHENTICATION_REQUIRED");
        }
    }

    @Test void historicalBenchmarkUsesWholeSessionSumThenActualEndedTimeAndUuid() throws Exception {
        var first=initialState();UUID firstId=session;node(finish(1,confirmed(first,new int[]{10,10,10},new Context("INITIAL_APPROVED",null))));
        session=UUID.randomUUID();var second=initialStateAt("2026-10-31T17:00:00Z");
        var body=finishBody(1,confirmed(second,new int[]{15,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T17:10:00Z");node(sendFinish(body));UUID best=session;
        session=UUID.randomUUID();var current=initialStateAt("2026-10-31T18:00:00Z");
        body=finishBody(1,confirmed(current,new int[]{8,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T18:10:00Z");
        var result=node(sendFinish(body)).get("completionAssessment").get("exercises").get(0);
        assertThat(result.get("benchmarkEvidence").get("sessionId").asString()).isEqualTo(best.toString()).isNotEqualTo(firstId.toString());
        assertThat(result.get("benchmarkEvidence").get("reps")).isEqualTo(JSON.valueToTree(List.of(15,8,8)));
        assertThat(result.get("advice").asString()).isEqualTo("MAINTAIN");
    }

    @Test void historicalCutoffExcludesFutureEndedSessionAndAutoClosedRecord() throws Exception {
        var base=initialState();node(finish(1,confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null))));
        session=UUID.randomUUID();base=initialStateAt("2026-10-31T16:05:00Z");
        var body=finishBody(1,confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T16:08:00Z");
        assertThat(node(sendFinish(body)).get("completionAssessment").get("exercises").get(0).get("benchmarkEvidence").isNull()).isTrue();
        session=UUID.randomUUID();base=initialStateAt("2026-10-31T17:00:00Z");node(save(1,confirmed(base,new int[]{100,100,100},new Context("INITIAL_APPROVED",null))));
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));node(browser.get(path()));assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");
        session=UUID.randomUUID();base=initialStateAt("2026-10-31T18:00:00Z");body=finishBody(1,confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T18:10:00Z");
        var evidence=node(sendFinish(body)).get("completionAssessment").get("exercises").get(0).get("benchmarkEvidence");
        assertThat(evidence.get("repsSum").asString()).isEqualTo("30");
    }

    @Test void historicalTieResolvesByRecentEndThenCanonicalUuidAscending() throws Exception {
        var ids=new ArrayList<UUID>();
        for(int i=0;i<2;i++) {
            var base=initialState();ids.add(session);node(finish(1,confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null))));session=UUID.randomUUID();
        }
        var base=initialStateAt("2026-10-31T17:00:00Z");var body=finishBody(1,confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T17:10:00Z");
        var evidence=node(sendFinish(body)).get("completionAssessment").get("exercises").get(0).get("benchmarkEvidence");
        assertThat(evidence.get("sessionId").asString()).isEqualTo(ids.stream().map(UUID::toString).sorted().findFirst().orElseThrow());
        UUID recent=session;session=UUID.randomUUID();base=initialStateAt("2026-10-31T18:00:00Z");body=finishBody(1,confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null)));body.put("endedAt","2026-10-31T18:10:00Z");
        assertThat(node(sendFinish(body)).get("completionAssessment").get("exercises").get(0).get("benchmarkEvidence").get("sessionId").asString()).isEqualTo(recent.toString());
    }

    @ParameterizedTest @ValueSource(strings={"snapshot","finish","takeover","resolution"})
    void exactDeadlineClosesBeforeLateRequestAndCommitsDespiteHttpConflict(String action) throws Exception {
        var base=initialState();assertThat(renameRoutine().statusCode()).isEqualTo(200);var request=approval(base,1,null,0,"60","65");
        var value=state(base,List.of(set(base,UUID.randomUUID(),1,"65",8,new Context("APPROVAL_REQUEST",request.id()))),List.of(completedCardio(base,UUID.randomUUID())),List.of(),List.of(),List.of(request));
        node(save(1,value));var stored=row();var sets=jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=?",session);
        var resolution=resolutionBody(base,List.of(request.id()),"KEEP_CURRENT",null);
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        var response=switch(action) {
            case "snapshot"->save(1,value);case "finish"->finish(2,value);
            case "takeover"->browser.send("POST",path()+"/takeover",json(takeoverBody(UUID.randomUUID(),"0")),csrf);
            default->resolve(resolution);
        };
        error(response,409,"SESSION_AUTO_CLOSED");assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");
        assertThat(row().get("ended_at")).isNull();assertThat(row().get("completion_assessment_snapshot")).isNull();
        assertThat(row().get("last_workout_synced_at")).isEqualTo(stored.get("last_workout_synced_at"));
        assertThat(jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=?",session)).isEqualTo(sets);
        assertThat(count("cardio_results")).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT status FROM session_weight_approval_requests WHERE id=?",String.class,request.id())).isEqualTo("PENDING");
        var closed=row();error(save(3,value),409,"SESSION_AUTO_CLOSED");error(finish(3,value),409,"SESSION_AUTO_CLOSED");assertThat(row()).isEqualTo(closed);
    }

    @Test void noOpActivityDoesNotDelayExpiryAndGetCommitsItOutsideReadOnlyQuery() throws Exception {
        var base=initialState();var started=row();EmailOtpFixtures.CLOCK.advance(Duration.ofHours(23));
        node(save(1,base));node(save(2,base));node(save(2,base));node(browser.get(path()));
        UUID next=UUID.randomUUID();node(browser.send("POST",path()+"/takeover",json(takeoverBody(next,"0")),csrf));
        assertThat(row().get("last_workout_synced_at")).isEqualTo(started.get("last_workout_synced_at"));
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(1));var result=node(browser.get(path()));
        assertThat(result.get("status").asString()).isEqualTo("AUTO_CLOSED");assertThat(result.get("snapshot").get("state").get("cardioResults").isEmpty()).isTrue();
        assertThat(node(browser.get(BASE+"/active")).get("session").isNull()).isTrue();
    }

    @Test void actualStateChangeBeforeDeadlineExtendsExpiryButOneMillisecondAtDeadlineDoesNot() throws Exception {
        var base=initialState();EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24).minusMillis(1));
        node(save(1,confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null))));var saved=row();
        EmailOtpFixtures.CLOCK.advance(Duration.ofMillis(1));assertThat(node(browser.get(path())).get("status").asString()).isEqualTo("ACTIVE");
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24).minusMillis(1));node(browser.get(path()));assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");
        assertThat(row().get("last_workout_synced_at")).isEqualTo(saved.get("last_workout_synced_at"));assertThat(count("performed_sets")).isEqualTo(1);
    }

    @Test void newStartClosesOldExpiredSessionAndOnlyCreatesOneNewActive() throws Exception {
        var base=initialState();UUID old=session;node(save(1,confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null))));
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));session=UUID.randomUUID();node(start(startBody()));
        assertThat(jdbc.queryForObject("SELECT status FROM workout_sessions WHERE id=?",String.class,old)).isEqualTo("AUTO_CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=? AND status='ACTIVE'",Integer.class,owner.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=?",Integer.class,old)).isEqualTo(1);
    }

    @Test void reservationJobRechecksRowsIsIdempotentAndCatchesUpOnRestart() throws Exception {
        var base=initialState();node(save(1,confirmed(base,new int[]{8,8},new Context("INITIAL_APPROVED",null))));
        var service=app.getBean(WorkoutSessionService.class);EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        var expiry = new WorkoutExpiryJob(service,
                app.getBean(com.overload.overload_server.observability.JobObservability.class));
        expiry.closeExpired();assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");var closed=row();
        expiry.closeExpired();assertThat(row()).isEqualTo(closed);assertThat(count("performed_sets")).isEqualTo(2);
    }

    @ParameterizedTest @ValueSource(strings={"insert into performed_sets","insert into progress_change_events","update workout_sessions","closure"})
    void finishSqlFailureRollsBackSnapshotApprovalAssessmentAndClosure(String failingSql) throws Exception {
        var base=initialState();var before=row();var request=approval(base,1,null,0,"60","65");
        var one=set(base,UUID.randomUUID(),1,"65",8,new Context("APPROVAL_REQUEST",request.id()));var value=state(base,List.of(one),List.of(),List.of(),List.of(),List.of(request));
        var once=new AtomicBoolean();var updates=new AtomicInteger();WorkoutReadFixtures.observer=event->{
            boolean target=event.before()&&(failingSql.equals("closure")?event.sql().startsWith("update workout_sessions")&&updates.incrementAndGet()==2:event.sql().startsWith(failingSql));
            if(target&&once.compareAndSet(false,true)){
            try(var statement=event.connection().createStatement()){statement.execute("SELECT 1/0");}catch(java.sql.SQLException e){throw new org.springframework.dao.DataAccessResourceFailureException("isolated finish failure",e);}
        }};
        try{error(finish(1,value),503,"WORKOUT_DATA_UNAVAILABLE");}finally{WorkoutReadFixtures.observer=null;}
        assertThat(row()).isEqualTo(before);assertThat(count("performed_sets")).isZero();assertThat(eventCount()).isZero();assertThat(count("session_weight_approval_requests")).isZero();assertThat(routineVersion()).isZero();
        node(finish(1,value));
    }

    @Test void finishClockAndAuthenticationFailuresNeverCommitFinalSnapshot() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));var before=row();var body=finishBody(1,value);
        error(browser.send("POST",path()+"/finish",json(body),null),403,"CSRF_INVALID");
        try(var anonymous=new Browser()){error(anonymous.send("POST",path()+"/finish",json(body),null),401,"AUTHENTICATION_REQUIRED");}
        try(var foreign=new Browser()){foreign.login(UUID.randomUUID()+"@example.test");error(foreign.send("POST",path()+"/finish",json(body),foreign.csrf()),404,"SESSION_NOT_FOUND");}
        body.put("dataGeneration","1");error(sendFinish(body),409,"DATA_GENERATION_MISMATCH");body.put("dataGeneration","0");
        body.put("writerEpoch","1");error(sendFinish(body),409,"EDITOR_OWNERSHIP_LOST");body.put("writerEpoch","0");
        body.put("endedAt","2026-10-31T16:01:00Z");error(sendFinish(body),422,"CLOCK_CONTEXT_INVALID");
        assertThat(row()).isEqualTo(before);assertThat(count("performed_sets")).isZero();
    }

    @Test void cardioOnlyFinishHasNoFabricatedWeightAssessmentOrTargetDuration() throws Exception {
        var update=updateRoutine();update.put("weightPlacements",List.of());node(browser.send("PUT",routinePath(),json(update),csrf));
        var base=initialState();var value=state(base,List.of(),List.of(completedCardio(base,UUID.randomUUID())),List.of(),List.of(),List.of());
        var result=node(finish(1,value));assertThat(result.get("completionAssessment").get("overallWeightPlanComplete").isNull()).isTrue();
        assertThat(result.get("completionAssessment").get("exercises").isEmpty()).isTrue();assertThat(count("performed_sets")).isZero();
        assertThat(jdbc.queryForObject("SELECT active_ms FROM cardio_results WHERE session_id=?",Long.class,session)).isEqualTo(60000L);
    }

    @Test void realScheduledJobClosesPersistedOverdueRowsOnApplicationRestart() throws Exception {
        var base=initialState();node(save(1,confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null))));EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        try(var restarted=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class).web(WebApplicationType.NONE)
                .run("--spring.profiles.active=integration","--spring.datasource.url="+POSTGRES.getJdbcUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
                        "--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false","--GOOGLE_OIDC_ENABLED=false",
                        "--overload.workout.expiry.enabled=true","--overload.workout.expiry.delay-ms=20","--logging.level.root=WARN","--spring.main.banner-mode=off")) {
            MixedPersistenceAssertions.verify(restarted);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(row().get("status").equals("ACTIVE")&&System.nanoTime()<deadline)Thread.sleep(20);
            assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");assertThat(row().get("completion_assessment_snapshot")).isNull();assertThat(count("performed_sets")).isEqualTo(1);
        }
    }

    @ParameterizedTest @ValueSource(strings={"snapshot","takeover","duplicate","job"})
    void finishSerializesCompetingWritesAndExpiryWithoutDuplicatingClosure(String action) throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var once=new AtomicBoolean();
        WorkoutReadFixtures.observer=event->{if(!event.before()&&event.sql().startsWith("update workout_sessions")&&once.compareAndSet(false,true)){locked.countDown();await(release);}};
        try(var executor=Executors.newFixedThreadPool(2)) {
            var finishing=executor.submit(()->finish(1,value));assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
            if(action.equals("job")) {
                EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
                executor.submit(()->app.getBean(WorkoutSessionService.class).expireBatch()).get(10,TimeUnit.SECONDS);
                release.countDown();
            } else {
                var other=executor.submit(()->switch(action){case "snapshot"->save(2,value);case "takeover"->browser.send("POST",path()+"/takeover",json(takeoverBody(UUID.randomUUID(),"0")),csrf);default->finish(1,value);});
                try{assertLockWait(action.equals("duplicate")?"routines":"workout_sessions");}finally{release.countDown();}
                var response=other.get(15,TimeUnit.SECONDS);
                if(action.equals("duplicate"))assertThat(node(response).get("duplicate").asBoolean()).isTrue();else error(response,409,"SESSION_NOT_ACTIVE");
            }
            assertThat(finishing.get(15,TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        }finally{release.countDown();WorkoutReadFixtures.observer=null;}
        assertThat(row().get("status")).isEqualTo("FINISHED");assertThat(row().get("version")).isEqualTo(1L);assertThat(count("performed_sets")).isEqualTo(3);
    }

    @Test void automaticClosureWinsAgainstLateFinishAtRealTransactionBoundary() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null));node(save(1,value));
        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        // Only this disposable fixture's row is due, so the observed worker lock belongs to this test.
        jdbc.update("UPDATE workout_sessions SET last_workout_synced_at=? WHERE status='ACTIVE' AND user_id<>?",java.sql.Timestamp.from(EmailOtpFixtures.CLOCK.instant().plus(Duration.ofHours(24))),owner.id());
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var once=new AtomicBoolean();
        WorkoutReadFixtures.observer=event->{if(!event.before()&&event.sql().startsWith("update workout_sessions")&&once.compareAndSet(false,true)){locked.countDown();await(release);}};
        try(var executor=Executors.newFixedThreadPool(2)) {
            var closing=executor.submit(()->app.getBean(WorkoutSessionService.class).expireBatch());assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
            var finishing=executor.submit(()->finish(2,value));
            try{assertLockWait("workout_sessions");}finally{release.countDown();}
            assertThat(closing.get(15,TimeUnit.SECONDS)).isGreaterThan(0);error(finishing.get(15,TimeUnit.SECONDS),409,"SESSION_AUTO_CLOSED");
        }finally{release.countDown();WorkoutReadFixtures.observer=null;}
        assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");assertThat(row().get("ended_at")).isNull();assertThat(count("performed_sets")).isEqualTo(1);
    }

    @Test void failedAutomaticClosureRollsBackAndTheNextJobRetries() throws Exception {
        var base=initialState();node(save(1,confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null))));EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));var before=row();
        WorkoutReadFixtures.observer=event->{if(event.before()&&event.sql().startsWith("update workout_sessions"))throw new org.springframework.dao.DataAccessResourceFailureException("isolated expiry failure");};
        try{app.getBean(WorkoutSessionService.class).expireBatch();}finally{WorkoutReadFixtures.observer=null;}
        assertThat(row()).isEqualTo(before);app.getBean(WorkoutSessionService.class).expireBatch();assertThat(row().get("status")).isEqualTo("AUTO_CLOSED");assertThat(count("performed_sets")).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings={"FINISHED","AUTO_CLOSED"})
    void closedCorrectionsPreserveSealedFactsAndDeletesScrubValues(String status) throws Exception {
        var base=initialState();var value=state(base,confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null)).performedSets(),List.of(completedCardio(base,UUID.randomUUID())),List.of(),List.of(),List.of());
        close(status,value);long beforeVersion=(Long)row().get("version");var sealed=closureFacts();var contexts=node(browser.get(path())).get("snapshot").get("recordedContexts");
        var first=value.performedSets().getFirst();var cardioId=value.cardioResults().getFirst().id();
        var correction=Map.of("id", cardioId, "activeMs", 65000, "corrected", true, "distanceKm", "2", "averageBpm", 120);
        var ack=node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(first.id(),"62.5",9)),List.of(correction),List.of(),List.of()));
        assertThat(ack.get("version").asString()).isEqualTo(Long.toString(beforeVersion+1));assertThat(count("record_change_events")).isEqualTo(2);
        assertThat(closureFacts()).isEqualTo(sealed);assertThat(node(browser.get(path())).get("snapshot").get("recordedContexts")).isEqualTo(contexts);
        assertThat(jdbc.queryForObject("SELECT timer_ms FROM cardio_results WHERE id=?",Long.class,cardioId)).isEqualTo(60000L);
        var again=node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(first.id(),"62.5",9)),List.of(correction),List.of(),List.of()));
        assertThat(again.get("changed").asBoolean()).isFalse();assertThat(again.get("version").asString()).isEqualTo(Long.toString(beforeVersion+1));
        node(patchRecords(List.of(),List.of(),List.of(first.id()),List.of(cardioId)));
        assertThat(row().get("version")).isEqualTo(beforeVersion+2);
        assertThat(row()).containsEntry("status", status).containsEntry("closed_at", sealed.get("closed_at"))
                .containsEntry("ended_at", sealed.get("ended_at"));
        assertThat(count("record_change_events")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT timer_ms FROM cardio_results WHERE id=?",Long.class,cardioId)).isNull();
        assertThat(jdbc.queryForObject("SELECT weight FROM performed_sets WHERE id=?",BigDecimal.class,first.id())).isZero();
        assertThat(node(browser.get(path())).get("snapshot").get("state").get("performedSets").size()).isEqualTo(2);
    }

    @Test void correctedMarkCountsOnlyValuesThatDifferFromTheEndedWorkout() throws Exception {
        var base = initialState();
        var context = new Context("INITIAL_APPROVED", null);
        var kept = set(base, UUID.randomUUID(), 1, "60", 8, context);
        var undone = set(base, UUID.randomUUID(), 2, "60", 8, context);
        var cardio = completedCardio(base, UUID.randomUUID());
        node(save(1, state(base, List.of(kept, undone), List.of(cardio), List.of(), List.of(), List.of())));
        var adjusted = new Cardio(cardio.id(), cardio.sessionActivityId(), cardio.status(), cardio.startedAt(), cardio.occurredAt(),
                new CardioValue(60000L, 55000L, true, null, null));
        node(finish(2, state(base, List.of(kept), List.of(adjusted), List.of(undone.id()), List.of(), List.of())));
        assertThat(count("record_change_events")).isEqualTo(2);
        assertCorrected(false);

        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(kept.id(), "62.5", 8)), List.of(), List.of(), List.of()));
        assertCorrected(true);
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(kept.id(), "60", 8)), List.of(), List.of(), List.of()));
        assertCorrected(false);

        var changed = new LinkedHashMap<String, Object>(Map.of("id", cardio.id(), "activeMs", 60000, "corrected", false));
        changed.put("distanceKm", null);
        changed.put("averageBpm", null);
        node(patchRecords(List.of(), List.of(changed), List.of(), List.of()));
        assertCorrected(true);
        changed.put("activeMs", 55000);
        changed.put("corrected", true);
        node(patchRecords(List.of(), List.of(changed), List.of(), List.of()));
        assertCorrected(false);

        node(patchRecords(List.of(), List.of(), List.of(), List.of(cardio.id())));
        assertCorrected(true);
    }

    private void assertCorrected(boolean expected) throws Exception {
        assertThat(node(browser.get(path())).get("recordCorrected").asBoolean()).isEqualTo(expected);
        assertThat(node(browser.get(BASE + "/closed?view=ALL&limit=1")).at("/sessions/0/recordCorrected").asBoolean()).isEqualTo(expected);
    }

    @Test void correctionsKeepOriginalOfficialAssessmentAndReview() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null));node(finish(1,value));
        var first=node(browser.get(path())).get("completionAssessment");UUID key=value.performedSets().getFirst().id();
        var review=node(browser.get(path()+"/weight-review")).get("frozen");
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(key,"60",5)),List.of(),List.of(),List.of()));
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(key,"61",5)),List.of(),List.of(),List.of()));
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(key,"60",8)),List.of(),List.of(),List.of()));
        assertThat(node(browser.get(path())).get("completionAssessment")).isEqualTo(first);
        assertThat(node(browser.get(path()+"/weight-review")).get("frozen")).isEqualTo(review);
        var retry=node(finish(1,value));assertThat(retry.get("version").asString()).isEqualTo("1");assertThat(retry.get("currentVersion").asString()).isEqualTo("4");
    }

    @ParameterizedTest @ValueSource(strings={"FINISHED","AUTO_CLOSED"})
    void closedApprovalResolutionKeepsOriginalPerformanceContextAndReportsCurrentVersion(String status) throws Exception {
        var base=initialState();node(renameRoutine());var request=approval(base,1,null,0,"60","65");
        var value=state(base,List.of(set(base,UUID.randomUUID(),1,"65",8,new Context("APPROVAL_REQUEST",request.id()))),List.of(),List.of(),List.of(),List.of(request));
        close(status,value);var frozen=closureFacts();long before=(Long)row().get("version");
        var body=closedResolutionBody(base,List.of(request.id()),"KEEP_CURRENT",null);var original=new LinkedHashMap<>(body);
        var resolved=node(browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf));
        assertThat(resolved.get("version").asString()).isEqualTo(Long.toString(before+1));assertThat(resolved.get("approvalResults").get(0).get("status").asString()).isEqualTo("NOT_APPLIED");
        assertThat(closureFacts()).isEqualTo(frozen);assertThat(eventCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT approval_state_at_recording FROM performed_sets WHERE session_id=?",String.class,session)).isEqualTo("PENDING");
        assertThat(node(browser.send("POST",path()+"/closed-approval-resolutions",json(original),csrf)).get("changed").asBoolean()).isFalse();
        body.put("expectedVersion",row().get("version").toString());assertThat(node(browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf)).get("changed").asBoolean()).isFalse();
        assertThat(node(browser.get(path())).get("snapshot").get("approvalResults").get(0).get("reason").asString()).isEqualTo("KEPT_CURRENT");
        if(status.equals("FINISHED")) {
            var retry=node(finish(1,value));assertThat(retry.get("duplicate").asBoolean()).isTrue();assertThat(retry.get("version").asString()).isEqualTo("1");
            assertThat(retry.get("currentVersion").asString()).isEqualTo("2");assertThat(retry.get("approvalResults").get(0).get("status").asString()).isEqualTo("NOT_APPLIED");
        }
    }

    @Test void removedClosedEndpointsDoNotAcceptRequests() throws Exception {
        var base=initialState();
        node(finish(1,base));
        assertThat(browser.get(path()+"/assessment").statusCode()).isEqualTo(404);
        assertThat(browser.send("POST",path()+"/recoveries","{}",csrf).statusCode()).isEqualTo(404);
        error(browser.get(path()+"/benchmarks"),409,"SESSION_NOT_ACTIVE");
    }

    @Test void sessionLogicalDeleteScrubsChildrenButKeepsOriginalFinishConfirmation() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));node(finish(1,value));var sealed=closureFacts();
        var response=node(browser.send("DELETE",path(),json(recordScope()),csrf));assertThat(response.get("deletedAt").isNull()).isFalse();
        assertThat(count("performed_sets")).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM performed_sets WHERE session_id=? AND deleted_at IS NOT NULL
                AND weight=0 AND session_exercise_id IS NULL
                """,Integer.class,session)).isEqualTo(3);
        assertThat(row()).containsEntry("status","FINISHED").containsEntry("closed_at",sealed.get("closed_at"));
        assertThat(node(browser.get(path())).get("deletedAt").isNull()).isFalse();
        var retry=node(finish(1,value));assertThat(retry.get("duplicate").asBoolean()).isTrue();assertThat(retry.get("deletedAt").isNull()).isFalse();assertThat(row().get("version")).isEqualTo(2L);
        error(patchRecords(List.of(new WorkoutRecordData.SetCorrection(value.performedSets().getFirst().id(),"60",9)),List.of(),List.of(),List.of()),409,"SESSION_DELETED");
        error(save(2,value),409,"SESSION_DELETED");error(browser.send("POST",path()+"/takeover",json(takeoverBody(UUID.randomUUID(),"0")),csrf),409,"SESSION_DELETED");
        var event=node(browser.get(path()+"/record-change-events")).get("events").get(0);assertThat(event.get("recordKind").asString()).isEqualTo("SESSION");assertThat(event.get("changeKind").asString()).isEqualTo("DELETED");
    }

    @Test void twoAuthenticatedDevicesWithSameExpectedVersionOnlyCommitOneCorrection() throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));node(finish(1,value));
        UUID key=value.performedSets().getFirst().id();var firstBody=recordEdit(List.of(new WorkoutRecordData.SetCorrection(key,"60",9)),List.of(),List.of(),List.of());
        var secondBody=recordEdit(List.of(new WorkoutRecordData.SetCorrection(key,"60",10)),List.of(),List.of(),List.of());
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try(var other=new Browser();var executor=Executors.newFixedThreadPool(2)) {
            other.login(email);String otherCsrf=other.csrf();var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var once=new AtomicBoolean();
            WorkoutReadFixtures.observer=event->{if(!event.before()&&event.sql().startsWith("update workout_sessions")&&once.compareAndSet(false,true)){locked.countDown();await(release);}};
            try {
                var first=executor.submit(()->browser.send("PATCH",path()+"/records",json(firstBody),csrf));assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
                var second=executor.submit(()->other.send("PATCH",path()+"/records",json(secondBody),otherCsrf));
                try{assertLockWait("users");}finally{release.countDown();}
                node(first.get(15,TimeUnit.SECONDS));error(second.get(15,TimeUnit.SECONDS),409,"SESSION_VERSION_CONFLICT");
            }finally{release.countDown();WorkoutReadFixtures.observer=null;}
        }
        assertThat(row().get("version")).isEqualTo(2L);assertThat(count("record_change_events")).isEqualTo(1);
    }

    @Test void closedReapprovalRequiresLatestEventEvenWhenApprovedWeightReturnsToItsOriginalValue() throws Exception {
        var base=initialState();
        node(renameRoutine());
        var pending=approval(base,1,null,0,"60","65");
        var ack=node(finish(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of(pending))));
        assertThat(ack.get("completionAssessment").get("pendingApprovals").get(0).get("requestIds").get(0).asString()).isEqualTo(pending.id().toString());
        var edit=updateRoutine();
        for(int version=1;version<=2;version++){
            edit.put("expectedVersion",Integer.toString(version));
            edit.put("weightApprovals",List.of(Map.of("placementId",placement,"nextApprovedWeightKg",version==1?"62":"60","occurredAt","2026-11-08T03:00:00Z")));
            node(browser.send("PUT",routinePath(),json(edit),csrf));
        }
        var body=closedResolutionBody(base,List.of(pending.id()),"REAPPROVE",
                Map.of("id",UUID.randomUUID(),"sequence","2","expectedRoutineVersion","3","previousApprovedWeightKg","60","nextApprovedWeightKg","65"));
        body.put("occurredAt","2026-11-08T03:00:01Z");
        error(browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf),409,"RESOLUTION_CONFLICT");
        var live=node(browser.get(path()+"/weight-review")).get("current").get(0).get("approvalEventId");
        body.put("expectedApprovalEventId",live);
        var applied=node(browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf));
        assertThat(applied.get("changed").asBoolean()).isTrue();
        assertThat(node(browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf)).get("changed").asBoolean()).isFalse();
        assertThat(eventCount()).isEqualTo(3);
        assertThat(node(browser.get(path())).get("completionAssessment")).isEqualTo(ack.get("completionAssessment"));
    }

    @Test void closedReapprovalSerializesWithRoutineEditingAndRollsBackLosingExternalVersion() throws Exception {
        var base=initialState();node(renameRoutine());var request=approval(base,1,null,0,"60","65");node(finish(1,state(base,List.of(),List.of(),List.of(),List.of(),List.of(request))));
        var resolution=closedResolutionBody(base,List.of(request.id()),"REAPPROVE",Map.of("id",UUID.randomUUID(),"sequence","2","expectedRoutineVersion","1","previousApprovedWeightKg","60","nextApprovedWeightKg","65"));resolution.put("occurredAt","2026-10-31T16:12:00Z");
        var routineEdit=updateRoutine();routineEdit.put("expectedVersion","1");
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var once=new AtomicBoolean();
        WorkoutReadFixtures.observer=event->{if(!event.before()&&event.sql().startsWith("update workout_sessions")&&once.compareAndSet(false,true)){locked.countDown();await(release);}};
        try(var executor=Executors.newFixedThreadPool(2)) {
            var resolving=executor.submit(()->browser.send("POST",path()+"/closed-approval-resolutions",json(resolution),csrf));assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
            var editing=executor.submit(()->browser.send("PUT",routinePath(),json(routineEdit),csrf));
            try{assertLockWait("users");}finally{release.countDown();}
            node(resolving.get(15,TimeUnit.SECONDS));error(editing.get(15,TimeUnit.SECONDS),409,"ROUTINE_VERSION_CONFLICT");
        }finally{release.countDown();WorkoutReadFixtures.observer=null;}
        assertThat(row().get("version")).isEqualTo(2L);assertThat(routineVersion()).isEqualTo(2);assertThat(eventCount()).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings={"update performed_sets","insert into record_change_events","update workout_sessions","delete-session","approval-event"})
    void postClosureSqlFailureRollsBackFactsAuditApprovalsAndVersion(String failingSql) throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{8},new Context("INITIAL_APPROVED",null));Approval pending=null;
        if(failingSql.equals("approval-event")){node(renameRoutine());pending=approval(base,1,null,0,"60","65");value=state(base,List.of(),List.of(),List.of(),List.of(),List.of(pending));}
        node(finish(1,value));var before=row();var facts=jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=?",session);var approvals=jdbc.queryForList("SELECT * FROM session_weight_approval_requests WHERE session_id=?",session);
        var once=new AtomicBoolean();String target=failingSql.equals("delete-session")?"update workout_sessions":failingSql.equals("approval-event")?"insert into progress_change_events":failingSql;
        WorkoutReadFixtures.observer=event->{if(event.before()&&event.sql().startsWith(target)&&once.compareAndSet(false,true)){
            try(var statement=event.connection().createStatement()){statement.execute("SELECT 1/0");}catch(java.sql.SQLException e){throw new org.springframework.dao.DataAccessResourceFailureException("isolated record edit failure",e);}
        }};
        try {
            HttpResponse<String> response;
            if(failingSql.equals("delete-session"))response=browser.send("DELETE",path(),json(recordScope()),csrf);
            else if(failingSql.equals("approval-event")) {
                var body=closedResolutionBody(base,List.of(pending.id()),"REAPPROVE",Map.of("id",UUID.randomUUID(),"sequence","2","expectedRoutineVersion","1","previousApprovedWeightKg","60","nextApprovedWeightKg","65"));body.put("occurredAt","2026-10-31T16:12:00Z");
                response=browser.send("POST",path()+"/closed-approval-resolutions",json(body),csrf);
            }else response=patchRecords(List.of(new WorkoutRecordData.SetCorrection(value.performedSets().getFirst().id(),"60",9)),List.of(),List.of(),List.of());
            error(response,503,"WORKOUT_DATA_UNAVAILABLE");assertThat(once).isTrue();
        }finally{WorkoutReadFixtures.observer=null;}
        assertThat(row()).isEqualTo(before);assertThat(jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=?",session)).isEqualTo(facts);
        assertThat(jdbc.queryForList("SELECT * FROM session_weight_approval_requests WHERE session_id=?",session)).isEqualTo(approvals);assertThat(count("record_change_events")).isZero();assertThat(eventCount()).isZero();
    }

    @ParameterizedTest @ValueSource(strings={"edit","delete","resolve"})
    void closedWritesRequireCsrfCurrentGenerationAndOwnerButNotOldWriterCredentials(String operation) throws Exception {
        var base=initialState();node(renameRoutine());var pending=approval(base,1,null,0,"60","65");var value=state(base,List.of(set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null))),List.of(),List.of(),List.of(),List.of(pending));node(finish(1,value));
        String method=operation.equals("edit")?"PATCH":operation.equals("delete")?"DELETE":"POST";
        String suffix=switch(operation){case "edit"->"/records";case "resolve"->"/closed-approval-resolutions";default->"";};
        var body=switch(operation){case "edit"->recordEdit(List.of(new WorkoutRecordData.SetCorrection(value.performedSets().getFirst().id(),"60",9)),List.of(),List.of(),List.of());case "resolve"->closedResolutionBody(base,List.of(pending.id()),"KEEP_CURRENT",null);default->recordScope();};
        var before=row();error(browser.send(method,path()+suffix,json(body),null),403,"CSRF_INVALID");
        try(var anonymous=new Browser()){error(anonymous.send(method,path()+suffix,json(body),null),401,"AUTHENTICATION_REQUIRED");}
        try(var foreign=new Browser()){foreign.login(UUID.randomUUID()+"@example.test");error(foreign.send(method,path()+suffix,json(body),foreign.csrf()),404,"SESSION_NOT_FOUND");error(foreign.get(path()+"/benchmarks"),404,"SESSION_NOT_FOUND");error(foreign.get(path()+"/record-change-events"),404,"SESSION_NOT_FOUND");}
        body.put("dataGeneration","1");error(browser.send(method,path()+suffix,json(body),csrf),409,"DATA_GENERATION_MISMATCH");body.put("dataGeneration","0");
        body.put("expectedVersion","0");error(browser.send(method,path()+suffix,json(body),csrf),409,"SESSION_VERSION_CONFLICT");
        assertThat(row()).isEqualTo(before);assertThat(count("record_change_events")).isZero();
    }

    @ParameterizedTest @ValueSource(strings = {"is_active", "muscle_targets_reviewed"})
    void startCopiesRoutineEquipmentOnceAndUnpublishedCatalogReferencesRemainUsable(String publicationColumn) throws Exception {
        UUID manufacturer=CatalogFixtures.manufacturer(jdbc);routineEquipment(manufacturer,"PLATE",0);
        jdbc.update("UPDATE standard_exercise SET " + publicationColumn + "=false WHERE id=?", exercise);
        jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?",manufacturer);
        var result=node(start(startBody()));var initial=result.get("initialPlan");
        assertThat(initial.get("schemaVersion").asInt()).isEqualTo(2);
        var weight=initial.get("weightExercises").get(0);
        assertThat(weight.get("standardExerciseId").asString()).isEqualTo(exercise.toString());
        assertThat(weight.get("manufacturerId").asString()).isEqualTo(manufacturer.toString());assertThat(weight.get("loadType").asString()).isEqualTo("PLATE");
        var base=JSON.treeToValue(result.get("snapshot").get("state"),State.class);
        assertThat(base.appliedPlan().schemaVersion()).isEqualTo(2);assertThat(base.appliedPlan().weightExercises().getFirst().manufacturerId()).isEqualTo(manufacturer);
        assertThat(node(start(startBody())).get("initialPlan")).isEqualTo(initial);
        assertThat(save(1,base).statusCode()).isEqualTo(200);var saved=row();
        assertThat(node(save(1,base)).get("duplicate").asBoolean()).isTrue();assertThat(row()).isEqualTo(saved);
        var added=UUID.randomUUID();var identities=new ArrayList<>(base.sessionExercises());identities.add(new Exercise(added,"WEIGHT",exercise));
        var plan=new ArrayList<>(base.appliedPlan().weightExercises());plan.add(new WeightPlan(added,1,6,10,null,null));
        var attempted=new State(identities,new Plan(2,plan,base.appliedPlan().cardioActivities()),List.of(),List.of(),List.of(),List.of(),List.of());
        error(save(2,attempted),404,"EXERCISE_NOT_FOUND");assertThat(row()).isEqualTo(saved);
        var completed = set(base, UUID.randomUUID(), 1, "60", 8, new Context("INITIAL_APPROVED", null));
        node(finish(2, state(base, List.of(completed), List.of(), List.of(), List.of(), List.of())));
        assertThat(jdbc.queryForObject("SELECT weight FROM performed_sets WHERE id=?", BigDecimal.class, completed.id()))
                .isEqualByComparingTo("60");
    }

    @Test void equipmentSnapshotPreservesMixedCompletedFactsAndExcludesChangedCombinationsFromOfficialEligibility() throws Exception {
        UUID a=CatalogFixtures.manufacturer(jdbc),b=CatalogFixtures.manufacturer(jdbc);routineEquipment(a,"PLATE",0);
        var base=initialState();var initial=row().get("initial_plan_snapshot");var original=confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null)).performedSets();
        var first=equipmentSet(original.get(0),a,"PLATE");var second=equipmentSet(original.get(1),a,"PLATE");var third=equipmentSet(original.get(2),b,"STACK");
        var value=state(planEquipment(base,b,"STACK"),List.of(first,second,third),List.of(),List.of(),List.of(),List.of());
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(10));node(save(1,value));var saved=row();
        assertThat(node(save(1,value)).get("duplicate").asBoolean()).isTrue();assertThat(row()).isEqualTo(saved);
        error(save(1,planEquipment(value,a,"PLATE")),409,"REVISION_PAYLOAD_MISMATCH");assertThat(row()).isEqualTo(saved);
        var invalid=state(value,List.of(equipmentSet(first,b,"STACK"),second,third),List.of(),List.of(),List.of(),List.of());
        error(save(2,invalid),422,"IMMUTABLE_RECORD_CONTEXT");assertThat(row()).isEqualTo(saved);
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(10));node(save(2,value));
        assertThat(row().get("last_workout_synced_at")).isEqualTo(saved.get("last_workout_synced_at"));
        assertThat(row().get("initial_plan_snapshot")).isEqualTo(initial);assertThat(routineVersion()).isEqualTo(1);assertThat(eventCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT manufacturer_id FROM routine_weight_placements WHERE id=?",UUID.class,placement)).isEqualTo(a);
        var finished=node(finish(3,value));var assessment=finished.get("completionAssessment");
        assertThat(assessment.get("schemaVersion").asInt()).isEqualTo(2);var evaluation=assessment.get("exercises").get(0);
        assertThat(evaluation.get("eligible").asBoolean()).isFalse();
        assertThat(evaluation.get("advice").asString()).isEqualTo("UNAVAILABLE");
        assertThat(evaluation.get("reasonCodes").valueStream().map(JsonNode::asString)).contains("SESSION_COMBINATION_CHANGED", "COMPARISON_CONTEXT_MISMATCH");
        assertThat(evaluation.get("comparisonContext").isNull()).isTrue();
        var detail=JSON.treeToValue(node(browser.get(path())).get("snapshot").get("state"),State.class);
        assertThat(detail.performedSets()).containsExactlyInAnyOrder(first,second,third);
        assertThat(node(finish(3,value)).get("completionAssessment")).isEqualTo(assessment);
        session=UUID.randomUUID();base=initialStateAt("2026-10-31T17:00:00Z");
        var next=confirmed(planEquipment(base,null,"BODYWEIGHT"),new int[]{8,8,8},new Context("INITIAL_APPROVED",null));
        next=state(next,next.performedSets().stream().map(set -> bodyweight(set, new BodyweightLoad("0"))).toList(), List.of(), List.of(), List.of(), List.of());
        var body=finishBody(1,next);body.put("endedAt","2026-10-31T17:10:00Z");
        var compared=node(sendFinish(body)).get("completionAssessment").get("exercises").get(0);
        assertThat(compared.get("benchmarkEvidence").isNull()).isTrue();
    }

    @ParameterizedTest @ValueSource(strings={"FINISHED","AUTO_CLOSED"})
    void closedRecordEquipmentSurvivesCorrectionAndDeletion(String status) throws Exception {
        UUID a=CatalogFixtures.manufacturer(jdbc);routineEquipment(a,"PLATE",0);
        var base=initialState();var first=equipmentSet(set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null)),a,"PLATE");
        var value=state(base,List.of(first),List.of(),List.of(),List.of(),List.of());close(status,value);var frozen=closureFacts();
        jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?",a);
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(first.id(),"61",9)),List.of(),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT manufacturer_id FROM performed_sets WHERE id=?",UUID.class,first.id())).isEqualTo(a);
        assertThat(jdbc.queryForObject("SELECT load_type FROM performed_sets WHERE id=?",String.class,first.id())).isEqualTo("PLATE");
        var events=node(browser.get(path()+"/record-change-events")).get("events");
        assertThat(events.toString()).contains(a.toString(),"PLATE");
        node(patchRecords(List.of(),List.of(),List.of(first.id()),List.of()));
        assertThat(jdbc.queryForObject("SELECT manufacturer_id FROM performed_sets WHERE id=?",UUID.class,first.id())).isNull();
        assertThat(jdbc.queryForObject("SELECT load_type FROM performed_sets WHERE id=?",String.class,first.id())).isNull();
        assertThat(node(browser.get(path()+"/record-change-events")).get("events").toString()).doesNotContain(a.toString());
        assertThat(row()).containsEntry("status",status).containsEntry("closed_at",frozen.get("closed_at"));
    }

    @Test void activeRoutineEquipmentEditIsBlockedAndChangedSessionEquipmentCannotApplyApproval() throws Exception {
        UUID a=CatalogFixtures.manufacturer(jdbc),b=CatalogFixtures.manufacturer(jdbc);routineEquipment(a,"PLATE",0);var base=initialState();
        var before=row().get("last_workout_synced_at");EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(10));
        var local=planEquipment(base,b,"STACK");node(save(1,local));assertThat(routineVersion()).isEqualTo(1);
        assertThat(row().get("last_workout_synced_at")).isNotEqualTo(before);
        var change=updateRoutine();change.put("expectedVersion","1");
        var weight=equipment(Map.of("mode","NEW","id",UUID.randomUUID(),"standardExerciseId",exercise,"initialWeightKg","60","setCount",3,"minReps",6,"maxReps",10));weight.put("manufacturerId",b);weight.put("loadType","STACK");change.put("weightPlacements",List.of(weight));
        error(browser.send("PUT",routinePath(),json(change),csrf),409,"ACTIVE_SESSION_EXISTS");
        var approval=approval(base,1,null,1,"60","65");
        var value=state(local,List.of(equipmentSet(set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null)),a,"PLATE")),List.of(),List.of(),List.of(),List.of(approval));
        var saved=node(save(2,value));assertThat(saved.get("approvalResults").get(0).get("reason").asString()).isEqualTo("SESSION_COMBINATION_CHANGED");
        assertThat(eventCount()).isZero();assertThat(count("performed_sets")).isEqualTo(1);assertThat(routineVersion()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT manufacturer_id FROM routine_weight_placements WHERE id=?",UUID.class,placement)).isEqualTo(a);
    }

    @Test void unknownManufacturerRejectsCompleteSnapshotWithoutPartialWrites() throws Exception {
        var base=initialState();var original=row();var unknown=UUID.randomUUID();
        var fact=set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null));
        error(save(1,state(planEquipment(base,unknown,"STACK"),List.of(fact),List.of(),List.of(),List.of(),List.of())),422,"INVALID_SNAPSHOT");
        assertThat(row()).isEqualTo(original);assertThat(count("performed_sets")).isZero();
        error(save(1,state(base,List.of(equipmentSet(fact,unknown,"STACK")),List.of(),List.of(),List.of(),List.of())),422,"INVALID_SNAPSHOT");
        assertThat(row()).isEqualTo(original);
    }

    @Test void cadencePersistsAndHeartRateIsDiscardedAcrossRoutineAndSessionWrites() throws Exception {
        var plan = cardioPlan();
        plan.put("targetDistanceKm", "500");
        plan.put("intensity", Map.of("mode", "PACE", "value", "60"));
        plan.put("inclinePercent", "50");
        plan.put("heartRateBpm", JSON.createObjectNode().putNull("min").put("max", 250));
        plan.put("cadence", Map.of("min", 1, "max", 300));
        var update = updateRoutine();
        update.put("cardioPlacements", List.of(Map.of("mode", "EXISTING", "id", cardio, "plan", plan)));
        var rejected = new LinkedHashMap<>(plan);
        rejected.put("cadence", Map.of("min", 150, "max", 149));
        var invalid = new LinkedHashMap<>(update);
        invalid.put("cardioPlacements", List.of(Map.of("mode", "EXISTING", "id", cardio, "plan", rejected)));
        var routinePath = "/api/v1/routines/" + routine;
        error(browser.send("PUT", routinePath, json(invalid), csrf), 400, "INVALID_REQUEST");
        var saved = node(browser.send("PUT", routinePath, json(update), csrf));
        assertThat(saved.at("/cardioPlacements/0/plan/heartRateBpm").isMissingNode()).isTrue();
        assertThat(saved.at("/cardioPlacements/0/plan/cadence/max").asInt()).isEqualTo(300);
        assertThat(jdbc.queryForObject("SELECT heart_rate_max_bpm FROM routine_cardio_placements WHERE id=?", Integer.class, cardio)).isNull();

        var base = initialState();
        var activity = base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        plan.put("heartRateBpm", Map.of("min", 120, "max", 150));
        var applied = new Plan(2, base.appliedPlan().weightExercises(), List.of(new CardioPlan(activity, JSON.valueToTree(plan))));
        var recorded = new Cardio(UUID.randomUUID(), activity, "COMPLETED", Instant.parse("2026-10-31T16:01:00Z"),
                Instant.parse("2026-10-31T16:31:00Z"), new CardioValue(1800000L, 1800000L, false, null, 137,
                new CardioMeasurement(null, null, "0")));
        var state = new State(base.sessionExercises(), applied, List.of(), List.of(recorded), List.of(), List.of(), List.of());
        node(save(1, state));
        assertThat(node(save(1, state)).get("duplicate").asBoolean()).isTrue();
        var detail = node(browser.get(path()));
        assertThat(detail.at("/initialPlan/cardioActivities/0/plan/heartRateBpm").isMissingNode()).isTrue();
        assertThat(detail.at("/snapshot/state/appliedPlan/cardioActivities/0/plan/heartRateBpm").isMissingNode()).isTrue();
        assertThat(detail.at("/snapshot/state/appliedPlan/cardioActivities/0/plan/cadence/max").asInt()).isEqualTo(300);
        var result = detail.at("/snapshot/state/cardioResults/0/result");
        assertThat(result.get("distanceKm").isNull()).isTrue();
        assertThat(result.get("averageBpm").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT average_bpm FROM cardio_results WHERE id=?", Integer.class, recorded.id())).isNull();
        assertThat(result.at("/measurement/actualInclinePercent").asString()).isEqualTo("0");
        assertThatThrownBy(() -> jdbc.update("UPDATE cardio_results SET average_bpm=251 WHERE id=?", recorded.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test void achievementUsesFrozenReplacementAcrossEditsAndRejectsDuplicateOrChainedRoots() throws Exception {
        var base = initialState();
        var original = base.appliedPlan().weightExercises().getFirst();
        var root = original.sessionExerciseId();
        UUID standard = CatalogFixtures.reviewedExercise(jdbc), first = UUID.randomUUID(), second = UUID.randomUUID();
        var registry = new ArrayList<>(base.sessionExercises());
        registry.add(new Exercise(first, "WEIGHT", standard, root));
        var replacement = new WeightPlan(first, 3, 6, 10, null, null);
        var applied = new Plan(2, List.of(original, replacement), base.appliedPlan().cardioActivities());
        var empty = new State(registry, applied, List.of(), List.of(), List.of(), List.of(), List.of());
        node(save(1, empty));
        var frozen = jdbc.queryForObject("SELECT replacement_classification::text FROM session_exercises WHERE id=?", String.class, first);
        assertThat(frozen).contains("FRONT", "PUSH", "CHEST", "d3200000-0000-4000-8000-000000000001");

        var both = new ArrayList<>(registry);
        var nextPlan = new WeightPlan(second, 3, 6, 10, null, null);
        both.add(new Exercise(second, "WEIGHT", standard, root));
        var doublePlan = new Plan(2, List.of(replacement, nextPlan), applied.cardioActivities());
        error(save(2, new State(both, doublePlan, List.of(), List.of(), List.of(), List.of(), List.of())), 422, "INVALID_SNAPSHOT");
        var latestPlan = new Plan(2, List.of(original, nextPlan), applied.cardioActivities());
        both.set(both.size() - 1, new Exercise(second, "WEIGHT", standard, first));
        error(save(2, new State(both, latestPlan, List.of(), List.of(), List.of(), List.of(), List.of())), 422, "INVALID_SNAPSHOT");
        both.set(both.size() - 1, new Exercise(second, "WEIGHT", standard, root));
        node(save(2, new State(both, latestPlan, List.of(), List.of(), List.of(), List.of(), List.of())));
        jdbc.update("UPDATE standard_exercise SET reviewed_region_code='SHOULDERS' WHERE id=?", standard);

        var sets = new ArrayList<SetValue>();
        for (int i = 1; i <= 3; i++) sets.add(new SetValue(UUID.randomUUID(), second, i, "30", 3,
                Instant.parse("2026-10-31T16:02:00Z").plusSeconds(i), new Context("TODAY_ONLY", null), null, null));
        var actual = new Cardio(UUID.randomUUID(), applied.cardioActivities().getFirst().sessionActivityId(), "COMPLETED",
                Instant.parse("2026-10-31T16:01:00Z"), Instant.parse("2026-10-31T16:11:00Z"),
                new CardioValue(600000L, 600000L, false, null, null, new CardioMeasurement("5", null, null)));
        var body = finishBody(3, new State(both, latestPlan, sets, List.of(actual), List.of(), List.of(), List.of()));
        body.put("endedAt", "2026-10-31T16:12:00Z");
        var finish = node(sendFinish(body));
        assertThat(finish.at("/achievement/displayStatus").asString()).isEqualTo("FULL");
        var detail = node(browser.get(path()));
        assertThat(detail.get("achievement")).isEqualTo(finish.get("achievement"));
        assertThat(detail.at("/achievementDetails/0/initialSlotId").asString()).isEqualTo(root.toString());
        assertThat(detail.at("/achievementDetails/0/sessionExerciseId").asString()).isEqualTo(second.toString());
        assertThat(detail.at("/snapshot/state/cardioResults/0/result/distanceKm").isNull()).isTrue();
        assertThat(node(browser.get(BASE + "/closed?view=ALL")).at("/sessions/0/achievement")).isEqualTo(detail.get("achievement"));
        String trend = "/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=EXERCISE&target=";
        assertThat(node(browser.get(trend+standard)).at("/totals/completedSets").asString()).isEqualTo("3");
        assertThat(node(browser.get(trend+exercise)).at("/totals/completedSets").asString()).isEqualTo("0");

        var changed = node(patchRecords(List.of(), List.of(), List.of(sets.getLast().id()), List.of()));
        assertThat(changed.at("/achievement/displayStatus").asString()).isEqualTo("PARTIAL");
        var revised = node(browser.get(path()));
        assertThat(revised.get("achievement")).isEqualTo(changed.get("achievement"));
        assertThat(revised.get("initialPlan")).isEqualTo(detail.get("initialPlan"));
        assertThat(revised.at("/completionAssessment/overallWeightPlanComplete").isNull()).isTrue();
        assertThat(revised.at("/completionAssessment/assessedAt")).isEqualTo(finish.at("/completionAssessment/assessedAt"));
        assertThat(node(browser.get(BASE + "/closed?view=ALL")).at("/sessions/0/achievement")).isEqualTo(revised.get("achievement"));
        assertThat(jdbc.queryForObject("SELECT replacement_classification::text FROM session_exercises WHERE id=?", String.class, first)).isEqualTo(frozen);
        var candidates = node(browser.get("/api/v1/statistics/performed-exercises?kind=ALL&groupBy=EXERCISE")).get("items");
        assertThat(candidates.valueStream().map(item -> item.get("standardExerciseId").asString()))
                .contains(standard.toString()).doesNotContain(exercise.toString());
        var key = candidates.valueStream().filter(item -> standard.toString().equals(item.get("standardExerciseId").asString()))
                .findFirst().orElseThrow().get("key").asString();
        assertThat(node(browser.get(BASE + "/closed?view=SEARCH&searchBy=EXERCISE&target=" + key))
                .at("/sessions/0/id").asString()).isEqualTo(session.toString());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1124,1000,BELOW", "1500,2000,BELOW", "29600,30000,PARTIAL", "59600,60000,FULL"})
    void cardioTimeSurvivesReplayCorrectionAndRestore(long timer, long active, String status) throws Exception {
        jdbc.update("UPDATE routine_cardio_placements SET target_seconds=60 WHERE id=?", cardio);
        var base = initialState();
        var activity = base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        var record = new Cardio(UUID.randomUUID(), activity, "COMPLETED", Instant.parse("2026-10-31T16:01:00Z"),
                Instant.parse("2026-10-31T16:02:00Z"), new CardioValue(timer, active, false, null, null, new CardioMeasurement("8", "CALCULATED", null)));
        var invalidRecord = new Cardio(record.id(), activity, record.status(), record.startedAt(), record.occurredAt(),
                new CardioValue(timer, timer, false, null, null));
        var invalidState = state(base, List.of(), List.of(invalidRecord), List.of(), List.of(), List.of());
        error(save(1, invalidState), 400, "INVALID_REQUEST");
        error(browser.send("POST", path() + "/finish", json(finishBody(1, invalidState)), csrf), 400, "INVALID_REQUEST");
        var snapshot = state(base, List.of(), List.of(record), List.of(), List.of(), List.of());
        String saved = json(saveBody(1, snapshot));
        node(browser.send("PUT", path() + "/snapshot", saved, csrf));
        assertThat(node(browser.send("PUT", path() + "/snapshot", saved, csrf)).get("duplicate").asBoolean()).isTrue();
        var changedTimer = new Cardio(record.id(), activity, record.status(), record.startedAt(), record.occurredAt(),
                new CardioValue(timer - 1, active, true, null, null));
        error(save(2, state(base, List.of(), List.of(changedTimer), List.of(), List.of(), List.of())), 422, "IMMUTABLE_RECORD_CONTEXT");
        String closed = json(finishBody(1, snapshot));
        node(browser.send("POST", path() + "/finish", closed, csrf));
        assertThat(node(browser.send("POST", path() + "/finish", closed, csrf)).get("duplicate").asBoolean()).isTrue();

        var detail = node(browser.get(path()));
        var facts = detail.at("/snapshot/state/cardioResults/0/result");
        assertThat(facts.get("activeMs").asLong()).isEqualTo(active);
        assertThat(facts.get("timerMs").asLong()).isEqualTo(timer);
        assertThat(facts.get("distanceKm").asString()).isEqualTo(CardioMeasurements.calculated("8", active));
        assertThat(detail.get("achievementDetails").valueStream().filter(x -> x.get("kind").asString().equals("CARDIO"))
                .findFirst().orElseThrow().get("status").asString()).isEqualTo(status);
        var stored = jdbc.queryForMap("SELECT active_ms,timer_ms,corrected FROM cardio_results WHERE id=?", record.id());
        assertThat(stored).containsEntry("active_ms", active).containsEntry("timer_ms", timer).containsEntry("corrected", false);
        assertThat(count("record_change_events")).isZero();
        error(patchRecords(List.of(), List.of(Map.of("id",record.id(),"activeMs",17,"corrected",false)), List.of(), List.of()), 400, "INVALID_REQUEST");
        error(patchRecords(List.of(), List.of(Map.of("id",record.id(),"activeMs",timer,"corrected",false)), List.of(), List.of()), 400, "INVALID_REQUEST");
        error(patchRecords(List.of(), List.of(Map.of("id",record.id(),"activeMs",3124,"corrected",true)), List.of(), List.of()), 400, "INVALID_REQUEST");
        node(patchRecords(List.of(), List.of(Map.of("id",record.id(),"activeMs",3000,"corrected",true)), List.of(), List.of()));
        node(patchRecords(List.of(), List.of(Map.of("id",record.id(),"activeMs",active,"corrected",false)), List.of(), List.of()));
        var after = node(browser.get(path()));
        assertThat(after.at("/snapshot/state/cardioResults/0/result/activeMs").asLong()).isEqualTo(active);
        assertThat(after.at("/snapshot/state/cardioResults/0/result/timerMs").asLong()).isEqualTo(timer);
        assertThat(after.get("completionAssessment")).isEqualTo(detail.get("completionAssessment"));
        assertThat(after.at("/timing/officialWorkoutMs")).isEqualTo(detail.at("/timing/officialWorkoutMs"));
        var stats = node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02"));
        assertThat(stats.at("/cardioByKind/0/activeMs").asString()).isEqualTo(Long.toString(active));
        assertThat(count("record_change_events")).isEqualTo(2);
    }

    @Test void actualCardioCalculationUsesPausedActivityTimeAndStaysOnTheSessionStartDateAcrossMidnight() throws Exception {
        var body=startBody();body.put("startedAt","2026-10-31T14:50:00Z");body.put("workoutDate","2026-10-31");
        var base=JSON.treeToValue(node(start(body)).get("snapshot").get("state"),State.class);UUID activity=base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        var cardio=new Cardio(UUID.randomUUID(),activity,"COMPLETED",Instant.parse("2026-10-31T14:55:00Z"),Instant.parse("2026-10-31T15:35:00Z"),new CardioValue(1800000L,1800000L,false,null,null,new CardioMeasurement("8","CALCULATED",null)));
        var value=state(base,List.of(),List.of(cardio),List.of(),List.of(),List.of());var finish=finishBody(1,value);finish.put("endedAt","2026-10-31T15:40:00Z");String frozen=json(finish);
        node(browser.send("POST",path()+"/finish",frozen,csrf));var before=row();
        assertThat(node(browser.send("POST",path()+"/finish",frozen,csrf)).get("duplicate").asBoolean()).isTrue();assertThat(row()).isEqualTo(before);
        var actual=node(browser.get(path())).get("snapshot").get("state").get("cardioResults").get(0).get("result");
        assertThat(actual.get("distanceKm").asString()).isEqualTo("4");assertThat(actual.get("measurement").get("actualSpeedKmh").asString()).isEqualTo("8");assertThat(actual.get("measurement").get("distanceSource").asString()).isEqualTo("CALCULATED");
        var stats=node(browser.get("/api/v1/statistics/overview?fromDate=2026-10-31&toDateExclusive=2026-11-02"));
        assertThat(stats.get("statistics").get("days").get(0).get("cardioActiveMs").asString()).isEqualTo("1800000");assertThat(stats.get("statistics").get("days").get(1).get("cardioActiveMs").asString()).isEqualTo("0");
        assertThat(stats.get("cardioByKind").get(0).get("calculatedDistanceKm").asString()).isEqualTo("4");assertThat(eventCount()).isZero();
    }
    @Test void cardioManualCorrectionsKeepProvenanceAndNeverRewriteTheInitialPlanOrSealedEvaluation() throws Exception {
        var base=initialState();UUID activity=base.appliedPlan().cardioActivities().getFirst().sessionActivityId(),id=UUID.randomUUID();
        var actual=new Cardio(id,activity,"COMPLETED",Instant.parse("2026-10-31T16:01:00Z"),Instant.parse("2026-10-31T16:31:00Z"),new CardioValue(1800000L,1800000L,false,"3.8",145,new CardioMeasurement("8","MANUAL","3.512345")));
        var finish=finishBody(1,state(base,List.of(),List.of(actual),List.of(),List.of(),List.of()));finish.put("endedAt","2026-10-31T16:40:00Z");node(sendFinish(finish));
        var sealed=jdbc.queryForMap("SELECT initial_plan_snapshot::text,applied_plan_snapshot::text,completion_assessment_snapshot::text,last_snapshot_hash,last_workout_synced_at FROM workout_sessions WHERE id=?",session);
        assertThat(jdbc.queryForObject("SELECT average_bpm FROM cardio_results WHERE id=?", Integer.class, id)).isNull();
        node(patchRecords(List.of(),List.of(Map.of("id", id, "activeMs", 3600000, "corrected", true, "averageBpm", 120)),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT average_bpm FROM cardio_results WHERE id=?", Integer.class, id)).isNull();
        var stored=jdbc.queryForMap("SELECT distance,measurement::text FROM cardio_results WHERE id=?",id);assertThat(stored.get("distance").toString()).isEqualTo("3.800000");assertThat(stored.get("measurement").toString()).contains("MANUAL","8","3.512345");
        node(patchRecords(List.of(),List.of(Map.of("id", id, "distanceKm", "3.5", "measurement", Map.of("actualSpeedKmh", "10"))),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT distance FROM cardio_results WHERE id=?",java.math.BigDecimal.class,id)).isEqualByComparingTo("3.5");
        node(patchRecords(List.of(),List.of(JSON.createObjectNode().put("id", id.toString()).putNull("distanceKm")),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT distance FROM cardio_results WHERE id=?",java.math.BigDecimal.class,id)).isNull();
        var optIn = JSON.createObjectNode().put("id", id.toString()).putNull("distanceKm");
        optIn.putObject("measurement").put("distanceSource", "CALCULATED");
        node(patchRecords(List.of(),List.of(optIn),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT distance FROM cardio_results WHERE id=?",java.math.BigDecimal.class,id)).isEqualByComparingTo("10");
        var calculated=jdbc.queryForMap("SELECT * FROM cardio_results WHERE id=?",id);var beforeFailure=row();
        error(patchRecords(List.of(),List.of(Map.of("id", id, "distanceKm", "15", "measurement", Map.of("distanceSource", "CALCULATED"))),List.of(),List.of()),400,"INVALID_REQUEST");
        assertThat(jdbc.queryForMap("SELECT * FROM cardio_results WHERE id=?",id)).isEqualTo(calculated);assertThat(row()).isEqualTo(beforeFailure);
        assertThat(jdbc.queryForMap("SELECT initial_plan_snapshot::text,applied_plan_snapshot::text,completion_assessment_snapshot::text,last_snapshot_hash,last_workout_synced_at FROM workout_sessions WHERE id=?",session)).isEqualTo(sealed);
        var partial = JSON.createObjectNode().put("id", id.toString());
        partial.putObject("measurement").putNull("actualSpeedKmh").put("actualInclinePercent", "0");
        var body = json(recordEdit(List.of(), List.of(partial), List.of(), List.of()));
        var ack = node(browser.send("PATCH", path() + "/records", body, csrf));
        assertThat(ack.get("changed").asBoolean()).isTrue();
        error(browser.send("PATCH", path() + "/records", body, csrf), 409, "SESSION_VERSION_CONFLICT");
        var changes = node(browser.get(path() + "/record-change-events")).get("events");
        var change = changes.valueStream().filter(e -> e.get("id").asString().equals(ack.get("changeEventIds").get(0).asString())).findFirst().orElseThrow();
        assertThat(change.at("/before/result/measurement/distanceSource").asString()).isEqualTo("CALCULATED");
        assertThat(change.at("/after/result/distanceKm").isNull()).isTrue();
        assertThat(change.at("/after/result/timerMs").asLong()).isEqualTo(1800000);
        assertThat(change.at("/after/result/measurement/actualInclinePercent").asString()).isEqualTo("0");
        assertThat(count("record_change_events")).isEqualTo(5);assertThat(eventCount()).isZero();
        assertThat(jdbc.queryForMap("SELECT initial_plan_snapshot::text,applied_plan_snapshot::text,completion_assessment_snapshot::text,last_snapshot_hash,last_workout_synced_at FROM workout_sessions WHERE id=?",session)).isEqualTo(sealed);
    }
    @Test void stairsRoutineAndResultsKeepDistinctExercisesAndDiscardHeartRate() throws Exception {
        var plans = new ArrayList<Map<String, Object>>();
        for (String name : List.of("계단 오르기", "스텝밀")) {
            var plan = cardioPlan();
            plan.put("kind", "STAIRS");
            plan.put("name", name);
            plan.put("activityId", CatalogFixtures.STAIRS);
            plan.put("standardExerciseId", CatalogFixtures.reviewedCardio(jdbc, name, CatalogFixtures.STAIRS));
            plan.put("targetSeconds", 60);
            plan.put("heartRateBpm", Map.of("min", 120, "max", 155));
            plans.add(plan);
        }
        routine = UUID.randomUUID();
        var create = routineBody();
        create.put("weightPlacements", List.of());
        var added = plans.stream().map(plan -> Map.of("id", (Object) UUID.randomUUID(), "plan", plan)).toList();
        create.put("cardioPlacements", added);
        var saved = node(browser.send("POST", "/api/v1/routines", json(create), csrf));
        assertThat(saved.get("cardioPlacements")).hasSize(2);
        var editedPlan = new LinkedHashMap<>(plans.getFirst());
        editedPlan.put("targetSeconds", 90);
        var existing = List.of(
                Map.of("mode","EXISTING","id",added.get(0).get("id"),"plan",editedPlan),
                Map.of("mode","EXISTING","id",added.get(1).get("id"),"plan",plans.get(1)));
        var edit = updateRoutine();
        edit.put("weightPlacements", List.of());
        edit.put("cardioPlacements", existing);
        assertThat(node(browser.send("PUT", routinePath(), json(edit), csrf))
                .at("/cardioPlacements/0/plan/targetSeconds").asInt()).isEqualTo(90);

        var base = initialState();
        var start = Instant.parse("2026-10-31T16:01:00Z");
        var facts = base.appliedPlan().cardioActivities().stream().map(a -> new Cardio(UUID.randomUUID(),
                a.sessionActivityId(), "COMPLETED", start, start.plusSeconds(60),
                new CardioValue(60000L, 60000L, false, null, 140))).toList();
        var invalid = new Cardio(facts.getFirst().id(), facts.getFirst().sessionActivityId(), "COMPLETED", start,
                start.plusSeconds(60), new CardioValue(60000L, 60000L, false, "0.25", 140));
        error(save(1, state(base,List.of(),List.of(invalid),List.of(),List.of(),List.of())), 400, "INVALID_REQUEST");
        var completed = state(base,List.of(),facts,List.of(),List.of(),List.of());
        node(save(1, completed));
        node(finish(1, completed));
        var correction = Map.of("id", facts.getFirst().id(), "averageBpm", 145, "activeMs", 65000, "corrected", true);
        node(patchRecords(List.of(),List.of(correction),List.of(),List.of()));
        var detail = node(browser.get(path()));
        assertThat(detail.at("/initialPlan/cardioActivities")).extracting(row -> row.at("/plan/name").asString())
                .containsExactly("계단 오르기","스텝밀");
        assertThat(detail.at("/snapshot/state/cardioResults")).allSatisfy(row -> assertThat(row.at("/result/distanceKm").isNull()).isTrue());
        assertThat(detail.at("/snapshot/state/cardioResults")).hasSize(2)
                .allSatisfy(row -> assertThat(row.at("/result/averageBpm").isNull()).isTrue());
        var overview = node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02"));
        assertThat(overview.at("/cardioByKind/0/kind").asString()).isEqualTo("STAIRS");
        assertThat(overview.at("/cardioByCategory/0/category").asString()).isEqualTo("WALKING");
        assertThat(overview.at("/cardioByCategory/0/activeMs").asString()).isEqualTo("125000");
        assertThat(overview.at("/cardioByKind/0/distanceKm").isNull()).isTrue();
    }

    @Test void savedCardioIdentitySurvivesRenameAndUnpublicationAndAggregatesByActivityCategory() throws Exception {
        var outdoor = CatalogFixtures.reviewedCardio(jdbc, "야외 러닝", CatalogFixtures.OUTDOOR);
        var addedId = UUID.randomUUID();
        jdbc.update("UPDATE standard_exercise SET splits_reviewed=false,name='renamed before START' WHERE id=?", cardioStandard);
        var base = initialState();
        assertThat(base.appliedPlan().cardioActivities().getFirst().plan().get("name").asString()).isEqualTo("run");
        var treadmillId = base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        var outdoorPlan = cardioPlan();
        outdoorPlan.put("kind", "OUTDOOR");
        outdoorPlan.put("name", "야외 러닝");
        outdoorPlan.put("activityId", CatalogFixtures.OUTDOOR);
        outdoorPlan.put("standardExerciseId", outdoor);
        var identities = new ArrayList<>(base.sessionExercises());
        identities.add(new Exercise(addedId, "CARDIO", outdoor));
        var plans = new ArrayList<>(base.appliedPlan().cardioActivities());
        plans.add(new CardioPlan(addedId, JSON.valueToTree(outdoorPlan)));
        var two = new State(identities, new Plan(2, base.appliedPlan().weightExercises(), plans),
                List.of(), List.of(), List.of(), List.of(), List.of());
        node(save(1, two));
        jdbc.update("UPDATE standard_exercise SET is_active=false,name='새 이름' WHERE id IN (?,?)", cardioStandard, outdoor);
        var oldActivity = jdbc.queryForObject("SELECT name FROM cardio_activity_catalog WHERE id=?", String.class, CatalogFixtures.TREADMILL);
        jdbc.update("UPDATE cardio_activity_catalog SET active=false,name='새 활동명' WHERE id=?", CatalogFixtures.TREADMILL);
        try {
            assertThat(node(save(1, two)).get("duplicate").asBoolean()).isTrue();
            assertThat(jdbc.queryForList("SELECT standard_exercise_id FROM session_exercises WHERE session_id=? AND kind='CARDIO'",
                    UUID.class, session)).containsExactlyInAnyOrder(cardioStandard, outdoor);
            var start = Instant.parse("2026-10-31T16:01:00Z");
            var end = start.plusSeconds(60);
            var completed = state(two, List.of(), List.of(
                    new Cardio(UUID.randomUUID(), treadmillId, "COMPLETED", start, end,
                            new CardioValue(60000L, 60000L, false, "0.1", null, new CardioMeasurement(null, "MANUAL", null))),
                    new Cardio(UUID.randomUUID(), addedId, "COMPLETED", start, end,
                            new CardioValue(60000L, 60000L, false, "0.2", null, new CardioMeasurement(null, "MANUAL", null)))),
                    List.of(), List.of(), List.of());
            node(finish(2, completed));
            var overview = node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02"));
            assertThat(overview.get("cardioByKind")).extracting(e -> e.get("kind").asString())
                    .containsExactly("OUTDOOR", "TREADMILL");
            var running = overview.get("cardioByCategory").get(0);
            assertThat(running.get("category").asString()).isEqualTo("RUNNING");
            assertThat(running.get("activeMs").asString()).isEqualTo("120000");
            assertThat(running.get("distanceKm").asString()).isEqualTo("0.3");
        } finally {
            jdbc.update("UPDATE cardio_activity_catalog SET active=true,name=? WHERE id=?", oldActivity, CatalogFixtures.TREADMILL);
        }
    }

    @Test void unpublishingWeightsBlocksNewSelectionButPreservesActiveAndClosedRecords() throws Exception {
        var base = initialState();
        var reviews = app.getBean(CatalogReviewService.class);
        var review = reviews.get(exercise);
        var current = review.content();
        var unpublished = new CatalogReviewService.Content("변경된 표준명", current.aliases(), current.exerciseType(),
                current.recordMethod(), current.equipmentDescription(), current.jointType(), current.instructionsKo(),
                current.primary(), current.secondary(), current.pplSplit(), current.frontBackSplit(), current.reviewedRegionCode(), false, current.splitsReviewed());
        reviews.replace(exercise, new CatalogReviewService.Change(review.updatedAt(), unpublished, null));

        var added = UUID.randomUUID();
        var identities = new ArrayList<>(base.sessionExercises());
        identities.add(new Exercise(added, "WEIGHT", exercise));
        var weights = new ArrayList<>(base.appliedPlan().weightExercises());
        weights.add(new WeightPlan(added, 1, 6, 10, null, null));
        var newSelection = new State(identities, new Plan(2, weights, base.appliedPlan().cardioActivities()),
                List.of(), List.of(), List.of(), List.of(), List.of());
        error(save(1, newSelection), 404, "EXERCISE_NOT_FOUND");
        var performed = confirmed(base, new int[]{8}, new Context("INITIAL_APPROVED", null));
        node(save(1, performed));
        node(finish(1, performed));
        var sealed = closureFacts();
        var first = performed.performedSets().getFirst();
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(first.id(), "60", 9)), List.of(), List.of(), List.of()));
        assertThat(closureFacts()).isEqualTo(sealed);
        assertThat(jdbc.queryForObject("SELECT standard_exercise_id FROM session_exercises WHERE id=?", UUID.class,
                first.sessionExerciseId())).isEqualTo(exercise);
    }

    @Test void legacyCardioRequestsRemainExactAndTargetSpeedNeverBecomesActualSpeed() throws Exception {
        jdbc.update("UPDATE routine_cardio_placements SET standard_exercise_id=NULL, activity_id=NULL WHERE id=?", cardio);
        var base=initialState();UUID activity=base.appliedPlan().cardioActivities().getFirst().sessionActivityId();var target=cardioPlan();target.put("intensity",Map.of("mode","SPEED","value","8"));
        target.remove("standardExerciseId");target.remove("activityId");
        var applied=new State(base.sessionExercises(),new Plan(2,base.appliedPlan().weightExercises(),List.of(new CardioPlan(activity,JSON.valueToTree(target)))),List.of(),List.of(),List.of(),List.of(),List.of());
        var actual=new Cardio(UUID.randomUUID(),activity,"COMPLETED",Instant.parse("2026-10-31T16:01:00Z"),Instant.parse("2026-10-31T16:02:00Z"),new CardioValue(60000L,60000L,false,null,null));
        var value=state(applied,List.of(),List.of(actual),List.of(),List.of(),List.of());String frozen=json(saveBody(1,value));assertThat(frozen).doesNotContain("measurement");
        node(browser.send("PUT",path()+"/snapshot",frozen,csrf));var before=row();assertThat(node(browser.send("PUT",path()+"/snapshot",frozen,csrf)).get("duplicate").asBoolean()).isTrue();assertThat(row()).isEqualTo(before);
        var result=node(browser.get(path())).get("snapshot").get("state").get("cardioResults").get(0).get("result");assertThat(result.get("distanceKm").isNull()).isTrue();assertThat(result.has("measurement")).isFalse();
        node(finish(1,value));var stats=node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02"));assertThat(stats.get("cardioByKind").get(0).get("distanceKm").isNull()).isTrue();assertThat(stats.get("cardioByKind").get(0).get("recordsWithoutDistance").asString()).isEqualTo("1");
    }
    private UUID assistanceExercise() {
        var assisted = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO standard_exercise (id,name,load_semantics,muscle_targets_reviewed,splits_reviewed,
                        ppl_split,front_back_split,reviewed_region_code)
                SELECT ?, '어시스트 풀업', 'ASSISTANCE', true, true, ppl_split,front_back_split,reviewed_region_code
                FROM standard_exercise WHERE id=?
                """, assisted, exercise);
        jdbc.update("""
                INSERT INTO exercise_muscle (standard_exercise_id,muscle_id,role,primary_order)
                SELECT ?,muscle_id,role,primary_order FROM exercise_muscle WHERE standard_exercise_id=?
                """, assisted, exercise);
        return assisted;
    }

    @Test void takeoverCarriesAssistanceMetadataForAnAddedExercise() throws Exception {
        var assisted = assistanceExercise();
        var base = initialState();
        var item = UUID.randomUUID();
        var registry = new ArrayList<>(base.sessionExercises());
        registry.add(new Exercise(item,"WEIGHT",assisted));
        var weights = new ArrayList<>(base.appliedPlan().weightExercises());
        weights.add(new WeightPlan(item,3,6,10,null,"STACK"));
        var snapshot = new State(registry,new Plan(2,weights,base.appliedPlan().cardioActivities()),
                List.of(),List.of(),List.of(),List.of(),List.of());
        node(save(1,snapshot));
        try (var other = new Browser()) {
            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            other.login(email);
            var takeover = node(other.send("POST",path()+"/takeover",json(takeoverBody(UUID.randomUUID(),"0")),other.csrf()));
            assertThat(takeover.get("writerEpoch").asString()).isEqualTo("1");
            assertThat(takeover.get("localRevision").asString()).isEqualTo("0");
            assertThat(takeover.get("loadSemanticsByExercise").get(item.toString()).asString()).isEqualTo("ASSISTANCE");
            assertThat(takeover.at("/snapshot/state/appliedPlan/weightExercises/1/loadType").asString()).isEqualTo("STACK");
        }
    }

    @Test void assistedWeightsAreStackOnlyAndSealReversedAdviceWithoutAddingVolume() throws Exception {
        var assisted = assistanceExercise();
        var next = UUID.randomUUID();
        var weight = equipment(Map.of("mode","NEW","id",next,"standardExerciseId",assisted,
                "setCount",3,"minReps",6,"maxReps",10,"initialWeightKg","50"));
        var edit = updateRoutine();
        edit.put("weightPlacements", List.of(weight));
        error(browser.send("PUT",routinePath(),json(edit),csrf),400,"INVALID_REQUEST");
        weight.put("loadType","STACK");
        var edited = node(browser.send("PUT",routinePath(),json(edit),csrf));
        assertThat(edited.at("/weightPlacements/0/loadSemantics").asString()).isEqualTo("ASSISTANCE");

        var start = node(start(startBody()));
        var base = JSON.treeToValue(start.at("/snapshot/state"), State.class);
        var item = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        assertThat(start.get("loadSemanticsByExercise").get(item.toString()).asString()).isEqualTo("ASSISTANCE");
        var badPlan = new State(base.sessionExercises(),
                new Plan(2, List.of(new WeightPlan(item,3,6,10,null,"PLATE")),base.appliedPlan().cardioActivities()),
                List.of(),List.of(),List.of(),List.of(),List.of());
        error(save(1,badPlan),422,"INVALID_SNAPSHOT");
        error(save(1,state(base,List.of(set(base,UUID.randomUUID(),1,"50",10,new Context("TODAY_ONLY",null))),
                List.of(),List.of(),List.of(),List.of())),422,"INVALID_SNAPSHOT");

        var sets = java.util.stream.IntStream.rangeClosed(1,3).mapToObj(i ->
                new SetValue(UUID.randomUUID(),item,i,"50",10,Instant.parse("2026-10-31T16:02:00Z").plusSeconds(i),
                        new Context("INITIAL_APPROVED",null),null,"STACK")).toList();
        var value = state(base,sets,List.of(),List.of(),List.of(),List.of());
        node(save(1,value));
        assertThat(node(save(1,value)).get("duplicate").asBoolean()).isTrue();
        assertThat(node(browser.get(path()+"/progress-assessment")).at("/evaluation/exercises/0/advice").asString()).isEqualTo("INCREASE");
        node(finish(1,value));
        var review = node(browser.get(path()+"/weight-review"));
        assertThat(review.at("/frozen/exercises/0/recommendedWeightKg").asString()).isEqualTo("45");
        assertThat(review.get("loadSemanticsByExercise").get(item.toString()).asString()).isEqualTo("ASSISTANCE");
        var approved = node(browser.send("POST",path()+"/weight-review-approvals",
                json(finalReviewBody(review,item,"50","45",UUID.randomUUID())),csrf));
        assertThat(approved.at("/approvals/0/nextWeightKg").asString()).isEqualTo("45");
        jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?",assisted);
        assertThat(node(browser.get(path())).get("loadSemanticsByExercise").get(item.toString()).asString()).isEqualTo("ASSISTANCE");
        var growth = node(browser.get("/api/v1/statistics/growth/exercises/"+assisted+"?period=all&timeZone=Asia%2FSeoul"));
        assertThat(growth.get("loadSemantics").asString()).isEqualTo("ASSISTANCE");
        assertThat(growth.at("/points/0/approvedWeightKg").asString()).isEqualTo("45");
        assertThat(growth.at("/points/1/performedWeightKg").asString()).isEqualTo("50");
        var totals = node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02")).at("/statistics/summary");
        assertThat(totals.get("completedSets").asString()).isEqualTo("3");
        assertThat(totals.get("volumeLoadKg").asString()).isEqualTo("0");
        var trend = node(browser.get("/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=EXERCISE&target="+assisted));
        assertThat(trend.at("/totals/volumeKg").asString()).isEqualTo("0");
        assertThat(trend.at("/totals/completedSets").asString()).isEqualTo("3");
        var seal = closureFacts();
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(sets.getFirst().id(),"0",9)),List.of(),List.of(),List.of()));
        assertThat(closureFacts()).isEqualTo(seal);
        assertThat(node(browser.get(path())).at("/snapshot/state/performedSets").valueStream().toList())
                .anyMatch(set -> set.get("weightKg").asString().equals("0"));
    }

    @Test void snapshotBoundsCountCompletedSetsAndAllowGapsInSetOrdinals() throws Exception {
        var base = initialState();
        var sets = new ArrayList<SetValue>();
        for (int ordinal = 2; ordinal <= 101; ordinal++) {
            sets.add(set(base, UUID.randomUUID(), ordinal, "999.999999", 999, new Context("TODAY_ONLY", null)));
        }
        var over = new ArrayList<>(sets);
        over.add(set(base, UUID.randomUUID(), 102, "1000", 1, new Context("TODAY_ONLY", null)));
        error(save(1, state(base, over, List.of(), List.of(), List.of(), List.of())), 400, "INVALID_REQUEST");
        assertThat(count("performed_sets")).isZero();
        node(save(1, state(base, sets, List.of(), List.of(), List.of(), List.of())));
        assertThat(count("performed_sets")).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT max(ordinal) FROM performed_sets WHERE session_id=?", Integer.class, session)).isEqualTo(101);
    }

    @Test void bodyweightRequiresAdditionalLoadForSnapshotAndFinishAndReplaysExplicitZero() throws Exception {
        routineEquipment(null,"BODYWEIGHT",0);
        var base = initialState();
        var performed = set(base, UUID.randomUUID(), 1, "0", 999, new Context("TODAY_ONLY", null));
        var invalid = Arrays.asList(null, new BodyweightLoad(null), new BodyweightLoad("-1"), new BodyweightLoad("1000.000001"));
        for (var extra : invalid) {
            var value = state(base, List.of(bodyweight(performed, extra)), List.of(), List.of(), List.of(), List.of());
            error(save(1, value), 400, "INVALID_REQUEST");
            error(finish(1, value), 400, "INVALID_REQUEST");
        }
        assertThat(count("performed_sets")).isZero();
        var value = state(base, List.of(bodyweight(performed, new BodyweightLoad("0"))), List.of(), List.of(), List.of(), List.of());
        node(save(1, value));
        assertThat(node(save(1, value)).get("duplicate").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT bodyweight_load->>'additionalWeightKg' FROM performed_sets WHERE id=?",String.class,performed.id())).isEqualTo("0");
        assertThatThrownBy(() -> jdbc.update("UPDATE performed_sets SET bodyweight_load=NULL WHERE id=?", performed.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        var next = bodyweight(set(base, UUID.randomUUID(), 2, "2.500001", 8, new Context("TODAY_ONLY", null)), new BodyweightLoad("2.500001"));
        var changed = state(base, List.of(value.performedSets().getFirst(), next), List.of(), List.of(), List.of(), List.of());
        node(save(2, changed));
        var restored = node(browser.get(path())).get("snapshot").get("state").get("performedSets");
        var loads = new TreeMap<Integer, String>();
        for (var performedSet : restored) {
            var load = performedSet.get("bodyweightLoad").get("additionalWeightKg").asString();
            assertThat(performedSet.get("weightKg").asString()).isEqualTo(load);
            loads.put(performedSet.get("ordinal").asInt(), load);
        }
        assertThat(loads).containsExactlyEntriesOf(new TreeMap<>(Map.of(1, "0", 2, "2.500001")));
        node(finish(2, changed));
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("20.000008");
    }

    @Test void bodyweightCorrectionPreservesOmittedLoadAndRejectsExplicitNullWithoutChangingClosure() throws Exception {
        routineEquipment(null,"BODYWEIGHT",0);
        var base = initialState();
        var extra = bodyweight(set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null)),new BodyweightLoad("10"));
        var value = state(base,List.of(extra),List.of(),List.of(),List.of(),List.of());
        node(finish(1,value));
        var sealed = closureFacts();
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(extra.id(),"60",9)),List.of(),List.of(),List.of()));
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("90");
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(extra.id(),"60",9,new BodyweightLoad("1000"))),List.of(),List.of(),List.of()));
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("9000");
        for (var correction : List.of(new WorkoutRecordData.SetCorrection(extra.id(),"60",9,new BodyweightLoad(null)),
                new WorkoutRecordData.SetCorrection(extra.id(),"1000.000001",9), new WorkoutRecordData.SetCorrection(extra.id(),"60",1000))) {
            error(patchRecords(List.of(correction), List.of(), List.of(), List.of()), 400, "INVALID_REQUEST");
        }
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(extra.id(),"60",9,new BodyweightLoad("0"))),List.of(),List.of(),List.of()));
        var corrected = node(browser.get(path())).at("/snapshot/state/performedSets/0");
        assertThat(corrected.at("/bodyweightLoad/additionalWeightKg").asString()).isEqualTo("0");
        assertThat(corrected.get("weightKg").asString()).isEqualTo("60");
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("0");
        var trend = node(browser.get("/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=ALL"));
        assertThat(trend.at("/days/0/volumeKg").asString()).isEqualTo("0");
        assertThat(node(browser.get(path()+"/record-change-events")).get("events").size()).isEqualTo(3);
        assertThat(closureFacts()).isEqualTo(sealed);
        assertThat(eventCount()).isZero();
        assertThat(routineVersion()).isEqualTo(1L);
    }
    @Test void bodyweightExtraOnlyCorrectionKeepsApprovedWeightAssessmentEligibleAndUnchanged() throws Exception {
        routineEquipment(null,"BODYWEIGHT",0);var base=initialState();
        var sets=new ArrayList<SetValue>();for(int n=1;n<=3;n++)sets.add(bodyweight(set(base,UUID.randomUUID(),n,"0",10,new Context("INITIAL_APPROVED",null)),new BodyweightLoad("60")));
        node(finish(1,state(base,sets,List.of(),List.of(),List.of(),List.of())));var before=currentExercise();assertThat(before.get("eligible").asBoolean()).isTrue();
        var sealed=closureFacts();node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(sets.getFirst().id(),"0",10,new BodyweightLoad("20"))),List.of(),List.of(),List.of()));
        assertThat(currentExercise()).isEqualTo(before);assertThat(closureFacts()).isEqualTo(sealed);assertThat(eventCount()).isZero();
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("1400");
        var review=node(browser.get(path()+"/weight-review"));
        assertThat(review.get("frozen").get("exercises").get(0).get("recommendedWeightKg").asString()).isEqualTo("62");
        var approved=node(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(review,sets.getFirst().sessionExerciseId(),"60","62",UUID.randomUUID())),csrf));
        assertThat(approved.get("approvals").get(0).get("nextWeightKg").asString()).isEqualTo("62");
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("1400");
    }
    @Test void nonBodyweightRecordsRejectExtraWithoutChangingExistingWeightOrApproval() throws Exception {
        var base=initialState();var original=set(base,UUID.randomUUID(),1,"60",8,new Context("INITIAL_APPROVED",null));
        var invalid=new SetValue(original.id(),original.sessionExerciseId(),1,"60",8,original.completedAt(),original.weightContext(),null,null,new BodyweightLoad("5"));
        error(save(1,state(base,List.of(invalid),List.of(),List.of(),List.of(),List.of())),400,"INVALID_REQUEST");
        node(finish(1,state(base,List.of(original),List.of(),List.of(),List.of(),List.of())));var sealed=closureFacts();
        error(patchRecords(List.of(new WorkoutRecordData.SetCorrection(original.id(),"60",8,new BodyweightLoad("5"))),List.of(),List.of(),List.of()),400,"INVALID_REQUEST");
        assertThat(bodyweightStatistics().get("volumeLoadKg").asString()).isEqualTo("480");assertThat(closureFacts()).isEqualTo(sealed);assertThat(eventCount()).isZero();
    }
    JsonNode bodyweightStatistics() throws Exception {return node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02")).get("statistics").get("summary");}
    static SetValue bodyweight(SetValue v,BodyweightLoad extra){return new SetValue(v.id(),v.sessionExerciseId(),v.ordinal(),v.weightKg(),v.reps(),v.completedAt(),v.weightContext(),null,"BODYWEIGHT",extra);}

    @ParameterizedTest @org.junit.jupiter.params.provider.CsvSource({"10,10,10,INCREASE","5,8,8,DECREASE","8,8,8,MAINTAIN"})
    void activeProgressAssessmentUsesSavedFactsWithoutSealingOrMutatingTheSession(int a,int b,int c,String advice) throws Exception {
        var base=initialState();var value=confirmed(base,new int[]{a,b,c},new Context("INITIAL_APPROVED",null));
        node(save(1,value));var before=row();
        var response=browser.get(path()+"/progress-assessment");var progress=node(response);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(progress.get("kind").asString()).isEqualTo("PROVISIONAL");
        assertThat(progress.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(progress.get("localRevision").asString()).isEqualTo("1");
        assertThat(progress.get("evaluation").get("exercises").get(0).get("advice").asString()).isEqualTo(advice);
        assertThat(row()).isEqualTo(before);
        assertThat(browser.get(path()+"/assessment").statusCode()).isEqualTo(404);
        try(var foreign=new Browser()) {
            foreign.login(UUID.randomUUID()+"@example.test");
            error(foreign.get(path()+"/progress-assessment"),404,"SESSION_NOT_FOUND");
        }
        node(finish(1,value));
        error(browser.get(path()+"/progress-assessment"),409,"SESSION_NOT_ACTIVE");
        assertThat(node(browser.get(path())).get("completionAssessment").get("exercises").get(0).get("advice").asString()).isEqualTo(advice);
    }

    void routineEquipment(UUID manufacturer,String load,long version) throws Exception {
        var input=updateRoutine();input.put("expectedVersion",Long.toString(version));input.put("name","session source");
        var nextPlacement = UUID.randomUUID();
        var weight=equipment(Map.of("mode","NEW","id",nextPlacement,"standardExerciseId",exercise,"initialWeightKg","60","setCount",3,"minReps",6,"maxReps",10));
        weight.put("manufacturerId",manufacturer);weight.put("loadType",load);input.put("weightPlacements",List.of(weight));
        assertThat(browser.send("PUT",routinePath(),json(input),csrf).statusCode()).isEqualTo(200);
        placement = nextPlacement;
    }
    static State planEquipment(State value,UUID manufacturer,String load) {
        var weights=value.appliedPlan().weightExercises().stream().map(p->new WeightPlan(p.sessionExerciseId(),p.setCount(),p.minReps(),p.maxReps(),manufacturer,load)).toList();
        return new State(value.sessionExercises(),new Plan(2,weights,value.appliedPlan().cardioActivities()),value.performedSets(),value.cardioResults(),value.deletedPerformedSetIds(),value.deletedCardioResultIds(),value.approvalRequests());
    }
    static SetValue equipmentSet(SetValue value,UUID manufacturer,String load) {
        return new SetValue(value.id(),value.sessionExerciseId(),value.ordinal(),value.weightKg(),value.reps(),value.completedAt(),value.weightContext(),manufacturer,load);
    }

    Map<String,Object> closedResolutionBody(State base,List<UUID> pending,String decision,Object next) {
        var body=resolutionBody(base,pending,decision,next);body.remove("editorDeviceId");body.remove("writerEpoch");body.remove("expectedLocalRevision");body.put("expectedVersion",body.remove("expectedSessionVersion"));body.put("expectedApprovalEventId",null);return body;
    }
    Map<String,Object> recordScope() { return new LinkedHashMap<>(Map.of("dataGeneration","0","expectedVersion",row().get("version").toString())); }
    Map<String,Object> recordEdit(List<WorkoutRecordData.SetCorrection> sets,List<?> cardio,List<UUID> deletedSets,List<UUID> deletedCardio) {
        var body=recordScope();body.put("setCorrections",sets);body.put("cardioCorrections",cardio);body.put("deletedPerformedSetIds",deletedSets);body.put("deletedCardioResultIds",deletedCardio);return body;
    }
    HttpResponse<String> patchRecords(List<WorkoutRecordData.SetCorrection> sets,List<?> cardio,List<UUID> deletedSets,List<UUID> deletedCardio)throws Exception {
        return browser.send("PATCH",path()+"/records",json(recordEdit(sets,cardio,deletedSets,deletedCardio)),csrf);
    }
    void close(String status,State state)throws Exception {
        if(status.equals("FINISHED"))node(finish(1,state));else {node(save(1,state));EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));node(browser.get(path()));}
    }
    Map<String,Object> closureFacts() {
        var copy=new LinkedHashMap<>(row());copy.remove("version");copy.remove("updated_at");copy.remove("deleted_at");return copy;
    }
    JsonNode currentExercise()throws Exception{return node(browser.get(path())).get("completionAssessment").get("exercises").get(0);}



    State measuredState(State s,boolean complete,List<WeightInterval> intervals){return new State(s.sessionExercises(),s.appliedPlan(),s.performedSets(),s.cardioResults(),s.deletedPerformedSetIds(),s.deletedCardioResultIds(),s.approvalRequests(),new WeightTiming(1,complete,intervals));}
    @Test void eighthWeightTimingSurvivesFinishCorrectionAndCannotChangeAfterClosure()throws Exception{
        var base=initialState();var interval=new WeightInterval(Instant.parse("2026-10-31T16:01:00Z"),Instant.parse("2026-10-31T16:02:30Z"),base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),1,UUID.randomUUID());
        var value=measuredState(confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null)),true,List.of(interval));
        node(finish(1,value));
        var saved=node(browser.get(path())).get("snapshot").get("state").get("weightTiming");assertThat(saved.get("complete").asBoolean()).isTrue();assertThat(saved.get("intervals").size()).isEqualTo(1);
        var before=row().get("weight_timing_snapshot");var edit=Map.of("dataGeneration","0","expectedVersion",row().get("version").toString(),"setCorrections",List.of(Map.of("id",value.performedSets().getFirst().id(),"weightKg","1","reps",1)),"cardioCorrections",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of());
        node(browser.send("PATCH",path()+"/records",json(edit),csrf));assertThat(row().get("weight_timing_snapshot")).isEqualTo(before);
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET weight_timing_snapshot=NULL WHERE id=?",session)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void eighthWeightTimingRejectsOverlapClockOverflowAndRewritingMeasuredIntervals()throws Exception{
        var base=initialState();var a=new WeightInterval(Instant.parse("2026-10-31T16:01:00Z"),Instant.parse("2026-10-31T16:02:00Z"),base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),1,UUID.randomUUID());
        var value=measuredState(base,true,List.of(a));node(save(1,value));
        var rewrite=measuredState(base,true,List.of(new WeightInterval(a.startedAt().plusSeconds(1),a.endedAt(),a.sessionExerciseId(),a.setOrdinal(),a.attemptId())));
        error(save(2,rewrite),422,"INVALID_SNAPSHOT");assertThat(node(browser.get(path())).get("snapshot").get("state").get("weightTiming").get("intervals").get(0).get("startedAt").asString()).isEqualTo(a.startedAt().toString());
        assertThat(save(2,measuredState(base,true,List.of(a,a))).statusCode()).isEqualTo(400);
        error(finish(2,measuredState(base,true,List.of(new WeightInterval(a.startedAt(),Instant.parse("2026-10-31T16:11:00Z"),a.sessionExerciseId(),a.setOrdinal(),a.attemptId())))),422,"CLOCK_CONTEXT_INVALID");
    }

    @Test void timedSetCancellationKeepsTheTimelineAndAllowsReplacementAndFinish() throws Exception {
        var start = SCENARIO_START;
        var saved = measuredSetAt(start.plusSeconds(30), start.plusSeconds(20));
        var original = saved.performedSets().getFirst();
        node(save(1, saved));

        var cancelled = measuredState(state(saved, List.of(), List.of(), List.of(original.id()), List.of(), List.of()),
                true, saved.weightTiming().intervals());
        assertThat(node(save(2, cancelled)).get("acceptedLocalRevision").asString()).isEqualTo("2");
        assertThat(jdbc.queryForMap("SELECT session_exercise_id, deleted_at FROM performed_sets WHERE id=?", original.id()))
                .containsEntry("session_exercise_id", null).hasEntrySatisfying("deleted_at", value -> assertThat(value).isNotNull());

        var replacement = new SetValue(UUID.randomUUID(), original.sessionExerciseId(), original.ordinal(),
                "65", 9, start.plusSeconds(27), original.weightContext(), original.manufacturerId(), original.loadType());
        var intervals = List.of(saved.weightTiming().intervals().getFirst(),
                new WeightInterval(start.plusSeconds(22), replacement.completedAt(), replacement.sessionExerciseId(), replacement.ordinal(), replacement.id()));
        var next = measuredState(state(saved, List.of(replacement), List.of(), List.of(original.id()), List.of(), List.of()), true, intervals);
        assertThat(node(save(3, next)).get("acceptedLocalRevision").asString()).isEqualTo("3");
        assertThat(node(save(3, next)).get("duplicate").asBoolean()).isTrue();
        var finish = finishBody(4, next);
        finish.put("endedAt", start.plusSeconds(30).toString());
        node(sendFinish(finish));
        var snapshot = node(browser.get(path())).get("snapshot").get("state");
        assertThat(JSON.treeToValue(snapshot.get("weightTiming"), WeightTiming.class)).isEqualTo(next.weightTiming());
        assertThat(JSON.treeToValue(snapshot.get("performedSets").get(0), SetValue.class)).isEqualTo(replacement);
        assertThat(snapshot.get("performedSets").size()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {3500, 5000})
    void weightTimingSavesAndFinishesWithBoundedClientClockSkew(long skewMillis) throws Exception {
        var serverNow = SCENARIO_START.plusSeconds(30);
        var intervalEnd = serverNow.plusMillis(skewMillis);
        var value = measuredSetAt(serverNow, intervalEnd);

        var saved = node(save(1, value));
        assertThat(saved.get("acceptedLocalRevision").asString()).isEqualTo("1");
        var body = finishBody(2, value);
        body.put("endedAt", intervalEnd.minusMillis(1).toString());
        error(sendFinish(body), 422, "CLOCK_CONTEXT_INVALID");
        assertThat(row().get("local_revision")).isEqualTo(1L);
        assertThat(row().get("status")).isEqualTo("ACTIVE");

        body.put("endedAt", intervalEnd.toString());
        var finished = node(sendFinish(body));
        assertThat(finished.get("status").asString()).isEqualTo("FINISHED");
        assertThat(finished.get("endedAt").asString()).isEqualTo(intervalEnd.toString());
        var detail = node(browser.get(path())).get("snapshot").get("state");
        assertThat(JSON.treeToValue(detail.get("weightTiming"), WeightTiming.class)).isEqualTo(value.weightTiming());
        assertThat(JSON.treeToValue(detail.get("performedSets").get(0), SetValue.class)).isEqualTo(value.performedSets().getFirst());
        assertThat(node(sendFinish(body)).get("duplicate").asBoolean()).isTrue();
        assertThat(count("performed_sets")).isEqualTo(1);
    }

    @Test
    void pastWorkoutDateSurvivesMidnightAndFixedSnapshotAndFinishReplays() throws Exception {
        calendarAt("2026-11-09T15:02:00Z");
        var start = startBody();
        start.put("startedAt", "2026-11-09T14:58:00Z");
        start.put("startedTimeZone", "Asia/Seoul");
        start.put("workoutDate", "2026-11-09");
        var started = start(start);
        assertThat(started.statusCode()).isEqualTo(201);
        var detail = node(started);
        var base = JSON.treeToValue(detail.get("snapshot").get("state"), State.class);
        var slot = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        var completed = Instant.parse("2026-11-09T15:00:30Z");
        var set = new SetValue(UUID.randomUUID(), slot, 1, "60.123456", 8, completed,
                new Context("TODAY_ONLY", null), null, null);
        var value = measuredState(state(base, List.of(set), List.of(), List.of(), List.of(), List.of()), true,
                List.of(new WeightInterval(Instant.parse("2026-11-09T14:59:30Z"), completed, slot, 1, set.id())));
        var first = save(1, value);
        var replay = save(1, value);
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(node(first).get("acceptedLocalRevision").asString()).isEqualTo("1");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(node(replay).get("duplicate").asBoolean()).isTrue();
        assertThat(replay.headers().firstValue("X-Request-ID")).isPresent()
                .isNotEqualTo(first.headers().firstValue("X-Request-ID"));
        var active = node(browser.get("/api/v1/workout-sessions/active")).get("session");
        assertThat(active.get("workoutDate").asString()).isEqualTo("2026-11-09");
        assertThat(active.get("writerEpoch").asString()).isEqualTo("0");
        var finish = finishBody(2, value);
        finish.put("endedAt", "2026-11-09T15:01:00Z");
        var finished = sendFinish(finish);
        assertThat(finished.statusCode()).isEqualTo(200);
        assertThat(node(finished).get("status").asString()).isEqualTo("FINISHED");
        assertThat(node(sendFinish(finish)).get("duplicate").asBoolean()).isTrue();
        var closed = node(browser.get(path()));
        assertThat(closed.get("workoutDate")).isEqualTo(detail.get("workoutDate"));
        assertThat(closed.get("initialPlan")).isEqualTo(detail.get("initialPlan"));
        assertThat(count("performed_sets")).isEqualTo(1);
    }

    @Test
    void weightTimingRejectsFutureIntervalsOutsideTheClockSkewLimit() throws Exception {
        var serverNow = SCENARIO_START.plusSeconds(30);
        var intervalEnd = serverNow.plusMillis(120_001);
        var value = measuredSetAt(serverNow, intervalEnd);

        error(save(1, value), 422, "CLOCK_CONTEXT_INVALID");
        var body = finishBody(1, value);
        body.put("endedAt", intervalEnd.toString());
        error(sendFinish(body), 422, "CLOCK_CONTEXT_INVALID");
        assertThat(row().get("local_revision")).isEqualTo(0L);
        assertThat(row().get("status")).isEqualTo("ACTIVE");
        assertThat(count("performed_sets")).isZero();
    }

    @Test
    void startAcceptsASmallClockDifferenceAndRefusesOneThatCouldNeverBeSaved() throws Exception {
        setClock(SCENARIO_START);
        var body = startBody();
        body.put("workoutDate", "2026-11-08");
        body.put("startedAt", SCENARIO_START.plusMillis(120_001).toString());
        error(start(body), 422, "CLOCK_CONTEXT_INVALID");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, owner.id())).isZero();

        var ahead = SCENARIO_START.plusSeconds(60);
        body.put("startedAt", ahead.toString());
        var started = start(body);
        assertThat(started.statusCode()).isEqualTo(201);
        var base = JSON.treeToValue(node(started).get("snapshot").get("state"), State.class);
        assertThat(save(1, base).statusCode()).isEqualTo(200);
    }

    private State measuredSetAt(Instant serverNow, Instant intervalEnd) throws Exception {
        setClock(serverNow);
        var start = startBody();
        start.put("startedAt", SCENARIO_START.toString());
        start.put("workoutDate", "2026-11-08");
        var base = JSON.treeToValue(node(start(start)).get("snapshot").get("state"), State.class);
        var exerciseId = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        var set = new SetValue(UUID.randomUUID(), exerciseId, 1, "60.123456", 8, intervalEnd,
                new Context("TODAY_ONLY", null), null, null);
        return measuredState(state(base, List.of(set), List.of(), List.of(), List.of(), List.of()),
                true, List.of(new WeightInterval(SCENARIO_START.plusSeconds(4), intervalEnd,exerciseId,1,set.id())));
    }

    @Test void timelineFinishesWithWaitExcludedAndSameTimeInSummaryListAndOverview() throws Exception {
        var base = initialState();
        Instant start = Instant.parse(startBody().get("startedAt").toString());
        var weight = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        var cardio = base.appliedPlan().cardioActivities().getFirst().sessionActivityId();
        var attempt = UUID.randomUUID();
        var set = new SetValue(attempt,weight,1,"60",8,start.plusSeconds(20),new Context("INITIAL_APPROVED",null),null,null);
        var activity = new Cardio(UUID.randomUUID(),cardio,"COMPLETED",start.plusSeconds(40),start.plusSeconds(70),
                new CardioValue(30_000L,45_000L,true,null,null));
        var firstEvidence = List.of(
                new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,start,start.plusSeconds(10),weight),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.WEIGHT,start.plusSeconds(10),start.plusSeconds(20),weight),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.REST,start.plusSeconds(20),start.plusSeconds(30),weight),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,start.plusSeconds(30),start.plusSeconds(40),cardio),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.CARDIO,start.plusSeconds(40),start.plusSeconds(70),cardio),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.COMPLETED_WAIT,start.plusSeconds(70),start.plusSeconds(90),null));
        var frozenWeight = new WeightInterval(start.plusSeconds(10),start.plusSeconds(20),weight,1,attempt);
        var value = new State(base.sessionExercises(),base.appliedPlan(),List.of(set),List.of(activity),List.of(),List.of(),List.of(),
                new WeightTiming(1,true,List.of(frozenWeight)),null,new WorkoutTiming.Timeline(1,start.plusSeconds(90),true,firstEvidence));
        node(save(1,value));
        assertThat(node(save(1,value)).get("duplicate").asBoolean()).isTrue();
        var full = new ArrayList<>(firstEvidence);
        full.add(new WorkoutTiming.Interval(WorkoutTiming.Phase.WEIGHT,start.plusSeconds(90),start.plusSeconds(95),weight));
        full.add(new WorkoutTiming.Interval(WorkoutTiming.Phase.COMPLETED_WAIT,start.plusSeconds(95),start.plusSeconds(100),null));
        var incomplete = new WeightInterval(start.plusSeconds(90),start.plusSeconds(95),weight,2,UUID.randomUUID());
        var ended = new State(value.sessionExercises(),value.appliedPlan(),value.performedSets(),value.cardioResults(),List.of(),List.of(),List.of(),
                new WeightTiming(1,true,List.of(frozenWeight,incomplete)),null,new WorkoutTiming.Timeline(1,start.plusSeconds(100),true,full));
        var changed = new ArrayList<>(full);
        changed.set(0,new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,start,start.plusSeconds(9),weight));
        var rewrite = new State(value.sessionExercises(),value.appliedPlan(),value.performedSets(),value.cardioResults(),List.of(),List.of(),List.of(),
                value.weightTiming(),null,new WorkoutTiming.Timeline(1,start.plusSeconds(100),false,changed));
        error(save(2,rewrite),422,"INVALID_SNAPSHOT");

        var finish = finishBody(2,ended);
        finish.put("endedAt",start.plusSeconds(100).toString());
        node(sendFinish(finish));
        assertThat(node(sendFinish(finish)).get("duplicate").asBoolean()).isTrue();
        var detail = node(browser.get(path()));
        var timing = detail.get("timing");
        assertThat(timing.get("officialWorkoutMs").asString()).isEqualTo("75000");
        assertThat(timing.get("observedWeightMs").asString()).isEqualTo("15000");
        assertThat(timing.get("cardioActiveMs").asString()).isEqualTo("45000");
        assertThat(node(browser.get(BASE+"/closed?view=ALL&limit=1")).at("/sessions/0/timing")).isEqualTo(timing);
        var overview = node(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02"));
        assertThat(overview.at("/statistics/officialWorkoutMs").asString()).isEqualTo("75000");

        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(set.id(),"60",9)),List.of(),List.of(),List.of()));
        var corrected = node(browser.get(path()));
        assertThat(corrected.get("completionAssessment")).isEqualTo(detail.get("completionAssessment"));
        assertThat(corrected.get("timing")).isEqualTo(timing);
        assertThat(corrected.get("recordCorrected").asBoolean()).isTrue();
        assertThat(node(browser.get(BASE+"/closed?view=ALL&limit=1")).at("/sessions/0/recordCorrected").asBoolean()).isTrue();
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET workout_timeline=NULL WHERE id=?",session))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test void timelineTakeoverCannotExtendOldEvidenceAndExpiryOnlyUsesAcknowledgedTime() throws Exception {
        var base = initialState();
        Instant started = Instant.parse(startBody().get("startedAt").toString());
        var prep = new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,started,started.plusSeconds(5),null);
        var timeline = new WorkoutTiming.Timeline(1,prep.endedAt(),true,List.of(prep));
        var first = new State(base.sessionExercises(),base.appliedPlan(),List.of(),List.of(),List.of(),List.of(),List.of(),null,null,timeline);
        node(save(1,first));
        UUID nextDevice = UUID.randomUUID();
        setClock(SCENARIO_START.plusSeconds(20));
        var taken = node(browser.send("POST",path()+"/takeover",json(takeoverBody(nextDevice,"0")),csrf));
        assertThat(taken.at("/snapshot/state/timeline/throughAt").asString()).isEqualTo(prep.endedAt().toString());
        error(save(2,first),409,"EDITOR_OWNERSHIP_LOST");
        var forged = JSON.valueToTree(first);
        var edited = (tools.jackson.databind.node.ObjectNode) forged.at("/timeline/phases/0");
        edited.put("endedAt",SCENARIO_START.toString());
        ((tools.jackson.databind.node.ObjectNode) forged.get("timeline")).put("throughAt",SCENARIO_START.toString());
        var body = new LinkedHashMap<String,Object>(Map.of("dataGeneration","0","editorDeviceId",nextDevice,
                "writerEpoch","1","localRevision","1","snapshot",forged));
        error(browser.send("PUT",path()+"/snapshot",json(body),csrf),422,"INVALID_SNAPSHOT");

        var second = new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,SCENARIO_START.plusSeconds(20),
                SCENARIO_START.plusSeconds(22),null);
        var exercise = base.appliedPlan().weightExercises().getFirst().sessionExerciseId();
        var work = new WorkoutTiming.Interval(WorkoutTiming.Phase.WEIGHT,second.endedAt(),second.endedAt().plusSeconds(1),exercise);
        var observed = new WeightTiming(1,false,List.of(new WeightInterval(work.startedAt(),work.endedAt(),exercise,1,UUID.randomUUID())));
        var partial = new WorkoutTiming.Timeline(1,work.endedAt(),false,List.of(prep,second,work));
        body.put("snapshot",new State(base.sessionExercises(),base.appliedPlan(),List.of(),List.of(),List.of(),List.of(),List.of(),observed,null,partial));
        node(browser.send("PUT",path()+"/snapshot",json(body),csrf));
        setClock(SCENARIO_START.plus(Duration.ofHours(24)).plusSeconds(30));
        var detail = node(browser.get(path()));
        assertThat(detail.get("status").asString()).isEqualTo("AUTO_CLOSED");
        assertThat(detail.get("endedAt").isNull()).isTrue();
        assertThat(detail.at("/timing/timingStatus").asString()).isEqualTo("PARTIAL");
        assertThat(detail.at("/timing/officialWorkoutMs").asString()).isEqualTo("0");
        assertThat(detail.at("/timing/knownWorkoutMs").asString()).isEqualTo("8000");
        assertThat(detail.at("/timing/nonPerformingMs").asString()).isEqualTo("7000");
        assertThat(detail.at("/timing/observedWeightMs").asString()).isEqualTo("1000");
    }

    @Test void timelineAutoClosureUsesCompletionAcknowledgedBeforeAnyWaitWasMeasured() throws Exception {
        var base = initialState();
        Instant started = Instant.parse(startBody().get("startedAt").toString());
        var facts = confirmed(base,new int[]{8,8,8},new Context("INITIAL_APPROVED",null));
        var last = facts.performedSets().getLast().completedAt();
        var cardio = completedCardio(base,UUID.randomUUID());
        var phases = List.of(
                new WorkoutTiming.Interval(WorkoutTiming.Phase.PREPARE_OR_MOVE,started,cardio.startedAt(),null),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.CARDIO,cardio.startedAt(),cardio.occurredAt(),cardio.sessionActivityId()),
                new WorkoutTiming.Interval(WorkoutTiming.Phase.WEIGHT,cardio.occurredAt(),last,facts.performedSets().getFirst().sessionExerciseId()));
        var timeline = new WorkoutTiming.Timeline(1,last,true,phases);
        var done = new State(base.sessionExercises(),base.appliedPlan(),facts.performedSets(),List.of(cardio),List.of(),List.of(),List.of(),null,null,timeline);
        node(save(1,done));

        EmailOtpFixtures.CLOCK.advance(Duration.ofHours(24));
        var closed = node(browser.get(path()));
        assertThat(closed.get("status").asString()).isEqualTo("AUTO_CLOSED");
        assertThat(closed.get("endedAt").isNull()).isTrue();
        assertThat(closed.at("/timing/officialWorkoutMs").asString()).isEqualTo("122000");
        node(patchRecords(List.of(),List.of(),List.of(facts.performedSets().getFirst().id()),List.of()));
        var timingAfterErasure = node(browser.get(path())).get("timing");
        assertThat(timingAfterErasure.get("timingStatus").asString()).isEqualTo("UNAVAILABLE");
        assertThat(timingAfterErasure.get("cardioActiveMs")).isEqualTo(closed.at("/timing/cardioActiveMs"));
    }

    @Test void eighthFinalApprovalStoresManualValueInsteadOfRecommendation()throws Exception{
        node(finish(1,confirmed(initialState(),new int[]{10,10,10},new Context("INITIAL_APPROVED",null))));
        var view=node(browser.get(path()+"/weight-review"));var item=view.get("frozen").get("exercises").get(0);
        var id=UUID.fromString(item.get("sessionExerciseId").asString());
        for (String invalid : List.of("-1", "1000.000001", "0.0000001")) {
            error(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(view,id,"60",invalid,UUID.randomUUID())),csrf),400,"INVALID_REQUEST");
        }
        assertThat(eventCount()).isZero();
        var saved=node(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(view,id,"60","61.5",UUID.randomUUID())),csrf));
        assertThat(saved.get("approvals").get(0).get("nextWeightKg").asString()).isEqualTo("61.5");
        assertThat(saved.get("frozen")).isEqualTo(view.get("frozen"));assertThat(jdbc.queryForObject("SELECT approved_weight FROM routine_weight_placements WHERE id=?",BigDecimal.class,placement)).isEqualByComparingTo("61.5");
    }

    Map<String,Object> finalReviewBody(JsonNode view,UUID exercise,String previous,String next,UUID request){
        var row=new LinkedHashMap<String,Object>(Map.of("id",request,"sessionExerciseId",exercise,"previousWeightKg",previous,"nextWeightKg",next));
        for(var entry:view.get("current")) if(entry.get("sessionExerciseId").asString().equals(exercise.toString())) {
            row.put("expectedApprovalEventId",entry.get("approvalEventId"));
        }
        return new LinkedHashMap<>(Map.of("dataGeneration","0","expectedVersion",view.get("version").asString(),
                "expectedRoutineVersion",view.get("routineVersion").asString(),"confirm",true,"approvals",List.of(row)));
    }
    @ParameterizedTest @ValueSource(strings={"INCREASE","DECREASE","MAINTAIN","UNAVAILABLE"})
    void sixthReviewPersistsFrozenGuidanceAndOnlyExplicitApprovals(String direction)throws Exception{
        var base=initialState();var context=new Context(direction.equals("UNAVAILABLE")?"TODAY_ONLY":"INITIAL_APPROVED",null);
        var values=confirmed(base,direction.equals("INCREASE")?new int[]{10,10,10}:direction.equals("DECREASE")?new int[]{5,8,8}:new int[]{8,8,8},context);
        node(finish(1,values));var frozen=row().get("completion_weight_review_snapshot");var view=node(browser.get(path()+"/weight-review"));
        var item=view.get("frozen").get("exercises").get(0);var id=UUID.fromString(item.get("sessionExerciseId").asString());
        assertThat(item.get("guidance").get("advice").asString()).isEqualTo(direction);assertThat(view.get("approvals").size()).isZero();
        assertThat(jdbc.queryForObject("SELECT jsonb_exists(completion_weight_review_snapshot#>'{exercises,0,guidance,sets,0}','reps') FROM workout_sessions WHERE id=?",Boolean.class,session)).isFalse();
        if(direction.equals("INCREASE")||direction.equals("DECREASE")){
            String next=direction.equals("INCREASE")?"62":"58";assertThat(item.get("recommendedWeightKg").asString()).isEqualTo(next);
            var body=finalReviewBody(view,id,"60",next,UUID.randomUUID());
            var deferred=new LinkedHashMap<>(body);deferred.put("confirm",false);
            error(browser.send("POST",path()+"/weight-review-approvals",json(deferred),csrf),400,"INVALID_REQUEST");
            assertThat(eventCount()).isZero();
            var saved=node(browser.send("POST",path()+"/weight-review-approvals",json(body),csrf));
            assertThat(saved.get("approvals").size()).isEqualTo(1);assertThat(saved.get("approvals").get(0).get("source").asString()).isEqualTo("WORKOUT_REVIEW");
            assertThat(jdbc.queryForObject("SELECT approved_weight FROM routine_weight_placements WHERE id=?",BigDecimal.class,placement)).isEqualByComparingTo(next);
            assertThat(eventCount()).isEqualTo(1);assertThat(routineVersion()).isEqualTo(1);
            assertThat(node(browser.send("POST",path()+"/weight-review-approvals",json(body),csrf)).get("approvals")).isEqualTo(saved.get("approvals"));
            assertThat(eventCount()).isEqualTo(1);
            var edit=new LinkedHashMap<String,Object>(Map.of("dataGeneration","0","expectedVersion",saved.get("version").asString(),"setCorrections",List.of(Map.of("id",values.performedSets().getFirst().id(),"weightKg","1","reps",1)),"cardioCorrections",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of()));
            node(browser.send("PATCH",path()+"/records",json(edit),csrf));
            var corrected=node(browser.get(path()+"/weight-review"));
            assertThat(corrected.get("frozen")).isEqualTo(view.get("frozen"));
            assertThat(corrected.get("approvals")).isEqualTo(saved.get("approvals"));
            assertThat(node(browser.send("POST",path()+"/weight-review-approvals",json(body),csrf))).isEqualTo(corrected);
            assertThat(eventCount()).isEqualTo(1);
        }else error(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(view,id,"60","62",UUID.randomUUID())),csrf),409,"SOURCE_NOT_APPROVABLE");
        assertThat(row().get("completion_weight_review_snapshot")).isEqualTo(frozen);
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET completion_weight_review_snapshot='{}'::jsonb WHERE id=?",session)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void sixthReviewRejectsNewerApprovalVersionAndCannotRelabelRoutineEditorAsSessionApproval()throws Exception{
        var base=initialState();node(finish(1,confirmed(base,new int[]{10,10,10},new Context("INITIAL_APPROVED",null))));
        var view=node(browser.get(path()+"/weight-review"));var id=UUID.fromString(view.get("frozen").get("exercises").get(0).get("sessionExerciseId").asString());
        var old=finalReviewBody(view,id,"60","62",UUID.randomUUID());
        var edit=updateRoutine();edit.put("weightApprovals",List.of(Map.of("placementId",placement,"nextApprovedWeightKg","65","occurredAt","2026-11-08T03:00:00Z")));
        node(browser.send("PUT",routinePath(),json(edit),csrf));
        error(browser.send("POST",path()+"/weight-review-approvals",json(old),csrf),409,"RESOLUTION_CONFLICT");
        var latest=node(browser.get(path()+"/weight-review"));assertThat(latest.get("approvals").size()).isZero();
        assertThat(latest.get("current").get(0).get("approvedWeightKg").asString()).isEqualTo("65");assertThat(eventCount()).isEqualTo(1);
        var refreshed=finalReviewBody(latest,id,"65","62",UUID.randomUUID());
        error(browser.send("POST",path()+"/weight-review-approvals",json(refreshed),csrf),409,"RESOLUTION_CONFLICT");
        assertThat(eventCount()).isEqualTo(1);

        edit.put("expectedVersion","1");
        edit.put("weightApprovals",List.of(Map.of("placementId",placement,"nextApprovedWeightKg","60","occurredAt","2026-11-08T03:00:00Z")));
        node(browser.send("PUT",routinePath(),json(edit),csrf));
        var returned=node(browser.get(path()+"/weight-review"));
        assertThat(returned.get("current").get(0).get("approvedWeightKg").asString()).isEqualTo("60");
        assertThat(returned.get("current").get(0).get("approvalEventId").isNull()).isFalse();
        assertThat(returned.get("current").get(0).get("available").asBoolean()).isFalse();
        error(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(returned,id,"60","62",UUID.randomUUID())),csrf),409,"RESOLUTION_CONFLICT");
        assertThat(eventCount()).isEqualTo(2);
    }


    @Test void sixthSelectedApprovalIsAtomicAndLeavesOtherExercisesUnapproved()throws Exception{
        var second=UUID.randomUUID();var update=updateRoutine();
        var placements=new ArrayList<Object>((List<?>)update.get("weightPlacements"));
        placements.add(equipment(Map.of("mode","NEW","id",second,"standardExerciseId",exercise,"setCount",3,"minReps",6,"maxReps",10,"initialWeightKg","60")));
        update.put("weightPlacements",placements);node(browser.send("PUT",routinePath(),json(update),csrf));
        var base=initialState();var sets=new ArrayList<SetValue>();
        for(var p:base.appliedPlan().weightExercises())for(int i=1;i<=3;i++)sets.add(new SetValue(UUID.randomUUID(),p.sessionExerciseId(),i,"60",p==base.appliedPlan().weightExercises().getFirst()?10:5,Instant.parse("2026-10-31T16:02:00Z"),new Context("INITIAL_APPROVED",null),null,null));
        node(finish(1,state(base,sets,List.of(),List.of(),List.of(),List.of())));
        var view=node(browser.get(path()+"/weight-review"));UUID a=base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),b=base.appliedPlan().weightExercises().getLast().sessionExerciseId();
        var first=finalReviewBody(view,a,"60","62",UUID.randomUUID());node(browser.send("POST",path()+"/weight-review-approvals",json(first),csrf));
        var partial=node(browser.get(path()+"/weight-review"));assertThat(partial.get("approvals").size()).isEqualTo(1);
        var batch=finalReviewBody(partial,b,"60","58",UUID.randomUUID());
        var choices=new ArrayList<Object>((List<?>)batch.get("approvals"));choices.add(((List<?>)finalReviewBody(partial,a,"62","64",UUID.randomUUID()).get("approvals")).getFirst());batch.put("approvals",choices);
        error(browser.send("POST",path()+"/weight-review-approvals",json(batch),csrf),409,"RESOLUTION_CONFLICT");
        assertThat(eventCount()).isEqualTo(1);assertThat(node(browser.get(path()+"/weight-review")).get("approvals").size()).isEqualTo(1);
        node(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(partial,b,"60","58",UUID.randomUUID())),csrf));
        assertThat(node(browser.get(path()+"/weight-review")).get("approvals").size()).isEqualTo(2);
        assertThat(eventCount()).isEqualTo(2);assertThat(row().get("completion_weight_review_snapshot")).isNotNull();
    }

    @Test void finalReviewAfterErasureRejectsRemovedGuidanceAndKeepsRemainingChoice() throws Exception {
        var second=UUID.randomUUID();var update=updateRoutine();
        var placements=new ArrayList<Object>((List<?>)update.get("weightPlacements"));
        placements.add(equipment(Map.of("mode","NEW","id",second,"standardExerciseId",exercise,"setCount",3,"minReps",6,"maxReps",10,"initialWeightKg","60")));
        update.put("weightPlacements",placements);node(browser.send("PUT",routinePath(),json(update),csrf));
        var base=initialState();var sets=new ArrayList<SetValue>();
        for(var plan:base.appliedPlan().weightExercises())for(int i=1;i<=3;i++)sets.add(new SetValue(UUID.randomUUID(),plan.sessionExerciseId(),i,"60",10,
                Instant.parse("2026-10-31T16:02:00Z"),new Context("INITIAL_APPROVED",null),null,null));
        node(finish(1,state(base,sets,List.of(),List.of(),List.of(),List.of())));
        var before=node(browser.get(path()+"/weight-review"));
        var erased=sets.getFirst();var surviving=sets.getLast().sessionExerciseId();
        var stale=finalReviewBody(before,erased.sessionExerciseId(),"60","62",UUID.randomUUID());
        node(patchRecords(List.of(),List.of(),List.of(erased.id()),List.of()));
        error(browser.send("POST",path()+"/weight-review-approvals",json(stale),csrf),409,"SESSION_VERSION_CONFLICT");
        var current=node(browser.get(path()+"/weight-review"));
        assertThat(current.at("/frozen/exercises").size()).isEqualTo(1);
        assertThat(current.at("/frozen/exercises/0/sessionExerciseId").asString()).isEqualTo(surviving.toString());
        error(browser.send("POST",path()+"/weight-review-approvals",json(finalReviewBody(current,erased.sessionExerciseId(),"60","62",UUID.randomUUID())),csrf),409,"SOURCE_NOT_APPROVABLE");
        assertThat(eventCount()).isZero();
        var body=finalReviewBody(current,surviving,"60","62",UUID.randomUUID());
        var saved=node(browser.send("POST",path()+"/weight-review-approvals",json(body),csrf));
        assertThat(node(browser.send("POST",path()+"/weight-review-approvals",json(body),csrf))).isEqualTo(saved);
        assertThat(eventCount()).isEqualTo(1);
        assertThat(saved.at("/frozen/exercises")).isEqualTo(current.at("/frozen/exercises"));
    }

    private static final String RESET = "/api/v1/account/workout-reset";
    private static final String SETTINGS = "/api/v1/workout-settings";
    private static final String MEMOS = "/api/v1/exercise-combination-memos/";
    private static final String IMPORT = "/api/v1/routines/import";

    private Map<String, Object> guideRow() {
        return jdbc.queryForMap("SELECT *,xmin::text AS revision FROM user_guide_states WHERE user_id=?", owner.id());
    }

    private Map<String, Object> saveGuide() throws Exception {
        var guide = node(browser.send("PATCH", "/api/v1/guide-states", json(Map.of("expectedUserId", owner.id(),
                "guide", "workout", "state", "COMPLETED", "source", "AUTO")), csrf));
        assertThat(guide.get("showReplayHint").asBoolean()).isTrue();
        return guideRow();
    }

    @Test void workoutResetDeletesPhysicalHistoryAndKeepsTheAccountAndBothSessions() throws Exception {
        var guideBefore = saveGuide();
        String manufacturerSettings = SETTINGS + "/manufacturers";
        UUID preferredMaker = CatalogFixtures.manufacturer(jdbc);
        var preference = node(browser.send("PUT", manufacturerSettings,
                json(Map.of("dataGeneration", "0", "expectedVersion", "0", "useAll", false,
                        "selectedIds", List.of(preferredMaker))), csrf));
        var benchmark = initialState();
        node(finish(1, confirmed(benchmark, new int[]{10, 10, 10}, new Context("INITIAL_APPROVED", null))));
        session = UUID.randomUUID();
        var original = initialState();
        var approval = approval(original, 1, null, 0, "60", "65");
        var set = set(original, UUID.randomUUID(), 1, "65", 10, new Context("APPROVAL_REQUEST", approval.id()));
        var performed = state(original, List.of(set), List.of(completedCardio(original, UUID.randomUUID())),
                List.of(), List.of(), List.of(approval));
        node(finish(1, performed));
        var ended = session;
        // The live schema allows a request to rely on an event that itself references the request.
        jdbc.update("""
                UPDATE session_weight_approval_requests r SET expected_approval_event_id = e.id
                FROM progress_change_events e WHERE r.id = e.approval_request_id AND r.id = ?
                """, approval.id());
        assertThat(jdbc.queryForObject("SELECT expected_approval_event_id FROM session_weight_approval_requests WHERE id=?",
                UUID.class, approval.id())).isNotNull();
        node(patchRecords(List.of(new WorkoutRecordData.SetCorrection(set.id(), "66", 9)), List.of(), List.of(), List.of()));
        var assignment = List.of(Map.of("dayOfWeek", 1, "routineId", routine));
        node(browser.send("PUT", schedulePath(), json(scheduleBody("0", assignment)), csrf));

        var memo = json(Map.of("dataGeneration", "0", "writerId", UUID.randomUUID(), "writerRevision", "1", "text", "seat 3"));
        node(browser.send("PUT", MEMOS + exercise, memo, csrf));
        var file = node(browser.send("POST", "/api/v1/routines/export",
                json(Map.of("dataGeneration", "0", "routineIds", List.of(routine))), csrf));
        var importBody = Map.of("dataGeneration", "0", "requestId", UUID.randomUUID(), "file", file);
        var imported = node(browser.send("POST", IMPORT, json(importBody), csrf)).at("/routineIds/0").asString();
        assertThat(browser.send("DELETE", "/api/v1/routines/" + imported,
                json(Map.of("dataGeneration", "0", "expectedVersion", "0")), csrf).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForMap("SELECT import_request_id, deleted_at FROM routines WHERE id=?::uuid", imported))
                .doesNotContainValue(null);

        session = UUID.randomUUID();
        var active = initialState();
        var activeId = session;
        node(save(1, confirmed(active, new int[]{8}, new Context("INITIAL_APPROVED", null))));
        assertThat(row().get("status")).isEqualTo("ACTIVE");
        addResetDeloadEvidence();
        node(browser.send("PATCH", SETTINGS,
                """
                {"dataGeneration":"0","expectedVersion":"0","rest":[{"minReps":1,"maxReps":null,"seconds":37}],"alerts":{"volume":12}}
                """, csrf));

        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", owner.id());
        jdbc.update("""
                INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com',?)
                """, UUID.randomUUID(), owner.id(), UUID.randomUUID().toString());
        jdbc.update("INSERT INTO exercise_video_usage(user_id,usage_date,daily_attempts,monthly_attempts) VALUES (?, CURRENT_DATE,2,3)", owner.id());
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try (var secondDevice = new Browser(); var other = new Browser()) {
            secondDevice.login(email);
            other.login(UUID.randomUUID() + "@example.test");
            var otherId = UUID.fromString(node(other.get("/api/v1/auth/session")).get("userId").asString());
            var otherRoutine = routineBody();
            otherRoutine.put("id", UUID.randomUUID());
            otherRoutine.put("weightPlacements", List.of(equipment(Map.of("id", UUID.randomUUID(),
                    "standardExerciseId", exercise, "setCount", 3, "minReps", 6, "maxReps", 10, "initialWeightKg", "60"))));
            otherRoutine.put("cardioPlacements", List.of());
            node(other.send("POST", "/api/v1/routines", json(otherRoutine), other.csrf()));
            var otherBefore = node(other.get("/api/v1/routines"));
            var otherSettings = node(other.get(SETTINGS));
            var deviceEndpoint = "/api/v1/auth/devices/current";
            assertThat(browser.send("PATCH", deviceEndpoint, json(Map.of("executionEnvironment", "BROWSER")), csrf).statusCode())
                    .isEqualTo(204);
            assertThat(secondDevice.send("PATCH", deviceEndpoint,
                    json(Map.of("executionEnvironment", "STANDALONE")), secondDevice.csrf()).statusCode()).isEqualTo(204);
            var currentDevices = jdbc.queryForList("SELECT * FROM auth_device_sessions WHERE user_id=? ORDER BY device_id", owner.id());
            var identities = jdbc.queryForList("SELECT * FROM auth_identities WHERE user_id=? ORDER BY id", owner.id());
            var contact = jdbc.queryForMap("SELECT to_jsonb(contact) FROM auth_identities contact WHERE provider='email' AND user_id=?", owner.id());
            var account = jdbc.queryForMap("SELECT id,nickname,created_at,updated_at FROM users WHERE id=?", owner.id());
            var catalog = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);
            var usage = jdbc.queryForMap("SELECT * FROM exercise_video_usage WHERE user_id=?", owner.id());
            var access = jdbc.queryForMap("SELECT * FROM exercise_video_access WHERE user_id=?", owner.id());

            var workoutTables = List.of("routines", "routine_weight_placements", "routine_cardio_placements",
                    "routine_plan_history", "weekly_schedule_presets", "weekly_schedule_state", "weekly_schedule_versions",
                    "workout_calendar_control", "daily_training_assessments", "workout_sessions", "session_exercises",
                    "workout_assessment_benchmarks", "progress_change_events", "exercise_combination_memos",
                    "deload_analysis_versions", "deload_weekly_assessments", "deload_periods", "deload_temporary_plans",
                    "user_workout_settings");
            var sessionTables = List.of("performed_sets", "cardio_results", "record_change_events", "session_weight_approval_requests");
            for (String table : workoutTables) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=? AND data_generation=0",
                        Long.class, owner.id())).as("before reset: %s", table).isPositive();
            }
            for (String table : sessionTables) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE session_id IN (?,?)",
                        Long.class, ended, activeId)).as("before reset: %s", table).isPositive();
            }
            var memoId = jdbc.queryForObject("SELECT id FROM exercise_combination_memos WHERE user_id=?", UUID.class, owner.id());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_combination_memo_writers WHERE memo_id=?", Long.class, memoId))
                    .isOne();
            var startedBefore = jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class);
            assertThat(node(resetWorkout(browser, csrf, "0"))).isEqualTo(JSON.readTree("""
                    {"dataGeneration":"1"}
                    """));
            for (String table : workoutTables) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=? AND data_generation=0",
                        Long.class, owner.id())).as("after reset: %s", table).isZero();
            }
            for (String table : sessionTables) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE session_id IN (?,?)",
                        Long.class, ended, activeId)).as("after reset: %s", table).isZero();
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_combination_memo_writers WHERE memo_id=?", Long.class, memoId))
                    .isZero();
            var afterPreferences = node(browser.get(manufacturerSettings));
            assertThat(afterPreferences.get("dataGeneration").asString()).isEqualTo("1");
            assertThat(afterPreferences.get("selectedIds")).isEqualTo(preference.get("selectedIds"));
            assertThat(afterPreferences.get("version")).isEqualTo(preference.get("version"));
            assertThat(afterPreferences.get("lockedIds")).isEmpty();
            var resetSettings = node(browser.get(SETTINGS));
            assertThat(resetSettings.get("rest")).isEqualTo(otherSettings.get("rest"));
            assertThat(resetSettings.get("alerts")).isEqualTo(otherSettings.get("alerts"));
            assertThat(resetSettings.get("version").asString()).isEqualTo("0");
            assertThat(node(browser.get("/api/v1/routines")).get("routines")).isEmpty();
            assertThat(guideRow()).isEqualTo(guideBefore);
            assertThat(node(browser.get("/api/v1/guide-states")).at("/states/workout").asString()).isEqualTo("COMPLETED");
            assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();
            var schedule = node(browser.get("/api/v1/weekly-schedule"));
            assertThat(schedule.get("presets")).hasSize(1);
            assertThat(schedule.at("/presets/0/assignments")).isEmpty();
            assertThat(schedule.get("autoEnabled").asBoolean()).isFalse();
            assertThat(schedule.get("appliedScheduleVersion").isNull()).isTrue();
            var analysis = jdbc.queryForMap("SELECT * FROM deload_analysis_versions WHERE user_id=?", owner.id());
            assertThat(analysis).containsEntry("data_generation", 1L).containsEntry("version", 0L).containsEntry("epoch", 0L)
                    .containsEntry("enabled", true).containsEntry("time_zone", null).containsEntry("reason", "INITIAL");
            assertThat((java.sql.Timestamp) analysis.get("epoch_started_at")).isAfterOrEqualTo(startedBefore)
                    .isEqualTo(analysis.get("recorded_at"));

            assertThat(jdbc.queryForMap("SELECT id,nickname,created_at,updated_at FROM users WHERE id=?", owner.id())).isEqualTo(account);
            assertThat(jdbc.queryForList("SELECT * FROM auth_identities WHERE user_id=? ORDER BY id", owner.id()))
                    .usingRecursiveComparison().isEqualTo(identities);
            assertThat(jdbc.queryForMap("SELECT to_jsonb(contact) FROM auth_identities contact WHERE provider='email' AND user_id=?", owner.id())).isEqualTo(contact);
            assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise)).isEqualTo(catalog);
            assertThat(jdbc.queryForMap("SELECT * FROM exercise_video_usage WHERE user_id=?", owner.id())).isEqualTo(usage);
            assertThat(jdbc.queryForMap("SELECT * FROM exercise_video_access WHERE user_id=?", owner.id())).isEqualTo(access);
            assertThat(jdbc.queryForList("SELECT * FROM auth_device_sessions WHERE user_id=? ORDER BY device_id", owner.id())).isEqualTo(currentDevices);
            assertThat(node(browser.get("/api/v1/auth/session"))).isEqualTo(node(secondDevice.get("/api/v1/auth/session")));
            assertThat(node(secondDevice.get(SETTINGS)).get("dataGeneration").asString()).isEqualTo("1");
            assertThat(node(other.get("/api/v1/routines"))).isEqualTo(otherBefore);
            assertThat(node(other.get(SETTINGS))).isEqualTo(otherSettings);
            assertThat(jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, otherId)).isZero();

            error(resetWorkout(browser, csrf, "0"), 409, "DATA_GENERATION_MISMATCH");
            error(save(2, active), 409, "DATA_GENERATION_MISMATCH");
            error(finish(2, active), 409, "DATA_GENERATION_MISMATCH");
            error(browser.send("PUT", MEMOS + exercise, memo, csrf), 409, "DATA_GENERATION_MISMATCH");
            error(browser.send("POST", IMPORT, json(importBody), csrf), 409, "DATA_GENERATION_MISMATCH");

            routine = UUID.randomUUID();
            session = UUID.randomUUID();
            placement = UUID.randomUUID();
            cardio = UUID.randomUUID();
            var newRoutine = routineBody();
            newRoutine.put("dataGeneration", "1");
            node(browser.send("POST", "/api/v1/routines", json(newRoutine), csrf));
            var newStart = startBody();
            newStart.put("dataGeneration", "1");
            var restarted = JSON.treeToValue(node(start(newStart)).at("/snapshot/state"), State.class);
            var nextFinish = finishBody(1, confirmed(restarted, new int[]{8}, new Context("INITIAL_APPROVED", null)));
            nextFinish.put("dataGeneration", "1");
            assertThat(node(sendFinish(nextFinish)).get("status").asString()).isEqualTo("FINISHED");
            assertThat(count("performed_sets")).isOne();
        }
    }

    @Test void workoutResetRequiresCsrfAndProofInTheCurrentSession() throws Exception {
        error(resetWorkout(browser, null, "0"), 403, "CSRF_INVALID");
        try (var anonymous = new Browser(); var other = new Browser()) {
            error(resetWorkout(anonymous, anonymous.csrf(), "0"), 401, "AUTHENTICATION_REQUIRED");
            other.login(UUID.randomUUID() + "@example.test");
            error(other.send("POST", RESET, json(Map.of("expectedDataGeneration", "0", "userId", owner.id())), other.csrf()),
                    400, "INVALID_REQUEST");
            // A second account can reset its own empty data, leaving the originating account and routine alone.
            assertThat(node(resetWorkout(other, other.csrf(), "0")).get("dataGeneration").asString()).isEqualTo("1");
        }
        for (var invalid : List.of("{}", "null", "{\"expectedDataGeneration\":0}",
                "{\"expectedDataGeneration\":\"00\"}", "{\"expectedDataGeneration\":\"9223372036854775808\"}",
                "{\"expectedDataGeneration\":\"0\",\"emailVerified\":true}")) {
            error(browser.send("POST", RESET, invalid, csrf), 400, "INVALID_REQUEST");
        }
        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(10).plusSeconds(1));
        error(resetWorkout(browser, csrf, "0"), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
        jdbc.update("""
                DELETE FROM spring_session_attributes a USING spring_session s
                WHERE a.session_primary_id=s.primary_id AND s.principal_name=? AND a.attribute_name=?
                """, owner.id().toString(), com.overload.overload_server.security.EmailOwnershipProof.ATTRIBUTE);
        error(resetWorkout(browser, csrf, "0"), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
        assertThat(node(browser.get(routinePath())).get("id").asString()).isEqualTo(routine.toString());

        var issued = browser.send("POST", "/api/v1/auth/reauth/email/request", "{}", csrf);
        assertThat(issued.statusCode()).isEqualTo(202);
        var id = UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString());
        var message = app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(id);
        assertThat(browser.send("POST", "/api/v1/auth/reauth/email/verify",
                json(Map.of("challengeId", id, "code", message.code())), csrf).statusCode()).isEqualTo(204);
        assertThat(node(resetWorkout(browser, browser.csrf(), "0")).get("dataGeneration").asString()).isEqualTo("1");
    }

    @Test void workoutResetRollsBackDeletedDataAndGenerationWhenDefaultsFail() throws Exception {
        var active = initialState();
        node(save(1, confirmed(active, new int[]{8}, new Context("INITIAL_APPROVED", null))));
        var before = row();
        var settings = node(browser.get(SETTINGS));
        var preset = node(browser.get("/api/v1/weekly-schedule"));
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().stripLeading().startsWith("INSERT INTO weekly_schedule_state")) {
                try (var statement = event.connection().createStatement()) {
                    statement.execute("SELECT 1/0");
                } catch (java.sql.SQLException failure) {
                    throw new org.springframework.dao.DataIntegrityViolationException("Isolated default creation failed", failure);
                }
            }
        };
        try {
            error(resetWorkout(browser, csrf, "0"), 500, "WORKOUT_DATA_WRITE_FAILED");
        } finally {
            WorkoutReadFixtures.observer = null;
        }
        assertThat(row()).isEqualTo(before);
        assertThat(count("performed_sets")).isOne();
        assertThat(node(browser.get(SETTINGS))).isEqualTo(settings);
        assertThat(node(browser.get("/api/v1/weekly-schedule"))).isEqualTo(preset);
        assertThat(node(resetWorkout(browser, csrf, "0")).get("dataGeneration").asString()).isEqualTo("1");
    }

    @Test void workoutResetCommitsOnceWhenTheClientLosesTheResponse() throws Exception {
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try (var second = new Browser()) {
            second.login(email);
            var readyToCommit = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var once = new AtomicBoolean();
            WorkoutReadFixtures.observer = event -> {
                if (!event.before() && event.sql().stripLeading().startsWith("INSERT INTO weekly_schedule_state")
                        && once.compareAndSet(false, true)) {
                    readyToCommit.countDown();
                    await(release);
                }
            };
            try {
                var request = browser.request("POST", RESET, json(Map.of("expectedDataGeneration", "0")), csrf);
                var response = browser.client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                assertThat(readyToCommit.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(response.cancel(true)).isTrue();
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
            error(resetWorkout(second, second.csrf(), "0"), 409, "DATA_GENERATION_MISMATCH");
            assertThat(node(second.get(SETTINGS)).get("dataGeneration").asString()).isEqualTo("1");
            assertThat(node(second.get("/api/v1/routines")).get("routines")).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workoutResetAndSnapshotSerializeInEitherOrder(boolean resetFirst) throws Exception {
        var initial = initialState();
        var performed = confirmed(initial, new int[]{8}, new Context("INITIAL_APPROVED", null));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var once = new AtomicBoolean();
        var firstSql = resetFirst ? "select delete_owner_workout(" : "insert into performed_sets";
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try (var secondDevice = new Browser(); var executor = Executors.newFixedThreadPool(2)) {
            secondDevice.login(email);
            var secondToken = secondDevice.csrf();
            WorkoutReadFixtures.observer = event -> {
                if (!event.before() && event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith(firstSql)
                        && once.compareAndSet(false, true)) {
                    locked.countDown();
                    await(release);
                }
            };
            try {
                var first = executor.submit(() -> resetFirst ? resetWorkout(browser, csrf, "0") : save(1, performed));
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(() -> resetFirst
                        ? secondDevice.send("PUT", path() + "/snapshot", json(saveBody(1, performed)), secondToken)
                        : resetWorkout(secondDevice, secondToken, "0"));
                try {
                    assertLockWait("users");
                } finally {
                    release.countDown();
                }
                node(first.get(15, TimeUnit.SECONDS));
                if (resetFirst) error(second.get(15, TimeUnit.SECONDS), 409, "DATA_GENERATION_MISMATCH");
                else assertThat(node(second.get(15, TimeUnit.SECONDS)).get("dataGeneration").asString()).isEqualTo("1");
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
        }
        assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();
        assertThat(count("performed_sets")).isZero();
    }

    @Test void withdrawalDeletesWorkoutHistoryAuthenticationAndEveryJdbcSession() throws Exception {
        var initial = initialState();
        var approval = approval(initial, 1, null, 0, "60", "65");
        var performed = state(initial, List.of(set(initial, UUID.randomUUID(), 1, "65", 10,
                new Context("APPROVAL_REQUEST", approval.id()))), List.of(), List.of(), List.of(), List.of(approval));
        node(finish(1, performed));
        node(browser.send("DELETE", path(), json(recordScope()), csrf));
        session = UUID.randomUUID();
        var active = initialState();
        node(save(1, confirmed(active, new int[]{8}, new Context("INITIAL_APPROVED", null))));
        var oldStart = json(startBody());
        var oldSnapshot = json(saveBody(2, active));

        node(browser.send("PUT", MEMOS + exercise, json(Map.of("dataGeneration", "0",
                "writerId", UUID.randomUUID(), "writerRevision", "1", "text", "seat 3")), csrf));
        var file = node(browser.send("POST", "/api/v1/routines/export",
                json(Map.of("dataGeneration", "0", "routineIds", List.of(routine))), csrf));
        node(browser.send("POST", IMPORT, json(Map.of("dataGeneration", "0", "requestId", UUID.randomUUID(), "file", file)), csrf));
        var googleId = UUID.randomUUID();
        jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com',?)",
                googleId, owner.id(), UUID.randomUUID().toString());
        jdbc.update("INSERT INTO google_identity_change_versions VALUES (?,1)", owner.id());
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", owner.id());
        jdbc.update("INSERT INTO exercise_video_usage(user_id,usage_date,daily_attempts,monthly_attempts) VALUES (?,CURRENT_DATE,2,3)", owner.id());
        var contactChallenge = browser.send("POST", "/api/v1/auth/reauth/email/request", "{}", csrf);
        assertThat(contactChallenge.statusCode()).isEqualTo(202);

        var deviceId = jdbc.queryForObject("SELECT device_id FROM auth_device_sessions WHERE user_id=?", UUID.class, owner.id());
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try (var sameDevice = new Browser(); var second = new Browser(); var pending = new Browser(); var other = new Browser()) {
            sameDevice.login(email, deviceId);
            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            second.login(email);
            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            var oldToken = pending.csrf();
            var oldIssuance = pending.issueLogin(email, oldToken);
            String otherEmail = UUID.randomUUID() + "@example.test";
            other.login(otherEmail);
            var otherId = UUID.fromString(node(other.get("/api/v1/auth/session")).get("userId").asString());
            var otherSettings = node(other.get(SETTINGS));
            var publicExercise = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);

            // Include an expired row with no membership, so principal_name must drive deletion.
            var expired = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO spring_session(primary_id,session_id,creation_time,last_access_time,max_inactive_interval,expiry_time,principal_name)
                    VALUES (?,?,1,1,1,2,?)
                    """, expired, UUID.randomUUID().toString(), owner.id().toString());
            jdbc.update("INSERT INTO spring_session_attributes VALUES (?,'expired-fixture',decode('00','hex'))", expired);
            var oldPrimaryKeys = jdbc.queryForList("SELECT primary_id FROM spring_session WHERE principal_name=?", String.class, owner.id().toString());
            assertThat(oldPrimaryKeys).hasSize(4);
            error(withdraw(other, other.csrf(), "0"), 409, "ACCOUNT_MISMATCH");

            var result = withdraw(browser, csrf, "0");
            assertThat(result.statusCode()).as(result.body()).isEqualTo(204);
            assertThat(result.body()).isEmpty();
            headers(result);
            assertThat(result.headers().allValues("Set-Cookie")).anyMatch(value -> value.contains("SESSION=") && value.contains("Max-Age=0"));

            for (var view : List.of(browser, sameDevice, second)) {
                error(view.get("/api/v1/auth/session"), 401, "AUTHENTICATION_REQUIRED");
            }
            error(withdraw(browser, csrf, "0"), 401, "AUTHENTICATION_REQUIRED");
            error(second.send("PUT", path() + "/snapshot", oldSnapshot, csrf), 401, "AUTHENTICATION_REQUIRED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Long.class, owner.id())).isZero();
            for (var table : List.of("routines", "workout_sessions", "progress_change_events", "daily_training_assessments",
                    "exercise_combination_memos", "user_workout_settings", "auth_identities", "google_identity_change_versions",
                    "auth_device_sessions", "exercise_video_access", "exercise_video_usage")) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=?", Long.class, owner.id())).as(table).isZero();
            }
            for (var primary : oldPrimaryKeys) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session_attributes WHERE session_primary_id=?", Long.class, primary)).isZero();
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?", Long.class, owner.id().toString())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges WHERE reauth_user_id=? OR (purpose='LOGIN' AND email_key=?)",
                    Long.class, owner.id(), app.getBean(com.overload.overload_server.auth.email.EmailProtection.class).lookup(email))).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges WHERE email_key=?", Long.class, app.getBean(com.overload.overload_server.auth.email.EmailProtection.class).lookup(otherEmail))).isOne();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_limits WHERE purpose='LOGIN' AND active_challenge_id IS NULL",
                    Long.class)).isPositive();
            error(pending.verifyLogin(email, oldIssuance, oldToken, UUID.randomUUID()), 401, "OTP_INVALID");
            assertThat(node(other.get(SETTINGS))).isEqualTo(otherSettings);
            assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise)).isEqualTo(publicExercise);
            assertThat(node(other.get("/api/v1/auth/session")).get("userId").asString()).isEqualTo(otherId.toString());

            EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
            browser.login(email);
            var fresh = node(browser.get("/api/v1/auth/session")).get("userId").asString();
            assertThat(fresh).isNotEqualTo(owner.id().toString());
            var settings = node(browser.get(SETTINGS));
            assertThat(settings.get("dataGeneration").asString()).isEqualTo("0");
            assertThat(settings.get("rest").findValues("seconds").stream().map(JsonNode::asInt)).containsExactly(180, 150, 120, 90);
            assertThat(node(browser.get(BASE + "/active")).get("session").isNull()).isTrue();
            assertThat(node(browser.get("/api/v1/routines")).get("routines")).isEmpty();
            var newCsrf = browser.csrf();
            error(withdraw(browser, newCsrf, "0"), 409, "ACCOUNT_MISMATCH");
            assertThat(browser.send("POST", BASE, oldStart, newCsrf).statusCode()).isEqualTo(404);
            assertThat(browser.send("PUT", path() + "/snapshot", oldSnapshot, newCsrf).statusCode()).isEqualTo(404);
            var imported = node(browser.send("POST", IMPORT,
                    json(Map.of("dataGeneration", "0", "requestId", UUID.randomUUID(), "file", file)), newCsrf));
            assertThat(imported.get("routineIds")).hasSize(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_combination_memos WHERE user_id=?::uuid", Long.class, fresh)).isZero();
        }
    }

    @Test void withdrawalRequiresCsrfAndRecentProofAndRollsBackAtTheFinalUserDelete() throws Exception {
        initialState();
        error(withdraw(browser, null, "0"), 403, "CSRF_INVALID");
        error(withdraw(browser, "wrong-csrf-token", "0"), 403, "CSRF_INVALID");
        error(withdraw(browser, csrf, "1"), 409, "DATA_GENERATION_MISMATCH");
        error(browser.send("DELETE", WITHDRAW, json(Map.of("expectedUserId", owner.id(), "expectedDataGeneration", 0)), csrf),
                400, "INVALID_REQUEST");
        EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(10).plusSeconds(1));
        error(withdraw(browser, csrf, "0"), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        assertThat(browser.send("POST", "/api/v1/auth/logout", null, csrf).statusCode()).isEqualTo(204);
        browser.login(email);
        csrf = browser.csrf();
        var settings = node(browser.get(SETTINGS));
        var generation = jdbc.queryForObject("SELECT generation FROM account_login_boundary", Long.class);
        var sessions = jdbc.queryForList("SELECT primary_id FROM spring_session WHERE principal_name=?", String.class, owner.id().toString());
        WorkoutReadFixtures.observer = event -> {
            if (event.before() && event.sql().stripLeading().startsWith("DELETE FROM users")) {
                try (var statement = event.connection().createStatement()) {
                    statement.execute("SELECT 1/0");
                } catch (java.sql.SQLException failure) {
                    throw new DataIntegrityViolationException("Isolated deletion failure", failure);
                }
            }
        };
        try {
            var response = withdraw(browser, csrf, "0");
            error(response, 503, "ACCOUNT_WITHDRAWAL_UNAVAILABLE");
            assertThat(response.headers().allValues("Set-Cookie")).noneMatch(value -> value.contains("Max-Age=0"));
        } finally {
            WorkoutReadFixtures.observer = null;
        }
        assertThat(node(browser.get(SETTINGS))).isEqualTo(settings);
        assertThat(row().get("status")).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT generation FROM account_login_boundary", Long.class)).isEqualTo(generation);
        assertThat(jdbc.queryForList("SELECT primary_id FROM spring_session WHERE principal_name=?", String.class, owner.id().toString()))
                .isEqualTo(sessions);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges WHERE email_key=?", Long.class, app.getBean(com.overload.overload_server.auth.email.EmailProtection.class).lookup(email))).isEqualTo(2);
        assertThat(withdraw(browser, csrf, "0").statusCode()).isEqualTo(204);
    }

    @Test void withdrawalCommitsWhenTheClientLosesTheResponse() throws Exception {
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        var readyToCommit = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var once = new AtomicBoolean();
        try (var other = new Browser()) {
            other.login(email);
            var token = other.csrf();
            WorkoutReadFixtures.observer = event -> {
                if (!event.before() && event.sql().startsWith("DELETE FROM users") && once.compareAndSet(false, true)) {
                    readyToCommit.countDown();
                    await(release);
                }
            };
            try {
                var request = browser.request("DELETE", WITHDRAW, withdrawalBody("0"), csrf);
                var response = browser.client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                assertThat(readyToCommit.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(response.cancel(true)).isTrue();
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
            error(withdraw(other, token, "0"), 401, "AUTHENTICATION_REQUIRED");
            error(other.get("/api/v1/auth/session"), 401, "AUTHENTICATION_REQUIRED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Long.class, owner.id())).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"snapshot", "finish", "start", "correction", "routine", "schedule", "memo",
            "settings", "reset", "reauth", "contact-change", "google-unlink", "duplicate", "login"})
    void queuedMutationCannotRestoreAWithdrawnAccount(String action) throws Exception {
        var active = List.of("snapshot", "finish", "correction").contains(action) ? initialState() : null;
        var recorded = action.equals("correction") ? confirmed(active, new int[]{8}, new Context("INITIAL_APPROVED", null)) : null;
        if (recorded != null) node(finish(1, recorded));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var mutationStarted = new CountDownLatch(1);
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        try (var other = new Browser(); var executor = Executors.newFixedThreadPool(2)) {
            other.login(email);
            var otherToken = other.csrf();
            String method;
            String route;
            String body;
            switch (action) {
                case "snapshot" -> { method = "PUT"; route = path() + "/snapshot"; body = json(saveBody(1, active)); }
                case "finish" -> { method = "POST"; route = path() + "/finish"; body = json(finishBody(1, active)); }
                case "start" -> { method = "POST"; route = BASE; body = json(startBody()); }
                case "correction" -> {
                    method = "PATCH";
                    route = path() + "/records";
                    body = json(recordEdit(List.of(new WorkoutRecordData.SetCorrection(recorded.performedSets().getFirst().id(), "60", 9)),
                            List.of(), List.of(), List.of()));
                }
                case "routine" -> {
                    method = "POST";
                    route = "/api/v1/routines";
                    var newRoutine = routineBody();
                    newRoutine.put("id", UUID.randomUUID());
                    body = json(newRoutine);
                }
                case "schedule" -> {
                    method = "PUT";
                    route = schedulePath();
                    body = json(scheduleBody("0", List.of(Map.of("dayOfWeek", 1, "routineId", routine))));
                }
                case "memo" -> {
                    method = "PUT";
                    route = MEMOS + exercise;
                    body = json(Map.of("dataGeneration", "0", "writerId", UUID.randomUUID(), "writerRevision", "1", "text", "seat 2"));
                }
                case "settings" -> {
                    method = "PATCH";
                    route = SETTINGS;
                    body = """
                            {"dataGeneration":"0","expectedVersion":"0","alerts":{"volume":12}}
                            """;
                }
                case "reset" -> { method = "POST"; route = RESET; body = json(Map.of("expectedDataGeneration", "0")); }
                case "contact-change" -> {
                    method = "POST";
                    route = "/api/v1/auth/reauth/email/change/verify";
                    body = json(Map.of("email", UUID.randomUUID() + "@example.test", "challengeId", UUID.randomUUID(), "code", "000000"));
                }
                case "google-unlink" -> {
                    method = "POST";
                    route = "/api/v1/auth/identities/google/unlink";
                    body = json(Map.of("identityId", UUID.randomUUID()));
                }
                case "reauth" -> {
                    method = "POST";
                    route = "/api/v1/auth/reauth/email/verify";
                    var issued = other.send("POST", "/api/v1/auth/reauth/email/request", "{}", otherToken);
                    assertThat(issued.statusCode()).isEqualTo(202);
                    var message = app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
                    body = json(Map.of("challengeId", message.issuanceId(), "code", message.code()));
                }
                case "login" -> {
                    method = "POST";
                    route = "/api/v1/auth/email-otp/verify";
                    assertThat(other.send("POST", "/api/v1/auth/logout", null, otherToken).statusCode()).isEqualTo(204);
                    otherToken = other.csrf();
                    EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
                    body = Browser.loginBody(email, other.issueLogin(email, otherToken), UUID.randomUUID());
                }
                default -> { method = "DELETE"; route = WITHDRAW; body = withdrawalBody("0"); }
            }
            var token = otherToken;
            var waitSql = switch (action) {
                case "duplicate", "google-unlink" -> "UPDATE account_login_boundary";
                case "contact-change" -> "SELECT generation FROM account_login_boundary";
                default -> "SELECT";
            };
            WorkoutReadFixtures.observer = event -> {
                var sql = event.sql().stripLeading();
                if (!event.before() && sql.startsWith("SELECT delete_owner_workout(")) {
                    locked.countDown();
                    await(release);
                }
                var upper = sql.toUpperCase(Locale.ROOT);
                if (locked.getCount() == 0 && event.before() && sql.startsWith(waitSql)
                        && (!waitSql.equals("SELECT") || upper.contains("FROM USERS")
                        && (upper.contains("FOR UPDATE") || upper.contains("FOR SHARE")))) {
                    mutationStarted.countDown();
                }
            };
            try {
                var deletion = executor.submit(() -> withdraw(browser, csrf, "0"));
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var mutation = executor.submit(() -> other.send(method, route, body, token));
                assertThat(mutationStarted.await(10, TimeUnit.SECONDS)).isTrue();
                release.countDown();
                assertThat(deletion.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
                var rejected = mutation.get(15, TimeUnit.SECONDS);
                assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(401);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Long.class, owner.id())).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?", Long.class, owner.id().toString())).isZero();
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
        }
    }

    @Test void withdrawalWaitsForASnapshotThatAlreadyHoldsTheOwnerLock() throws Exception {
        var confirmed = confirmed(initialState(), new int[]{8}, new Context("INITIAL_APPROVED", null));
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        var applied = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var other = new Browser(); var executor = Executors.newFixedThreadPool(2)) {
            other.login(email);
            var token = other.csrf();
            WorkoutReadFixtures.observer = event -> {
                if (!event.before() && event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("insert into performed_sets")) {
                    applied.countDown();
                    await(release);
                }
            };
            try {
                var update = executor.submit(() -> save(1, confirmed));
                assertThat(applied.await(10, TimeUnit.SECONDS)).isTrue();
                var deletion = executor.submit(() -> withdraw(other, token, "0"));
                assertLockWait("users");
                release.countDown();
                node(update.get(15, TimeUnit.SECONDS));
                assertThat(deletion.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=?", Long.class, session))
                        .isZero();
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
        }
    }

    @Test void aLoginVerifiedBeforeWithdrawalCannotCreateALateJdbcSession() throws Exception {
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        var establishing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var once = new AtomicBoolean();
        try (var newDevice = new Browser(); var executor = Executors.newSingleThreadExecutor()) {
            var token = newDevice.csrf();
            var otp = newDevice.issueLogin(email, token);
            WorkoutReadFixtures.observer = event -> {
                if (event.before() && event.sql().equals("SELECT id FROM users WHERE id = ? FOR UPDATE")
                        && once.compareAndSet(false, true)) {
                    establishing.countDown();
                    await(release);
                }
            };
            try {
                var login = executor.submit(() -> newDevice.verifyLogin(email, otp, token, UUID.randomUUID()));
                assertThat(establishing.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(withdraw(browser, csrf, "0").statusCode()).isEqualTo(204);
                release.countDown();
                error(login.get(15, TimeUnit.SECONDS), 503, "OTP_UNAVAILABLE");
                error(newDevice.get("/api/v1/auth/session"), 401, "AUTHENTICATION_REQUIRED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?",
                        Long.class, owner.id().toString())).isZero();
            } finally {
                release.countDown();
                WorkoutReadFixtures.observer = null;
            }
        }
    }

    private static final String WITHDRAW = "/api/v1/account";

    private String withdrawalBody(String generation) {
        return json(Map.of("expectedUserId", owner.id(), "expectedDataGeneration", generation));
    }

    private HttpResponse<String> withdraw(Browser view, String token, String generation) throws Exception {
        return view.send("DELETE", WITHDRAW, withdrawalBody(generation), token);
    }

    private static HttpResponse<String> resetWorkout(Browser client, String token, String generation) throws Exception {
        return client.send("POST", RESET, json(Map.of("expectedDataGeneration", generation)), token);
    }

    private void addResetDeloadEvidence() {
        var period = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,
                    start_date,time_zone,status,version,method,split,source_snapshot,closed_at,closed_date,updated_at,
                    end_reason,end_request_id)
                VALUES (?,?,0,?,repeat('a',64),repeat('b',64),'2026-11-01T00:00:00Z','2026-11-01','Asia/Seoul',
                    'COMPLETED',1,'KEEP','ORIGINAL','{}','2026-11-04T00:00:00Z','2026-11-04','2026-11-04T00:00:00Z',
                    'MANUAL_COMPLETION',?)
                """, period, owner.id(), UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("""
                INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan)
                VALUES (?,?,0,?,0,'2026-11-01','{}')
                """, UUID.randomUUID(), owner.id(), period);
        jdbc.update("""
                INSERT INTO deload_weekly_assessments(user_id,data_generation,epoch,week_start,status,rule_version,
                    revision,input_revision,updated_at)
                VALUES (?,0,0,'2026-11-02','PENDING',1,0,'fixture',CURRENT_TIMESTAMP)
                """, owner.id());
        jdbc.update("""
                INSERT INTO deload_analysis_versions(user_id,data_generation,version,enabled,epoch,recorded_at,
                    epoch_started_at,time_zone,reason,completed_period_id)
                SELECT a.user_id,a.data_generation,a.version+1,true,a.version+1,clock_timestamp(),
                       p.closed_at,a.time_zone,'DELOAD_COMPLETED',p.id
                FROM deload_analysis_versions a JOIN deload_periods p ON p.user_id=a.user_id AND p.data_generation=a.data_generation
                WHERE p.id=? ORDER BY a.version DESC LIMIT 1
                """, period);
    }

    State initialStateAt(String started) throws Exception {var body=startBody();body.put("startedAt",started);return JSON.treeToValue(node(start(body)).get("snapshot").get("state"),State.class);}
    State confirmed(State base,int[] reps,Context context) {
        var values=new ArrayList<SetValue>();var started=((java.sql.Timestamp)row().get("started_at")).toInstant();
        for(int i=0;i<reps.length;i++) values.add(new SetValue(UUID.randomUUID(),base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),i+1,"60",reps[i],started.plusSeconds(120+i),context,null,null));
        return state(base,values,List.of(),List.of(),List.of(),List.of());
    }
    Map<String,Object> finishBody(long revision,State state) {var body=saveBody(revision,state);body.put("endedAt","2026-10-31T16:10:00Z");return body;}
    HttpResponse<String> sendFinish(Map<String,Object> body)throws Exception{return browser.send("POST",path()+"/finish",json(body),csrf);}
    HttpResponse<String> finish(long revision,State state)throws Exception{return sendFinish(finishBody(revision,state));}

    State initialState() throws Exception { return JSON.treeToValue(node(start(startBody())).get("snapshot").get("state"), State.class); }
    static State state(State base,List<SetValue> sets,List<Cardio> cardio,List<UUID> deletedSets,List<UUID> deletedCardio,List<Approval> approvals) {
        return new State(base.sessionExercises(),base.appliedPlan(),sets,cardio,deletedSets,deletedCardio,approvals);
    }
    static SetValue set(State base,UUID id,int ordinal,String weight,int reps,Context context) { return new SetValue(id,base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),ordinal,weight,reps,java.time.Instant.parse("2026-10-31T16:02:00Z"),context,null,null); }
    static Cardio completedCardio(State base,UUID id) { return new Cardio(id,base.appliedPlan().cardioActivities().getFirst().sessionActivityId(),"COMPLETED",java.time.Instant.parse("2026-10-31T16:01:00Z"),java.time.Instant.parse("2026-10-31T16:02:00Z"),new CardioValue(60000L,60000L,false,null,null)); }
    static Approval approval(State base,long sequence,UUID previous,long version,String oldWeight,String newWeight) { return new Approval(UUID.randomUUID(),base.appliedPlan().weightExercises().getFirst().sessionExerciseId(),sequence,previous,version,oldWeight,newWeight,java.time.Instant.parse("2026-10-31T16:01:00Z").plusMillis(sequence)); }
    Map<String,Object> saveBody(long revision,State value) { return new LinkedHashMap<>(Map.of("dataGeneration","0","editorDeviceId",device,"writerEpoch","0","localRevision",Long.toString(revision),"snapshot",value)); }
    HttpResponse<String> save(long revision,State value) throws Exception { return browser.send("PUT",path()+"/snapshot",json(saveBody(revision,value)),csrf); }
    HttpResponse<String> resolve(Map<String,Object> body) throws Exception { return browser.send("POST",path()+"/approval-resolutions",json(body),csrf); }
    Map<String,Object> resolutionBody(State base,List<UUID> pending,String decision,Object next) {
        var body=new LinkedHashMap<String,Object>(); body.put("dataGeneration","0");body.put("editorDeviceId",device);body.put("writerEpoch","0");body.put("expectedSessionVersion",row().get("version").toString());body.put("expectedLocalRevision",row().get("local_revision").toString());
        body.put("sessionExerciseId",base.appliedPlan().weightExercises().getFirst().sessionExerciseId());body.put("pendingRequestIds",pending);body.put("decision",decision);body.put("occurredAt","2026-10-31T16:05:00Z");body.put("newApprovalRequest",next);return body;
    }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE session_id=?",Integer.class,session); }
    long routineVersion() { return jdbc.queryForObject("SELECT version FROM routines WHERE id=?",Long.class,routine); }
    int eventCount() { return jdbc.queryForObject("SELECT count(*) FROM progress_change_events WHERE routine_id=?",Integer.class,routine); }

    HttpResponse<String> editRoutine(String method) throws Exception {
        if(method.equals("SCHEDULE"))return browser.send("PUT",schedulePath(),json(scheduleBody("0",List.of(Map.of("dayOfWeek",1,"routineId",routine)))),csrf);
        var update=updateRoutine();update.put("weightPlacements",List.of(equipment(Map.of("mode","EXISTING","id",placement,"setCount",4,"minReps",6,"maxReps",10))));
        return browser.send(method, routinePath(), json(method.equals("PUT") ? update : Map.of("dataGeneration", "0", "expectedVersion", "0")), csrf);
    }
    HttpResponse<String> renameRoutine() throws Exception {return browser.send("PUT",routinePath(),json(updateRoutine()),csrf);}
    String schedulePath(){return "/api/v1/weekly-schedule/presets/"+jdbc.queryForObject("SELECT active_preset_id FROM weekly_schedule_state WHERE user_id=?",UUID.class,owner.id())+"/assignments";}
    Map<String,Object> scheduleBody(String version,List<?> assignments){
        String state=jdbc.queryForObject("SELECT state_version FROM weekly_schedule_state WHERE user_id=?",String.class,owner.id());
        return Map.of("dataGeneration","0","expectedStateVersion",state,"expectedPresetVersion",version,"timeZone","Asia/Seoul","assignments",assignments);
    }
    Map<String, Object> routineBody() {
        return new LinkedHashMap<>(Map.of("id", routine, "dataGeneration", "0", "name", "session source", "weightPlacements",
                List.of(equipment(Map.of("id", placement, "standardExerciseId", exercise, "setCount", 3, "minReps", 6, "maxReps", 10, "initialWeightKg", "60"))),
                "cardioPlacements", List.of(Map.of("id", cardio, "plan", cardioPlan()))));
    }
    Map<String, Object> updateRoutine() {
        return new LinkedHashMap<>(Map.of("dataGeneration", "0", "expectedVersion", "0", "name", "updated source", "weightPlacements",
                List.of(equipment(Map.of("mode", "EXISTING", "id", placement, "setCount", 3, "minReps", 6, "maxReps", 10))),
                "cardioPlacements", List.of(Map.of("mode", "EXISTING", "id", cardio, "plan", cardioPlan())), "weightApprovals", List.of()));
    }
    static Map<String,Object> equipment(Map<String,?> input) { var value=new LinkedHashMap<String,Object>(input); value.put("manufacturerId",null); value.put("loadType",null); return value; }
    Map<String, Object> cardioPlan() {
        var result = new LinkedHashMap<String, Object>();
        result.put("kind", "TREADMILL"); result.put("name", "run"); result.put("targetSeconds", 600);
        result.put("standardExerciseId", cardioStandard); result.put("activityId", CatalogFixtures.TREADMILL);
        for (String key : List.of("targetDistanceKm", "intensity", "inclinePercent", "resistance")) result.put(key, null);
        return result;
    }
    Map<String, Object> startBody() {
        return new LinkedHashMap<>(Map.of("id", session, "dataGeneration", "0", "routineId", routine, "editorDeviceId", device,
                "startedAt", "2026-10-31T16:00:00.123Z", "workoutDate", "2026-11-01", "startedTimeZone", "Asia/Seoul"));
    }
    static Map<String, Object> takeoverBody(UUID device, String epoch) {
        return new LinkedHashMap<>(Map.of("dataGeneration", "0", "editorDeviceId", device, "expectedWriterEpoch", epoch));
    }
    String path() { return BASE + "/" + session; }
    String routinePath() { return "/api/v1/routines/" + routine; }
    HttpResponse<String> start(Map<String, Object> body) throws Exception { return browser.send("POST", BASE, json(body), csrf); }
    Map<String, Object> row() { return jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id=?", session); }
    static String json(Object value) { return JSON.writeValueAsString(value); }
    static JsonNode node(HttpResponse<String> response) { headers(response); assertThat(response.statusCode()).as(response.body()).isIn(200, 201); return JSON.readTree(response.body()); }
    static void error(HttpResponse<String> response, int status, String code) {
        headers(response); assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(json(Map.of("code", code))));
    }
    static void headers(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(response.headers().firstValue("X-Request-ID").orElse("")).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }
    static void await(CyclicBarrier barrier) { try { barrier.await(10, TimeUnit.SECONDS); } catch (Exception e) { throw new IllegalStateException(e); } }
    static void await(CountDownLatch latch) { try { if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); } }
    static void assertLockWait(String table) throws Exception {
        var independent = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5); boolean waiting;
        do {
            waiting = independent.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE wait_event_type='Lock' AND query ILIKE ?)", Boolean.class, "%from " + table + " %");
            if (!waiting) Thread.sleep(20);
        } while (!waiting && System.nanoTime() < deadline);
        assertThat(waiting).isTrue();
    }
    static final class Browser implements AutoCloseable {
        final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(5)).build();
        void login(String email) throws Exception { login(email, UUID.randomUUID()); }
        void login(String email, UUID device) throws Exception {
            String token = csrf();
            assertThat(verifyLogin(email, issueLogin(email, token), token, device).statusCode()).isEqualTo(204);
        }
        com.overload.overload_server.auth.email.OtpEmailSender.Message issueLogin(String email, String token) throws Exception {
            var issued = send("POST", "/api/v1/auth/email-otp/request", json(com.overload.testfixture.EmailOtpFixtures.signupRequest(email)), token);
            assertThat(issued.statusCode()).as(issued.body()).isEqualTo(202);
            return app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
        }
        HttpResponse<String> verifyLogin(String email, com.overload.overload_server.auth.email.OtpEmailSender.Message message,
                String token, UUID device) throws Exception {
            return send("POST", "/api/v1/auth/email-otp/verify", loginBody(email, message, device), token);
        }
        static String loginBody(String email, com.overload.overload_server.auth.email.OtpEmailSender.Message message, UUID device) {
            return json(Map.of("email", email, "challengeId", message.issuanceId(), "code", message.code(), "deviceId", device));
        }
        String csrf() throws Exception { return JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString(); }
        HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null); }
        HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
            return client.send(request(method, path, body, token), HttpResponse.BodyHandlers.ofString());
        }
        HttpRequest request(String method, String path, String body, String token) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + ((WebServerApplicationContext) app).getWebServer().getPort() + path)).timeout(Duration.ofSeconds(20));
            if (token != null) request.header("X-CSRF-TOKEN", token);
            if (body != null) request.header("Content-Type", "application/json");
            return request.method(method, body == null
                    ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
        }
        @Override public void close() { client.close(); }
    }
}
