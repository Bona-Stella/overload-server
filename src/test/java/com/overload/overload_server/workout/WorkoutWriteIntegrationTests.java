package com.overload.overload_server.workout;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.RestInterval;
import com.overload.testfixture.CatalogFixtures;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.MixedPersistenceAssertions;
import com.overload.testfixture.WorkoutReadFixtures;
import com.overload.testfixture.WeeklyPresetFixtures;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.*;
import java.net.http.*;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;

@Tag("postgres")
@Testcontainers
class WorkoutWriteIntegrationTests {
	static final String SETTINGS = "/api/v1/workout-settings";

	static final JsonMapper JSON = JsonMapper.builder().build();
	@Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_online_write_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
	static ConfigurableApplicationContext app;
	static JdbcTemplate jdbc;
	Account owner;
	String ownerEmail;
	Browser browser;
	UUID exercise;
	String csrf;

	@BeforeAll static void start() {
		assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432, 5433);
		var key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
		app = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class, WorkoutReadFixtures.class)
				.web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
						"--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
						"--spring.datasource.password=" + POSTGRES.getPassword(), "--server.address=127.0.0.1", "--server.port=0",
						"--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(key), "--OTP_EMAIL_ENABLED=false",
						"--GOOGLE_OIDC_ENABLED=false", "--spring.session.jdbc.cleanup-cron=-",
						"--logging.level.root=WARN", "--spring.main.banner-mode=off");
		jdbc = app.getBean(JdbcTemplate.class);
		MixedPersistenceAssertions.verify(app);
	}

	@BeforeEach void prepare() throws Exception {
		WorkoutReadFixtures.observer = null;
		EmailOtpFixtures.CLOCK.reset(); app.getBean(EmailOtpFixtures.FakeSender.class).reset();
		jdbc.update("DELETE FROM email_otp_rate_limits");
		String email = ownerEmail = UUID.randomUUID() + "@example.test";
		owner = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email), null);
		exercise = CatalogFixtures.exercise(jdbc);
		browser = new Browser(); browser.login(email); csrf = browser.csrf();
	}

	@AfterEach void cleanup() { WorkoutReadFixtures.observer = null; if (browser != null) browser.close(); }
	@AfterAll static void stop() { if (app != null) app.close(); }

    @Test void memoUsesExactAccountGenerationAndCombinationIncludingNulls() throws Exception {
        UUID standard = CatalogFixtures.exercise(jdbc);
        UUID first = CatalogFixtures.manufacturer(jdbc);
        UUID second = CatalogFixtures.manufacturer(jdbc);
        UUID writer = UUID.randomUUID();
        String path = "/api/v1/exercise-combination-memos/" + standard;
        String stack = path + "?manufacturerId=" + first + "&loadType=STACK";
        String plate = path + "?manufacturerId=" + first + "&loadType=PLATE";
        String other = path + "?manufacturerId=" + second + "&loadType=STACK";
        String noMaker = path + "?loadType=STACK";
        String noLoad = path + "?manufacturerId=" + first;

        var empty = browser.get(path);
        assertThat(empty.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(memo(empty, 200)).isEqualTo(JSON.readTree("""
                {"userId":"%s","dataGeneration":"%s","text":null,"version":"0","updatedAt":null}
                """.formatted(owner.id(), owner.dataGeneration())));
        String[] combinations = {path, stack, plate, other, noMaker, noLoad};
        for (int index = 0; index < combinations.length; index++) {
            String combination = combinations[index];
            assertMemo(memo(putMemo(browser, combination, writer, 1, "자리 " + index), 200), "자리 " + index, 1, "APPLIED");
        }
        for (int index = 0; index < combinations.length; index++) {
            assertMemo(memo(browser.get(combinations[index]), 200), "자리 " + index, 1, null);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_combination_memos WHERE user_id = ?", Long.class, owner.id())).isEqualTo(6);
        String insert = """
                INSERT INTO exercise_combination_memos (user_id, data_generation, exercise_id, manufacturer_id, load_type)
                VALUES (?, ?, ?, ?, ?)
                """;
        assertThatThrownBy(() -> jdbc.update(insert, owner.id(), owner.dataGeneration(), standard, null, null))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.update(insert, owner.id(), owner.dataGeneration() + 1, standard, null, null))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, owner.id(), owner.dataGeneration(), standard, null, "UNKNOWN"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?", standard);
        jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?", first);
        assertMemo(memo(browser.get(stack), 200), "자리 1", 1, null);
        assertMemo(memo(putMemo(browser, stack, writer, 2, "조정"), 200), "조정", 2, "APPLIED");
        assertThat(putMemo(browser, stack, writer, 3, "stale", owner.dataGeneration() + 1).statusCode()).isEqualTo(409);
        try (var otherAccount = new Browser(); var anonymous = new Browser()) {
            assertThat(anonymous.get(path).statusCode()).isEqualTo(401);
            otherAccount.login(UUID.randomUUID() + "@example.test");
            var isolated = memo(otherAccount.get(stack), 200);
            assertThat(isolated.get("userId").asString()).isNotEqualTo(owner.id().toString());
            assertMemo(isolated, null, 0, null);
        }
        assertThat(browser.send("PUT", stack, "{}", null).statusCode()).isEqualTo(403);
        assertThat(browser.get(path + "?loadType=STACK&loadType=PLATE").statusCode()).isEqualTo(400);
        assertThat(browser.get(path + "?loadType=").statusCode()).isEqualTo(400);
        assertThat(browser.get(path + "?manufacturerId=" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(browser.get("/api/v1/exercise-combination-memos/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        UUID cardio = CatalogFixtures.reviewedCardio(jdbc, "Memo exclusion cardio", CatalogFixtures.TREADMILL);
        assertThat(browser.get("/api/v1/exercise-combination-memos/" + cardio).statusCode()).isEqualTo(400);
    }

    @Test void memoCommitsConcurrentWritersAndRetainsOnlyLatestRevisionAfterDeletion() throws Exception {
        UUID standard = CatalogFixtures.exercise(jdbc);
        String path = "/api/v1/exercise-combination-memos/" + standard + "?loadType=STACK";
        UUID laptop = UUID.randomUUID(), phone = UUID.randomUUID();
        assertMemo(memo(putMemo(browser, path, laptop, 1, "의자 2"), 200), "의자 2", 1, "APPLIED");

        try (var second = new Browser(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(2));
            second.login(ownerEmail);
            var start = new CountDownLatch(1);
            var change = threads.submit(() -> { start.await(); return memo(putMemo(browser, path, laptop, 2, "그립 3"), 200); });
            var delete = threads.submit(() -> { start.await(); return memo(putMemo(second, path, phone, 1, null), 200); });
            start.countDown();
            var a = change.get();
            var b = delete.get();
            assertThat(a.get("outcome").asString()).isEqualTo("APPLIED");
            assertThat(b.get("outcome").asString()).isEqualTo("APPLIED");
            assertThat(Set.of(a.get("version").asString(), b.get("version").asString())).containsExactlyInAnyOrder("2", "3");
            assertMemo(memo(browser.get(path), 200), a.get("version").asString().equals("3") ? "그립 3" : null, 3, null);

            // Discard the response: a repeat after a committed delete must confirm the same tombstone.
            assertThat(putMemo(second, path, phone, 2, "\u00a0\n").statusCode()).isEqualTo(200);
            assertMemo(memo(putMemo(second, path, phone, 2, null), 200), null, 4, "CONFIRMED");
            assertMemo(memo(putMemo(browser, path, laptop, 2, "그립 3"), 200), null, 4, "CONFIRMED");
            assertMemo(memo(putMemo(browser, path, laptop, 1, "의자 2"), 200), null, 4, "SUPERSEDED");
            assertThat(memo(putMemo(browser, path, laptop, 2, "불일치"), 409).get("code").asString()).isEqualTo("MEMO_REVISION_CONFLICT");
            assertMemo(memo(browser.get(path), 200), null, 4, null);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM exercise_combination_memo_writers w
                    JOIN exercise_combination_memos m ON m.id=w.memo_id WHERE m.user_id=?
                    """, Long.class, owner.id())).isEqualTo(2);
        }
    }

    @Test void memoPreservesWhitespaceAndCountsUnicodeCodePoints() throws Exception {
        UUID standard = CatalogFixtures.exercise(jdbc);
        String path = "/api/v1/exercise-combination-memos/" + standard;
        UUID writer = UUID.randomUUID();
        String text = "  의자\r\n" + "🏋".repeat(494);
        assertThat(text.codePointCount(0, text.length())).isEqualTo(500);
        assertMemo(memo(putMemo(browser, path, writer, 1, text), 200), text, 1, "APPLIED");
        assertThat(putMemo(browser, path, writer, 2, text + "🏋").statusCode()).isEqualTo(400);
        assertThat(putMemo(browser, path, writer, 0, "invalid").statusCode()).isEqualTo(400);
        assertMemo(memo(putMemo(browser, path, writer, 2, " \t\n\u3000"), 200), null, 2, "APPLIED");
        assertMemo(memo(browser.get(path), 200), null, 2, null);
    }

    private HttpResponse<String> putMemo(Browser client, String path, UUID writer, long revision, String text) throws Exception {
        return putMemo(client, path, writer, revision, text, owner.dataGeneration());
    }

    private HttpResponse<String> putMemo(Browser client, String path, UUID writer, long revision, String text, long generation) throws Exception {
        var body = JSON.createObjectNode().put("dataGeneration", Long.toString(generation))
                .put("writerId", writer.toString()).put("writerRevision", Long.toString(revision)).put("text", text);
        return client.send("PUT", path, body.toString(), client.csrf());
    }

    private static tools.jackson.databind.JsonNode memo(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }

    private static void assertMemo(tools.jackson.databind.JsonNode view, String text, long version, String outcome) {
        assertThat(view.get("text").isNull() ? null : view.get("text").asString()).isEqualTo(text);
        assertThat(view.get("version").asString()).isEqualTo(Long.toString(version));
        assertThat(view.get("updatedAt").isNull()).isEqualTo(version == 0);
        if (outcome != null) assertThat(view.get("outcome").asString()).isEqualTo(outcome);
    }

	@Test void settingsPatchPreservesOmittedFieldsAndNoOpVersion() throws Exception {
		var before = snapshot(owner.id());
		var defaults = JSON.readTree(browser.get(SETTINGS).body());
		assertThat(defaults.get("rest")).isEqualTo(JSON.valueToTree(List.of(
				new RestInterval(1, 10, 180), new RestInterval(11, 12, 150),
				new RestInterval(13, 15, 120), new RestInterval(16, null, 90))));
		String body = """
				{"dataGeneration":"0","expectedVersion":"0","rest":[
				 {"minReps":1,"maxReps":2,"seconds":0},{"minReps":3,"maxReps":null,"seconds":3600}],
				 "alerts":{"visual":"OFF","top":false,"middleSound":true,"middleAtSeconds":60,"volume":100}}
				""";
		var response = browser.send("PATCH", SETTINGS, body, csrf);
		assertThat(response.statusCode()).isEqualTo(200); headers(response);
		var saved = JSON.readTree(response.body());
		assertThat(saved.size()).isEqualTo(7);
		assertThat(saved.get("version").asString()).isEqualTo("1");
		assertThat(saved.get("rest")).isEqualTo(JSON.valueToTree(List.of(
				new RestInterval(1, 2, 0), new RestInterval(3, null, 3600))));
		assertThat(saved.get("alerts")).isEqualTo(JSON.readTree("""
				{"visual":"OFF","top":false,"bottom":true,"thresholdSeconds":5,"endSound":true,
				 "middleSound":true,"middleAtSeconds":60,"volume":100}
				"""));
		assertThat(JSON.readTree(browser.get("/api/v1/workout-settings").body())).isEqualTo(JSON.readTree(response.body()));
		var after = snapshot(owner.id());
		for (int invalid : new int[]{-1, 3601})
			error(browser.send("PATCH", SETTINGS, rest("0", 1, 29, invalid), csrf), 400, "INVALID_REQUEST");
		error(browser.send("PATCH", SETTINGS, body, csrf), 409, "WRITE_CONFLICT");
		assertThat(browser.send("PATCH", SETTINGS, body.replace("\"expectedVersion\":\"0\"", "\"expectedVersion\":\"1\""), csrf).statusCode()).isEqualTo(200);
		assertThat(snapshot(owner.id())).isEqualTo(after);
		assertThat(after.get("exercises")).isEqualTo(before.get("exercises"));
		assertThat(jdbc.queryForObject("SELECT version FROM user_workout_settings WHERE user_id=?", Long.class, owner.id())).isEqualTo(1L);
		var alertsOnly = browser.send("PATCH", SETTINGS, """
				{"dataGeneration":"0","expectedVersion":"1","alerts":{"volume":42}}
				""", csrf);
		assertThat(alertsOnly.statusCode()).isEqualTo(200);
		assertThat(JSON.readTree(alertsOnly.body()).get("rest")).isEqualTo(saved.get("rest"));
	}

	@Test void keepsBothRestTimesWhileTheModeChoosesTheOneInUse() throws Exception {
		var defaults = JSON.readTree(browser.get(SETTINGS).body());
		assertThat(defaults.get("restMode").asString()).isEqualTo("INTERVALS");
		assertThat(defaults.get("uniformRestSeconds").asInt()).isEqualTo(120);

		var uniform = JSON.readTree(browser.send("PATCH", SETTINGS, """
				{"dataGeneration":"0","expectedVersion":"0","restMode":"UNIFORM","uniformRestSeconds":0}
				""", csrf).body());
		assertThat(uniform.get("version").asString()).isEqualTo("1");
		assertThat(uniform.get("restMode").asString()).isEqualTo("UNIFORM");
		assertThat(uniform.get("uniformRestSeconds").asInt()).isZero();
		assertThat(uniform.get("rest")).isEqualTo(defaults.get("rest"));
		assertThat(uniform.get("alerts")).isEqualTo(defaults.get("alerts"));

		var intervals = JSON.readTree(browser.send("PATCH", SETTINGS, """
				{"dataGeneration":"0","expectedVersion":"1","restMode":"INTERVALS"}
				""", csrf).body());
		assertThat(intervals.get("restMode").asString()).isEqualTo("INTERVALS");
		assertThat(intervals.get("uniformRestSeconds").asInt()).isZero();
		var repeated = browser.send("PATCH", SETTINGS, """
				{"dataGeneration":"0","expectedVersion":"2","restMode":"INTERVALS","uniformRestSeconds":0}
				""", csrf);
		assertThat(JSON.readTree(repeated.body())).isEqualTo(intervals);
		assertThat(JSON.readTree(browser.get(SETTINGS).body())).isEqualTo(intervals);

		assertThatThrownBy(() -> jdbc.update("UPDATE user_workout_settings SET uniform_rest_seconds=3601 WHERE user_id=?", owner.id()))
				.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE user_workout_settings SET rest_mode='OFF' WHERE user_id=?", owner.id()))
				.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
	}

	@Test void savesWholeListsAfterSplittingEditingAndRemovingEachKindOfInterval() throws Exception {
		var defaults = JSON.readTree(browser.get(SETTINGS).body());
		var edits = List.of(
				// Split the last interval.
				List.of(new RestInterval(1, 5, 180), new RestInterval(6, 10, 150), new RestInterval(11, 12, 120),
						new RestInterval(13, 15, 90), new RestInterval(16, null, 60)),
				// Change the first end and connect the next start.
				List.of(new RestInterval(1, 7, 180), new RestInterval(8, 10, 150), new RestInterval(11, 12, 120),
						new RestInterval(13, 15, 90), new RestInterval(16, null, 60)),
				// Remove the middle interval and extend its predecessor.
				List.of(new RestInterval(1, 7, 180), new RestInterval(8, 12, 150),
						new RestInterval(13, 15, 90), new RestInterval(16, null, 60)),
				// Remove the first interval, then the last, then down to a single interval.
				List.of(new RestInterval(1, 12, 150), new RestInterval(13, 15, 90), new RestInterval(16, null, 60)),
				List.of(new RestInterval(1, 12, 150), new RestInterval(13, null, 90)),
				List.of(new RestInterval(1, null, 150)));
		for (int index = 0; index < edits.size(); index++) {
			var rest = edits.get(index);
			var response = browser.send("PATCH", SETTINGS, restPatch("0", index, rest), csrf);
			assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
			var saved = JSON.readTree(response.body());
			assertThat(saved.get("version").asString()).isEqualTo(Integer.toString(index + 1));
			assertThat(saved.get("rest")).isEqualTo(JSON.valueToTree(rest));
			assertThat(saved.get("alerts")).isEqualTo(defaults.get("alerts"));
			assertThat(JSON.readTree(browser.get(SETTINGS).body())).isEqualTo(saved);
		}
	}

	@Test void savingRestIntervalsOnlyChangesTheAuthenticatedAccount() throws Exception {
		try (var other = new Browser()) {
			other.login(UUID.randomUUID() + "@example.test");
			var original = JSON.readTree(other.get(SETTINGS).body());
			var response = browser.send("PATCH", SETTINGS,
					restPatch("0", 0, List.of(new RestInterval(1, 7, 0), new RestInterval(8, null, 90))), csrf);
			assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
			assertThat(JSON.readTree(response.body()).get("userId").asString()).isEqualTo(owner.id().toString());
			assertThat(JSON.readTree(browser.get(SETTINGS).body())).isEqualTo(JSON.readTree(response.body()));
			assertThat(JSON.readTree(other.get(SETTINGS).body())).isEqualTo(original);
		}
	}

	@Test
	void anonymousExpiredAndCsrfFailuresDoNotWrite() throws Exception {
		var before = snapshot(owner.id()); String body = rest("0",31,47,59);
		try (var anonymous = new Browser()) { error(anonymous.send("PATCH", SETTINGS, body, null), 401, "AUTHENTICATION_REQUIRED"); }
		error(browser.send("PATCH", SETTINGS, body, null), 403, "CSRF_INVALID");
		error(browser.send("PATCH", SETTINGS, body, "invalid"), 403, "CSRF_INVALID");
		EmailOtpFixtures.CLOCK.advance(Duration.ofDays(91));
		error(browser.send("PATCH", SETTINGS, body, csrf), 401, "AUTHENTICATION_REQUIRED");
		assertThat(snapshot(owner.id())).isEqualTo(before);
	}

	@Test
	void authenticatedSessionCannotRecreateAMissingOwner() throws Exception {
		jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?",owner.id());

		jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?",owner.id());
		WeeklyPresetFixtures.clear(jdbc, owner.id());
		jdbc.update("WITH removed AS (DELETE FROM auth_identities WHERE user_id=? RETURNING user_id) DELETE FROM users WHERE id IN(SELECT user_id FROM removed)",owner.id());
		error(changeSettings(),401,"AUTHENTICATION_REQUIRED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?",Integer.class,owner.id())).isZero();
	}

	@Test
	void staleGenerationIsRejectedAndLargeGenerationRemainsExact() throws Exception {
		long generation = 9007199254740993L;
		jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?", owner.id());
		WeeklyPresetFixtures.clear(jdbc, owner.id());
		jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", owner.id()); jdbc.update("UPDATE users SET data_generation=? WHERE id=?", generation, owner.id());
		jdbc.update("INSERT INTO user_workout_settings(user_id,data_generation) VALUES (?,?)", owner.id(), generation);
		var before = snapshot(owner.id());
		error(changeSettings(), 409, "DATA_GENERATION_MISMATCH");
		assertThat(snapshot(owner.id())).isEqualTo(before);
		String current = rest(Long.toString(generation),31,47,59);
		var result = browser.send("PATCH", SETTINGS, current, csrf);
		assertThat(result.statusCode()).isEqualTo(200);
		assertThat(JSON.readTree(result.body()).get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
	}

	static Stream<String> invalidBodies() {
		String valid = rest("0", 31, 47, 59);
		var bodies = new ArrayList<String>();
		for (String value : List.of("-1", "3601", "1.5", "1.0", "2147483648", "\"30\"", "true", "null")) {
			bodies.add(valid.replace("\"seconds\":31", "\"seconds\":" + value));
		}
		for (String value : List.of("0", "null", "\"-1\"", "\"01\"", "\"9223372036854775808\"")) bodies.add(valid.replace("\"dataGeneration\":\"0\"", "\"dataGeneration\":" + value));
		for (String value : List.of("{}", "[]", "null", "{bad", valid.replaceFirst("\\{", "{\"userId\":\"spoof\","))) bodies.add(value);
		for (String groups : List.of("", ",\"rest\":null", ",\"alerts\":{}", ",\"alerts\":null",
				",\"alerts\":{\"volume\":101}", ",\"alerts\":{\"volume\":null}", ",\"alerts\":{\"top\":1}",
				",\"alerts\":{\"visual\":\"flash\"}", ",\"alerts\":{\"thresholdSeconds\":20}",
				",\"alerts\":{\"middleAtSeconds\":10}")) {
			bodies.add("{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"" + groups + "}");
		}
		for (String intervals : List.of("[]", "{}", """
				[{"minReps":1,"maxReps":3,"seconds":30}]
				""", """
				[{"minReps":1,"maxReps":null,"seconds":30},{"minReps":4,"maxReps":null,"seconds":60}]
				""", """
				[{"minReps":1,"maxReps":3,"seconds":30},{"minReps":3,"maxReps":null,"seconds":60}]
				""", """
				[{"minReps":1,"maxReps":3,"seconds":30},{"minReps":5,"maxReps":null,"seconds":60}]
				""", """
				[{"minReps":4,"maxReps":null,"seconds":60},{"minReps":1,"maxReps":3,"seconds":30}]
				""", """
				[{"minReps":1,"maxReps":4,"seconds":30},{"minReps":5,"maxReps":4,"seconds":40},{"minReps":6,"maxReps":null,"seconds":60}]
				""", """
				[{"minReps":0,"maxReps":null,"seconds":30}]
				""", """
				[{"minReps":1.0,"maxReps":null,"seconds":30}]
				""", """
				[{"minReps":1,"maxReps":3.5,"seconds":30},{"minReps":4,"maxReps":null,"seconds":60}]
				""", """
				[{"minReps":1,"seconds":30}]
				""", """
				[{"minReps":1,"maxReps":null}]
				""", """
				[{"minReps":1,"maxReps":null,"seconds":30,"id":1}]
				""")) {
			bodies.add("{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\",\"alerts\":{\"volume\":42},\"rest\":" + intervals + "}");
		}
		return bodies.stream();
	}
	@ParameterizedTest @MethodSource("invalidBodies")
	void invalidJsonTypesValuesAndUnknownOwnerFieldsLeaveDomainUnchanged(String body) throws Exception {
		var before = snapshot(owner.id());
		error(browser.send("PATCH", SETTINGS, body, csrf), 400, "INVALID_REQUEST");
		assertThat(snapshot(owner.id())).isEqualTo(before);
	}

	@Test
	void queryIsNotAnAlternateOwnerOrGenerationInput() throws Exception {
		var before = snapshot(owner.id());
		error(browser.send("PATCH", SETTINGS+"?userId=spoof", rest("0",31,47,59), csrf), 400, "INVALID_REQUEST");
		assertThat(snapshot(owner.id())).isEqualTo(before);
	}

	@Test
	void concurrentSettingsUpdatesRejectLostUpdates() throws Exception {
		var barrier = new CyclicBarrier(2);
		WorkoutReadFixtures.observer = event -> {
			String sql = event.sql().toLowerCase(Locale.ROOT);
			if (event.before() && sql.startsWith("select") && sql.contains("from user_workout_settings")) {
				try { barrier.await(8, TimeUnit.SECONDS); } catch (Exception failure) { throw new IllegalStateException(failure); }
			}
		};
		List<HttpResponse<String>> responses;
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> changeSettings());
			var second = executor.submit(() -> browser.send("PATCH", SETTINGS, rest("0", 17, 29, 43), csrf));
			responses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
		} finally { WorkoutReadFixtures.observer = null; }
		assertThat(responses.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(200, 409);
		var conflict = responses.stream().filter(response -> response.statusCode()==409).findFirst().orElseThrow();
		error(conflict,409,"WRITE_CONFLICT");
		var winner = responses.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
		assertThat(JSON.readTree(browser.get(SETTINGS).body())).isEqualTo(JSON.readTree(winner.body()));
		assertThat(jdbc.queryForObject("SELECT version FROM user_workout_settings WHERE user_id=?",Long.class,owner.id())).isEqualTo(1L);
	}

	@Test
	void actualDatabaseFailureAfterDmlRollsBackEntireWrite() throws Exception {
		var before = snapshot(owner.id()); var once = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			if (!event.before() && domainDml(event.sql()) && once.compareAndSet(false,true)) {
				try (var statement = event.connection().createStatement()) { statement.execute("SELECT 1/0"); }
				catch (SQLException failure) { throw new IllegalStateException("Synthetic database failure",failure); }
			}
		};
		try { error(changeSettings(),500,"WORKOUT_DATA_WRITE_FAILED"); }
		finally { WorkoutReadFixtures.observer = null; }
		assertThat(once).isTrue(); assertThat(snapshot(owner.id())).isEqualTo(before);
	}

	@Test void connectionLossAfterDmlIs503AndDoesNotCommit() throws Exception {
		var before = snapshot(owner.id()); var once = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			if (!event.before() && domainDml(event.sql()) && once.compareAndSet(false,true)) {
				try (var statement = event.connection().createStatement(); var result = statement.executeQuery("SELECT pg_backend_pid()")) {
					result.next(); independent().queryForObject("SELECT pg_terminate_backend(?)",Boolean.class,result.getInt(1));
					try (var probe = event.connection().createStatement()) { probe.execute("SELECT 1"); }
				} catch (SQLException failure) { throw new IllegalStateException("Synthetic connection loss", failure); }
			}
		};
		try { error(changeSettings(),503,"WORKOUT_DATA_UNAVAILABLE"); }
		finally { WorkoutReadFixtures.observer = null; }
		assertThat(snapshot(owner.id())).isEqualTo(before);
		assertThat(changeSettings().statusCode()).isEqualTo(200);
	}

	@Test void ownerLockPreventsGenerationMutationAndJdbcJpaShareOneTransaction() throws Exception {
		var identities = new ArrayList<String>(); var checked = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			if (event.before() || !(event.sql().contains("FOR SHARE") || domainDml(event.sql()))) return;
			try (var statement = event.connection().createStatement(); var rs = statement.executeQuery("SELECT pg_backend_pid(),txid_current(),current_setting('transaction_read_only')")) {
				rs.next(); assertThat(rs.getString(3)).isEqualTo("off"); identities.add(rs.getInt(1)+":"+rs.getLong(2));
			} catch (SQLException failure) { throw new IllegalStateException(failure); }
			if (event.sql().contains("FOR SHARE") && checked.compareAndSet(false,true)) {
				try (var connection = Objects.requireNonNull(independent().getDataSource()).getConnection(); var statement = connection.createStatement()) {
					statement.execute("SET lock_timeout='150ms'");
					assertThatThrownBy(() -> statement.executeUpdate("UPDATE users SET data_generation=data_generation WHERE id='"+owner.id()+"'"))
							.isInstanceOf(SQLException.class).satisfies(failure -> assertThat(((SQLException)failure).getSQLState()).isEqualTo("55P03"));
				} catch (SQLException failure) { throw new IllegalStateException(failure); }
			}
		};
		try { assertThat(changeSettings().statusCode()).isEqualTo(200); }
		finally { WorkoutReadFixtures.observer = null; }
		assertThat(checked).isTrue(); assertThat(identities).hasSize(2); assertThat(new HashSet<>(identities)).hasSize(1);
	}

	@Test void missingSettingsFailsWithoutRecreatingDefaults() throws Exception {
		jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?",owner.id());
		error(changeSettings(),500,"WORKOUT_SETTINGS_MISSING");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_workout_settings WHERE user_id=?",Integer.class,owner.id())).isZero();
	}

	HttpResponse<String> changeSettings() throws Exception { return browser.send("PATCH", SETTINGS, rest("0",31,47,59), csrf); }
	static String rest(String generation, int low, int medium, int high) {
		return restPatch(generation, 0, List.of(new RestInterval(1, 5, low), new RestInterval(6, 10, 150),
				new RestInterval(11, 12, medium), new RestInterval(13, null, high)));
	}
	private static String restPatch(String generation, int version, List<RestInterval> rest) {
		return JSON.writeValueAsString(Map.of("dataGeneration", generation, "expectedVersion", Integer.toString(version), "rest", rest));
	}
	static boolean domainDml(String sql) { String value=sql.toLowerCase(Locale.ROOT); return (value.startsWith("update")||value.startsWith("insert")) && value.contains("user_workout_settings"); }
	static JdbcTemplate independent() { return new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword())); }
	static Map<String,Object> snapshot(UUID user) {
		return Map.of("exercises",jdbc.queryForList("SELECT to_jsonb(e)::text FROM standard_exercise e ORDER BY id",String.class),
				"settings",jdbc.queryForList("SELECT to_jsonb(s)::text FROM user_workout_settings s WHERE user_id=?",String.class,user),
				"user",jdbc.queryForList("SELECT to_jsonb(u)::text FROM users u WHERE id=?",String.class,user));
	}
	static void error(HttpResponse<String> response, int status, String code) { assertThat(response.statusCode()).isEqualTo(status); headers(response); assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(JSON.writeValueAsString(Map.of("code",code)))); }
	static void headers(HttpResponse<String> response) { WorkoutReadIntegrationTests.headers(response); }

	@ParameterizedTest @ValueSource(strings = {"POST", "PATCH"})
	void productionPersonalWriteUrlsKeepAuthenticationAndCsrfBoundaries(String method) throws Exception {
		String path = "/api/v1/exercises" + (method.equals("PATCH") ? "/" + exercise : "");
		var before = snapshot(owner.id());
		try (var anonymous = new Browser()) { error(anonymous.send(method,path,"{}",null),401,"AUTHENTICATION_REQUIRED"); }
		error(browser.send(method,path,"{}",null),403,"CSRF_INVALID");
		error(browser.send(method,path,"{}","invalid"),403,"CSRF_INVALID");
		EmailOtpFixtures.CLOCK.advance(Duration.ofDays(91));
		error(browser.send(method,path,"{}",csrf),401,"AUTHENTICATION_REQUIRED");
		assertThat(snapshot(owner.id())).isEqualTo(before);
	}

    @Test void productionPersonalWriteUrlsDenyAuthenticatedRequestsBeforeValidationAndNeverWrite() throws Exception {
        var before=snapshot(owner.id());
        for (String body:List.of(JSON.writeValueAsString(Map.of("id",UUID.randomUUID(),"dataGeneration","0","name","test")),"{bad","{}"))
            error(browser.send("POST","/api/v1/exercises",body,csrf),403,"ACCESS_DENIED");
        for (UUID id:List.of(exercise,UUID.randomUUID()))
            error(browser.send("PATCH","/api/v1/exercises/"+id,"{\"dataGeneration\":\"0\",\"name\":\"test\"}",csrf),403,"ACCESS_DENIED");
        assertThat(snapshot(owner.id())).isEqualTo(before);
    }

    static final class Browser implements AutoCloseable {
		final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(5)).build();
		void login(String email) throws Exception {
			String token=csrf(); var issued=send("POST","/api/v1/auth/email-otp/request",JSON.writeValueAsString(EmailOtpFixtures.signupRequest(email)),token);
			assertThat(issued.statusCode()).isEqualTo(202);
			var message=app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
			assertThat(send("POST","/api/v1/auth/email-otp/verify",JSON.writeValueAsString(Map.of("email",email,"challengeId",message.issuanceId(),"code",message.code(), "deviceId", java.util.UUID.randomUUID())),token).statusCode()).isEqualTo(204);
		}
		String csrf() throws Exception { return JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString(); }
		HttpResponse<String> get(String path) throws Exception { return send("GET",path,null,null); }
		HttpResponse<String> send(String method,String path,String body,String token) throws Exception {
			var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+((WebServerApplicationContext)app).getWebServer().getPort()+path))
					.timeout(Duration.ofSeconds(15)).header("X-Request-ID","untrusted-request-id");
			if(token!=null) request.header("X-CSRF-TOKEN",token);
			if(body!=null) request.header("Content-Type","application/json");
			return client.send(request.method(method,body==null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
		}
		@Override public void close() { client.close(); }
	}
}
