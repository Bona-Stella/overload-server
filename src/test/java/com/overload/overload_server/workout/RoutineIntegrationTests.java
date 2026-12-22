package com.overload.overload_server.workout;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.*;
import com.overload.overload_server.catalog.CatalogReviewService;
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
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

@Tag("postgres")
@Testcontainers
class RoutineIntegrationTests {
	static final JsonMapper JSON = JsonMapper.builder().build();
	@Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_routine_isolated_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
	static ConfigurableApplicationContext app;
	static JdbcTemplate jdbc;
	Account owner; Browser browser; String csrf, email;
	UUID routine, exercise, first, second, cardio, otherCardio, loginDevice;

	@BeforeAll static void start() {
		assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432, 5433);
		assertThat(POSTGRES.getDatabaseName()).isEqualTo("overload_routine_isolated_test");
		var key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
		var routineFileKey = new byte[32]; new java.security.SecureRandom().nextBytes(routineFileKey);
		app = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class, WorkoutReadFixtures.class)
				.web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
						"--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
						"--spring.datasource.password=" + POSTGRES.getPassword(), "--server.address=127.0.0.1", "--server.port=0",
						"--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(key),
						"--ROUTINE_SHARE_HMAC_KEY=" + Base64.getEncoder().encodeToString(routineFileKey), "--OTP_EMAIL_ENABLED=false", "--GOOGLE_OIDC_ENABLED=false",
						"--GOOGLE_REAUTH_ENABLED=false", "--spring.session.jdbc.cleanup-cron=-", "--logging.level.root=WARN", "--spring.main.banner-mode=off");
		jdbc = app.getBean(JdbcTemplate.class); MixedPersistenceAssertions.verify(app);
	}
	@BeforeEach void prepare() throws Exception {
		WorkoutReadFixtures.observer = null; EmailOtpFixtures.CLOCK.reset(); app.getBean(EmailOtpFixtures.FakeSender.class).reset();
		jdbc.update("DELETE FROM email_otp_rate_limits");
		email = UUID.randomUUID() + "@example.test";
		owner = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email), null);
		exercise = CatalogFixtures.reviewedExercise(jdbc);
		cardioStandard = CatalogFixtures.reviewedCardio(jdbc, "러닝머신", CatalogFixtures.TREADMILL);
		routine = UUID.randomUUID(); first = UUID.randomUUID(); second = UUID.randomUUID(); cardio = UUID.randomUUID(); otherCardio = UUID.randomUUID();
		loginDevice = UUID.randomUUID();
		browser = new Browser(); browser.login(email, loginDevice); csrf = browser.csrf();
	}
	@AfterEach void cleanup() { WorkoutReadFixtures.observer = null; if (browser != null) browser.close(); }
	@AfterAll static void stop() { if (app != null) app.close(); }

 @Test void tagsCatalogIdentityAndNewestCreationOrderRoundTripWithoutRewritingOldPlans() throws Exception {
   create();var before=jdbc.queryForMap("SELECT * FROM routine_cardio_placements WHERE id=?",cardio);
   var old=node(browser.get(path()));assertThat(old.get("tag").isNull()).isTrue();assertThat(old.get("createdAt").asString()).isNotBlank();
   var body=updateBody(0);body.put("tag","MIXED");var tagged=node(put(body));assertThat(tagged.get("tag").asString()).isEqualTo("MIXED");
   assertThat(jdbc.queryForMap("SELECT * FROM routine_cardio_placements WHERE id=?",cardio)).isEqualTo(before);
   body=updateBody(1);assertThat(node(put(body)).get("tag").asString()).isEqualTo("MIXED");
   body.put("tag",null);assertThat(node(put(body)).get("tag").isNull()).isTrue();
   var catalog=node(browser.get("/api/v1/standard-exercises/cardio-choices"));
   assertThat(catalog.get("activities")).anyMatch(choice -> choice.path("id").asString().equals(cardioStandard.toString())
           && choice.path("activityId").asString().equals(CatalogFixtures.TREADMILL.toString()));
   EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(1));
   var newer=createBody();var next=UUID.randomUUID();newer.put("id",next);newer.put("tag","CARDIO");newer.put("weightPlacements",List.of());
   var p=new LinkedHashMap<String,Object>();p.put("kind","TREADMILL");p.put("name","러닝머신");p.put("targetSeconds",600);p.put("targetDistanceKm",null);p.put("intensity",null);p.put("inclinePercent",null);p.put("resistance",null);p.put("activityId",CatalogFixtures.TREADMILL);p.put("standardExerciseId",cardioStandard);
   newer.put("cardioPlacements",List.of(Map.of("id",UUID.randomUUID(),"plan",p)));assertThat(browser.send("POST","/api/v1/routines",json(newer),csrf).statusCode()).isEqualTo(201);
   assertThat(node(browser.get("/api/v1/routines")).get("routines").get(0).get("id").asString()).isEqualTo(next.toString());
   p.put("name","mismatch");newer.put("id",UUID.randomUUID());newer.put("cardioPlacements",List.of(Map.of("id",UUID.randomUUID(),"plan",p)));assertThat(browser.send("POST","/api/v1/routines",json(newer),csrf).statusCode()).isEqualTo(400);
 }

	@Test void unpublishingCardioBlocksNewSelectionButPreservesTheSavedPlacement() throws Exception {
		assertThat(create().statusCode()).isEqualTo(201);
		var original = jdbc.queryForMap("SELECT standard_exercise_id,activity_id,kind,name FROM routine_cardio_placements WHERE id=?", cardio);
		var reviews = app.getBean(CatalogReviewService.class);
		var review = reviews.get(cardioStandard);
		var current = review.content();
		var edited = new CatalogReviewService.Content("새 표준명", current.aliases(), current.exerciseType(), current.recordMethod(),
				current.equipmentDescription(), current.jointType(), current.instructionsKo(), current.primary(), current.secondary(),
				current.pplSplit(), current.frontBackSplit(), current.reviewedRegionCode(), false, current.splitsReviewed());
		reviews.replace(cardioStandard, new CatalogReviewService.Change(review.updatedAt(), edited, null));
		assertThat(browser.get("/api/v1/standard-exercises/" + cardioStandard).statusCode()).isEqualTo(404);
		assertThat(node(browser.get("/api/v1/standard-exercises/catalog")).get("exercises"))
				.noneMatch(row -> row.get("id").asString().equals(cardioStandard.toString()));
		assertThat(node(browser.get("/api/v1/standard-exercises/cardio-choices")).get("activities"))
				.noneMatch(row -> row.get("id").asString().equals(cardioStandard.toString()));
		var edit = updateBody(0);
		edit.put("name", "기존 루틴 편집");
		assertThat(put(edit).statusCode()).isEqualTo(200);
		assertThat(jdbc.queryForMap("SELECT standard_exercise_id,activity_id,kind,name FROM routine_cardio_placements WHERE id=?", cardio))
				.isEqualTo(original);

		var next = createBody();
		next.put("id", UUID.randomUUID());
		next.put("weightPlacements", List.of());
		next.put("cardioPlacements", List.of(cardio(UUID.randomUUID(), null)));
		error(browser.send("POST", "/api/v1/routines", json(next), csrf), 400, "INVALID_REQUEST");
		var unlinked = new LinkedHashMap<>(Map.<String, Object>of("kind", "TREADMILL", "name", "러닝머신", "targetSeconds", 60));
		for (var key : List.of("targetDistanceKm", "intensity", "inclinePercent", "resistance")) unlinked.put(key, null);
		next.put("cardioPlacements", List.of(Map.of("id", UUID.randomUUID(), "plan", unlinked)));
		error(browser.send("POST", "/api/v1/routines", json(next), csrf), 400, "INVALID_REQUEST");
	}

	@Test void emptyAccountHasNoRoutinesAndMixedCreateAllowsDuplicateNamesAndRepeatedExercise() throws Exception {
		assertThat(node(browser.get("/api/v1/routines")).get("routines").size()).isZero();
		var oldExercise = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);
		var response = create(); assertThat(response.statusCode()).isEqualTo(201); headers(response);
		assertThat(response.headers().firstValue("Location").orElseThrow()).isEqualTo(path());
		var result = node(response); assertThat(result.get("name").asString()).isEqualTo("  同名 루틴 Ω  ");
		assertThat(result.get("version").asString()).isEqualTo("0");
		assertThat(result.get("dataGeneration").isString()).isTrue();
		assertThat(result.get("weightPlacements").size()).isEqualTo(2);
		assertThat(result.get("cardioPlacements").size()).isEqualTo(2);
		assertThat(result.get("weightPlacements").get(0).get("initialWeightKg").asString()).isEqualTo("60");
		assertThat(result.get("weightPlacements").get(1).get("approvedWeightKg").asString()).isEqualTo("0");
		assertThat(events()).isEmpty();
		error(browser.send("POST", "/api/v1/routines", json(createBody()), csrf), 409, "ROUTINE_ID_CONFLICT");
		var duplicateName = createBody(); duplicateName.put("id", UUID.randomUUID());
		duplicateName.put("weightPlacements", List.of(newWeight(UUID.randomUUID(), "1")));
		duplicateName.put("cardioPlacements", List.of());
		assertThat(browser.send("POST", "/api/v1/routines", json(duplicateName), csrf).statusCode()).isEqualTo(201);
		assertThat(node(browser.get("/api/v1/routines")).get("routines").size()).isEqualTo(2);
		assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise)).isEqualTo(oldExercise);
		assertThat(browser.get("/api/v1/standard-exercises/search-data").statusCode()).isEqualTo(200);
		assertThat(browser.get("/api/v1/workout-settings").statusCode()).isEqualTo(200);
	}
    @Test void scheduleSummaryCountsOnlyActivePlacementsAndKeepsWeightBeforeCardio() throws Exception {
        var detail = node(create());
        var list = node(browser.get("/api/v1/routines")).at("/routines/0");
        String weightName = detail.at("/weightPlacements/0/exerciseName").asString();
        assertThat(list.at("/scheduleSummary/representativeExerciseNames").valueStream().map(JsonNode::asString))
                .containsExactly(weightName, weightName);
        assertThat(list.at("/scheduleSummary/plannedWeightSets").asString()).isEqualTo("6");
        assertThat(list.at("/scheduleSummary/cardioExerciseCount").asInt()).isEqualTo(2);
        var edit = updateBody(0);
        edit.put("weightPlacements", List.of(weight(second, "EXISTING", 4)));
        edit.put("cardioPlacements", List.of(cardio(otherCardio, "EXISTING")));
        node(put(edit));
        list = node(browser.get("/api/v1/routines")).at("/routines/0");
        assertThat(list.get("version").asString()).isEqualTo("1");
        assertThat(list.at("/scheduleSummary/weightExerciseCount").asInt()).isEqualTo(1);
        assertThat(list.at("/scheduleSummary/cardioExerciseCount").asInt()).isEqualTo(1);
        assertThat(list.at("/scheduleSummary/plannedWeightSets").asString()).isEqualTo("4");
        assertThat(list.at("/scheduleSummary/representativeExerciseNames").valueStream().map(JsonNode::asString))
                .containsExactly(weightName, detail.at("/cardioPlacements/1/plan/name").asString());
    }

	@Test void childChangesSwapsAndApprovalIncrementParentExactlyOnceAndNoopDoesNotWrite() throws Exception {
		create(); var input = updateBody(0);
		input.put("weightPlacements", List.of(weight(second, "EXISTING", 4), weight(first, "EXISTING", 3)));
		input.put("cardioPlacements", List.of(cardio(otherCardio, "EXISTING"), cardio(cardio, "EXISTING")));
		input.put("weightApprovals", List.of(approval(first, "62.5")));
		var result = node(put(input)); assertThat(result.get("version").asString()).isEqualTo("1");
		assertThat(weightRow(first).get("initial_weight").toString()).isEqualTo("60.000000");
		assertThat(weightRow(first).get("approved_weight").toString()).isEqualTo("62.500000");
		assertThat(weightRow(second).get("approved_weight").toString()).isEqualTo("0.000000");
		assertThat(events()).hasSize(1); var fact = events().getFirst();
		assertThat(fact).contains("ROUTINE_EDITOR", "62.500000", "60.000000");
		assertThat(result.get("weightPlacements").get(0).get("id").asString()).isEqualTo(second.toString());
		input.put("expectedVersion", "1"); var before = snapshot();
		var dml = new AtomicInteger(); WorkoutReadFixtures.observer = event -> {
			if (event.before() && domainDml(event.sql())) dml.incrementAndGet();
		};
		try { assertThat(node(put(input)).get("version").asString()).isEqualTo("1"); }
		finally { WorkoutReadFixtures.observer = null; }
		assertThat(dml).hasValue(0); assertThat(snapshot()).isEqualTo(before);
		input.put("expectedVersion", "0"); error(put(input), 409, "ROUTINE_VERSION_CONFLICT");
		assertThat(snapshot()).isEqualTo(before);
	}
	@Test void explicitRestorePreservesWeightLineageAndCardioIdsWithoutNewApprovalFacts() throws Exception {
		create(); var input = updateBody(0); input.put("weightApprovals", List.of(approval(first, "65"))); put(input);
		var event = events(); var initial = weightRow(first).get("initial_weight");
		input = updateBody(1); input.put("weightPlacements", List.of(weight(second, "EXISTING", 3)));
		input.put("cardioPlacements", List.of(cardio(otherCardio, "EXISTING"))); put(input);
		assertThat(weightRow(first).get("deleted_at")).isNotNull();
		var removed = node(browser.get(path() + "/removed-placements"));
		assertThat(removed.get("weightPlacements").get(0).get("id").asString()).isEqualTo(first.toString());
		assertThat(removed.get("cardioPlacements").get(0).get("id").asString()).isEqualTo(cardio.toString());
		input = updateBody(2); input.put("weightPlacements", List.of(weight(first, "RESTORE", 3), weight(second, "EXISTING", 3)));
		input.put("cardioPlacements", List.of(cardio(cardio, "RESTORE"), cardio(otherCardio, "EXISTING")));
		assertThat(node(put(input)).get("version").asString()).isEqualTo("3");
		assertThat(weightRow(first)).containsEntry("initial_weight", initial).containsEntry("deleted_at", null);
		assertThat(weightRow(first).get("approved_weight").toString()).isEqualTo("65.000000");
		assertThat(events()).isEqualTo(event);
		assertThat(node(browser.get(path() + "/removed-placements")).get("weightPlacements").size()).isZero();
	}
	@Test void newBaselineUsesNewIdAndInitialValuesCannotOverwriteExistingOrRestoredPlacements() throws Exception {
		create(); var input = updateBody(0); var forbidden = weight(first, "EXISTING", 3); forbidden.put("initialWeightKg", "1");
		input.put("weightPlacements", List.of(forbidden)); var before = snapshot();
		error(put(input), 400, "INVALID_REQUEST"); assertThat(snapshot()).isEqualTo(before);
		input = updateBody(0); var newId = UUID.randomUUID(); var fresh = newWeight(newId, "0.000001"); fresh.put("mode", "NEW");
		input.put("weightPlacements", List.of(fresh)); put(input);
		assertThat(weightRow(first).get("deleted_at")).isNotNull();
		assertThat(weightRow(newId).get("initial_weight").toString()).isEqualTo("0.000001");
		assertThat(events()).isEmpty();
		input = updateBody(1); input.put("weightPlacements", List.of(weight(first, "RESTORE", 3), weight(newId, "EXISTING", 3)));
		var restored = weight(first, "RESTORE", 3); restored.put("initialWeightKg", "10"); input.put("weightPlacements", List.of(restored));
		error(put(input), 400, "INVALID_REQUEST");
	}
	@Test void routineDeletePreservesPlacementAndEventFactsAndCannotBeUndoneByOldWrites() throws Exception {
		create(); var input = updateBody(0); input.put("weightApprovals", List.of(approval(first, "65"))); put(input);
		var rows = jdbc.queryForList("SELECT to_jsonb(p)::text FROM routine_weight_placements p WHERE routine_id=? ORDER BY id", String.class, routine);
		var event = events();
		assertThat(browser.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", "1")), csrf).statusCode()).isEqualTo(204);
		var before = snapshot();
		assertThat(browser.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", "0")), csrf).statusCode()).isEqualTo(204);
		error(browser.get(path()), 404, "ROUTINE_NOT_FOUND"); error(put(updateBody(2)), 404, "ROUTINE_NOT_FOUND");
		error(create(), 409, "ROUTINE_ID_CONFLICT");
		assertThat(snapshot()).isEqualTo(before); assertThat(events()).isEqualTo(event);
		assertThat(jdbc.queryForList("SELECT to_jsonb(p)::text FROM routine_weight_placements p WHERE routine_id=? ORDER BY id", String.class, routine)).isEqualTo(rows);
	}
	@Test void approvalFailureRollsBackPreviouslyFlushedNameOrderPlanAndWeights() throws Exception {
		create(); var before = snapshot(); var input = updateBody(0); input.put("name", "must roll back");
		input.put("weightPlacements", List.of(weight(second, "EXISTING", 5), weight(first, "EXISTING", 3)));
		input.put("cardioPlacements", List.of(cardio(cardio, "EXISTING")));
		input.put("weightApprovals", List.of(approval(first, "62.5")));
		var observed = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			if (event.before() && event.sql().toLowerCase(Locale.ROOT).startsWith("insert into progress_change_events")) {
				observed.set(true); throw new org.springframework.dao.DataAccessResourceFailureException("isolated injected failure");
			}
		};
		try { error(put(input), 503, "WORKOUT_DATA_UNAVAILABLE"); } finally { WorkoutReadFixtures.observer = null; }
		assertThat(observed).isTrue(); assertThat(snapshot()).isEqualTo(before);
	}
	@ParameterizedTest @ValueSource(strings = {"PUT", "DELETE"})
	void concurrentRequestsWaitOnOwnerAndOnlyOneExpectedVersionCanChangeIt(String competingMethod) throws Exception {
		create(); var barrier = new CyclicBarrier(2); var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
		// Both management writes serialize on the same owner as START.
		String lockTable = "users";
		var firstLocked = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			String sql = event.sql().toLowerCase(Locale.ROOT);
			if (sql.startsWith("select") && sql.contains("from " + lockTable + " ") && sql.contains("for ")) {
				try {
					if (event.before()) barrier.await(10, TimeUnit.SECONDS);
					else if (firstLocked.compareAndSet(false, true)) { locked.countDown(); if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("release timeout"); }
				} catch (Exception failure) { throw new IllegalStateException(failure); }
			}
		};
		List<HttpResponse<String>> responses;
		try (var executor = Executors.newFixedThreadPool(2)) {
			var input = updateBody(0); input.put("weightApprovals", List.of(approval(first, "65")));
			var one = executor.submit(() -> put(input));
			var two = executor.submit(() -> competingMethod.equals("PUT") ? put(updateBodyWithCount(0, 4))
					: browser.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", "0")), csrf));
			try {
				assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
				var independent = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5); boolean waiting;
				do { waiting = independent.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE wait_event_type='Lock' AND query ILIKE ?)", Boolean.class, "%from " + lockTable + " %"); if (!waiting) Thread.sleep(20); }
				while (!waiting && System.nanoTime() < deadline);
				assertThat(waiting).isTrue();
			} finally { release.countDown(); }
			responses = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
		} finally { release.countDown(); WorkoutReadFixtures.observer = null; }
		assertThat(jdbc.queryForObject("SELECT version FROM routines WHERE id=?", Long.class, routine)).isEqualTo(1);
		if (competingMethod.equals("PUT")) assertThat(responses.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(200, 409);
		else assertThat(responses.stream().map(HttpResponse::statusCode).toList()).satisfiesAnyOf(
				codes -> assertThat(codes).isEqualTo(List.of(200, 409)), codes -> assertThat(codes).isEqualTo(List.of(404, 204)));
		assertThat(events().size()).isLessThanOrEqualTo(1);
	}
	@Test void maxPlannedCountsAndWeightPrecisionAreStoredWithoutMaterializingSets() throws Exception {
		var body = createBody(); var weight = newWeight(first, "999.999999");
		weight.put("setCount", 100); weight.put("minReps", 1); weight.put("maxReps", 999);
		body.put("weightPlacements", List.of(weight)); body.put("cardioPlacements", List.of());
		org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(8), () -> assertThat(browser.send("POST", "/api/v1/routines", json(body), csrf).statusCode()).isEqualTo(201));
		assertThat(weightRow(first).get("set_count")).isEqualTo(100);
		assertThat(node(browser.get(path())).get("weightPlacements").get(0).get("initialWeightKg").asString()).isEqualTo("999.999999");
	}
	@ParameterizedTest @ValueSource(strings = {"weightPlacements", "cardioPlacements", "weightApprovals", "name", "expectedVersion", "dataGeneration"})
	void missingFullPutFieldIsRejectedWithoutImplicitDeletion(String missing) throws Exception {
		create(); var input = updateBody(0); input.remove(missing); var before = snapshot();
		error(put(input), 400, "INVALID_REQUEST"); assertThat(snapshot()).isEqualTo(before);
	}
	@Test void foreignResourcesStaleGenerationDeletedExerciseAndInactiveRestoreAreRejected() throws Exception {
		create(); var before = snapshot(); var input = updateBody(0);
		input.put("dataGeneration", "1"); error(put(input), 409, "DATA_GENERATION_MISMATCH");
		input = updateBody(0); input.put("weightPlacements", List.of(weight(first, "RESTORE", 3))); error(put(input), 409, "PLACEMENT_STATE_CONFLICT");
		input.put("weightPlacements", List.of(weight(UUID.randomUUID(), "EXISTING", 3))); error(put(input), 404, "PLACEMENT_NOT_FOUND");
		var foreignEmail = UUID.randomUUID() + "@example.test";
		var foreignExercise = UUID.randomUUID();
		var foreignWeight = newWeight(UUID.randomUUID(), "1"); foreignWeight.put("standardExerciseId", foreignExercise);
		input = updateBody(0); foreignWeight.put("mode", "NEW"); input.put("weightPlacements", List.of(foreignWeight));
		error(put(input), 404, "EXERCISE_NOT_FOUND"); assertThat(snapshot()).isEqualTo(before);
		try (var other = new Browser()) {
			other.login(foreignEmail);
			error(other.get(path()), 404, "ROUTINE_NOT_FOUND");
			error(other.send("PUT", path(), json(updateBody(0)), other.csrf()), 404, "ROUTINE_NOT_FOUND");
			error(other.send("DELETE", path(), json(Map.of("dataGeneration", "0", "expectedVersion", "0")), other.csrf()), 404, "ROUTINE_NOT_FOUND");
		}
		jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?", exercise);
		assertThat(put(updateBody(0)).statusCode()).isEqualTo(200);
		var inactive = newWeight(UUID.randomUUID(), "1"); inactive.put("mode", "NEW");
		input = updateBody(0); input.put("weightPlacements", List.of(inactive));
		error(put(input), 404, "EXERCISE_NOT_FOUND");
	}
	@Test void existingPlacementRemainsUsableButNewPlacementRequiresReviewedSupportedExercise() throws Exception {
		create();
		jdbc.update("UPDATE standard_exercise SET splits_reviewed=false,reviewed_region_code=NULL WHERE id=?", exercise);
		assertThat(put(updateBodyWithCount(0, 4)).statusCode()).isEqualTo(200);
		var input = updateBody(1);
		var added = newWeight(UUID.randomUUID(), "1");
		added.put("mode", "NEW");
		input.put("weightPlacements", List.of(weight(first, "EXISTING", 4), weight(second, "EXISTING", 3), added));
		var before = snapshot();
		error(put(input), 404, "EXERCISE_NOT_FOUND");
		assertThat(snapshot()).isEqualTo(before);

		var hold = UUID.randomUUID();
		jdbc.update("INSERT INTO standard_exercise (id,name,exercise_type,record_method,load_semantics) VALUES (?,'hold','STATIC_HOLD','HOLD_DURATION',NULL)", hold);
		added.put("standardExerciseId", hold);
		error(put(input), 404, "EXERCISE_NOT_FOUND");
		assertThat(snapshot()).isEqualTo(before);
		assertThat(node(browser.get(path())).get("weightPlacements").get(0).get("standardExerciseId").asString())
				.isEqualTo(exercise.toString());
	}
	@Test void largeGenerationIsExactAndOldGenerationCannotWrite() throws Exception {
		jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?", owner.id());
		long generation = 9007199254740993L;
		WeeklyPresetFixtures.clear(jdbc, owner.id());
		jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", owner.id()); jdbc.update("UPDATE users SET data_generation=? WHERE id=?", generation, owner.id());
		error(create(), 409, "DATA_GENERATION_MISMATCH");
		var body = createBody(); body.put("dataGeneration", Long.toString(generation));
		assertThat(node(browser.send("POST", "/api/v1/routines", json(body), csrf)).get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
		error(put(updateBody(0)), 409, "DATA_GENERATION_MISMATCH");
		assertThat(node(browser.get(path())).get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
	}
	@Test void authenticationCsrfQueriesBodiesAndProtocolErrorsKeepExistingBoundaries() throws Exception {
		create();
		try (var anonymous = new Browser()) {
			for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
				String url = method.equals("POST") ? "/api/v1/routines" : path();
				error(anonymous.send(method, url, method.equals("GET") ? null : "{}", null), 401, "AUTHENTICATION_REQUIRED");
			}
		}
		for (String method : List.of("POST", "PUT", "DELETE")) error(browser.send(method, method.equals("POST") ? "/api/v1/routines" : path(), "{}", null), 403, "CSRF_INVALID");
		error(browser.get(path() + "?userId=spoof"), 400, "INVALID_REQUEST");
		error(browser.send("GET", path(), "{}", null), 400, "INVALID_REQUEST");
		error(browser.get("/api/v1/routines/1-1-1-1-1"), 400, "INVALID_REQUEST");
		assertThat(browser.send("PATCH", path(), "{}", csrf).statusCode()).isEqualTo(405);
		var input = updateBody(0); input.put("userId", owner.id()); error(put(input), 400, "INVALID_REQUEST");
	}
	@Test void versionOverflowRollsBackAllChildrenAndApprovalFacts() throws Exception {
		create(); jdbc.update("UPDATE routines SET version=? WHERE id=?", Long.MAX_VALUE, routine); var before = snapshot();
		var input = updateBody(Long.MAX_VALUE); input.put("weightApprovals", List.of(approval(first, "65")));
		error(put(input), 409, "WRITE_CONFLICT"); assertThat(snapshot()).isEqualTo(before);
	}
	@Test void simultaneousPostWithSameFixedIdsCreatesOneAggregateOnly() throws Exception {
		var barrier = new CyclicBarrier(2);
		WorkoutReadFixtures.observer = event -> {
			// Synchronize the two HTTP requests before either transaction acquires the owner lock.
			if (event.before() && event.sql().equals("SELECT data_generation FROM users WHERE id=? FOR UPDATE")) {
				try { barrier.await(10, TimeUnit.SECONDS); } catch (Exception failure) { throw new IllegalStateException(failure); }
			}
		};
		try (var executor = Executors.newFixedThreadPool(2)) {
			var one = executor.submit(this::create); var two = executor.submit(this::create);
			var responses = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
			assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
			error(responses.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow(), 409, "ROUTINE_ID_CONFLICT");
		} finally { WorkoutReadFixtures.observer = null; }
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routines WHERE id=?", Integer.class, routine)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_weight_placements WHERE routine_id=?", Integer.class, routine)).isEqualTo(2);
		assertThat(events()).isEmpty();
	}
	@Test void readUsesOneSnapshotEvenWhenAnotherTransactionChangesRootAndChildrenAfterOwnerRead() throws Exception {
		create(); var changed = new AtomicBoolean();
		WorkoutReadFixtures.observer = event -> {
			if (!event.before() && event.sql().equals("SELECT data_generation FROM users WHERE id=?") && changed.compareAndSet(false, true)) {
				var independent = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
				var transaction = new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(independent.getDataSource()));
				transaction.executeWithoutResult(status -> {
					independent.update("UPDATE routines SET name='new snapshot',version=version+1 WHERE id=?", routine);
					independent.update("UPDATE routine_weight_placements SET set_count=4 WHERE id=?", first);
				});
			}
		};
		JsonNode result;
		try { result = node(browser.get(path())); } finally { WorkoutReadFixtures.observer = null; }
		assertThat(changed).isTrue(); assertThat(result.get("name").asString()).isEqualTo("  同名 루틴 Ω  ");
		assertThat(result.get("version").asString()).isEqualTo("0");
		assertThat(result.get("weightPlacements").get(0).get("setCount").intValue()).isEqualTo(3);
		result = node(browser.get(path())); assertThat(result.get("name").asString()).isEqualTo("new snapshot");
		assertThat(result.get("weightPlacements").get(0).get("setCount").intValue()).isEqualTo(4);
	}
	@Test void wrongLifecycleModesCrossRoutineIdsAndDirectApprovedWeightCannotMutateLineage() throws Exception {
		create(); var original = routine; routine = UUID.randomUUID(); var foreignRoutine = createBody();
		var foreignPlacement = UUID.randomUUID(); foreignRoutine.put("weightPlacements", List.of(newWeight(foreignPlacement, "1"))); foreignRoutine.put("cardioPlacements", List.of());
		assertThat(browser.send("POST", "/api/v1/routines", json(foreignRoutine), csrf).statusCode()).isEqualTo(201); routine = original;
		var input = updateBody(0); input.put("weightPlacements", List.of(weight(foreignPlacement, "EXISTING", 3)));
		error(put(input), 404, "PLACEMENT_NOT_FOUND");
		input = updateBody(0); var direct = weight(first, "EXISTING", 3); direct.put("approvedWeightKg", "65"); input.put("weightPlacements", List.of(direct));
		error(put(input), 400, "INVALID_REQUEST");
		input = updateBody(0); input.put("weightPlacements", List.of(weight(second, "EXISTING", 3))); put(input);
		input = updateBody(1); error(put(input), 409, "PLACEMENT_STATE_CONFLICT");
		var reused = newWeight(first, "65"); reused.put("mode", "NEW"); input.put("weightPlacements", List.of(reused)); error(put(input), 409, "PLACEMENT_ID_CONFLICT");
		assertThat(weightRow(first).get("approved_weight").toString()).isEqualTo("60.000000"); assertThat(events()).isEmpty();
	}
	@Test void combinationChangesRequireNewPlacementAndRestoreKeepsItsOwnApprovalHistory() throws Exception {
		create();
		var input = updateBody(0);
		input.put("weightApprovals", List.of(approval(first, "65")));
		node(put(input));
		var facts = events();
		var before = snapshot();
		var manufacturer = CatalogFixtures.manufacturer(jdbc);
		for (var changedField : List.of("manufacturerId", "loadType", "standardExerciseId")) {
			var existing = weight(first, "EXISTING", 3);
			existing.put(changedField, changedField.equals("loadType") ? "PLATE" : manufacturer);
			var rejected = updateBody(1);
			rejected.put("weightPlacements", List.of(existing));
			error(put(rejected), 400, "INVALID_REQUEST");
			assertThat(snapshot()).isEqualTo(before);
		}
		UUID freshId = UUID.randomUUID();
		var fresh = newWeight(freshId, "20");
		fresh.put("mode", "NEW");
		fresh.put("manufacturerId", manufacturer);
		fresh.put("loadType", "PLATE");
		input = updateBody(1);
		input.put("weightPlacements", List.of(fresh, weight(second, "EXISTING", 3)));
		assertThat(node(put(input)).get("version").asString()).isEqualTo("2");
		assertThat(weightRow(first).get("deleted_at")).isNotNull();
		assertThat(weightRow(freshId)).containsEntry("manufacturer_id", manufacturer).containsEntry("load_type", "PLATE");
		assertThat(weightRow(freshId).get("approved_weight").toString()).isEqualTo("20.000000");
		assertThat(events()).isEqualTo(facts);
		input = updateBody(2);
		var restore = weight(first, "RESTORE", 3);
		input.put("weightPlacements", List.of(restore));
		restore.put("loadType", "BODYWEIGHT");
		before = snapshot();
		error(put(input), 400, "INVALID_REQUEST");
		assertThat(snapshot()).isEqualTo(before);
		restore.put("loadType", null);
		assertThat(node(put(input)).get("version").asString()).isEqualTo("3");
		assertThat(weightRow(first).get("approved_weight").toString()).isEqualTo("65.000000");
		assertThat(events()).isEqualTo(facts);
	}

	@ParameterizedTest @ValueSource(strings = {"last", "first", "middle"})
	void removesAndRestoresCardioWithMixedReorderAndOnePlanVersion(String removed) throws Exception {
		var body = createBody();
		var third = UUID.randomUUID();
		var original = removed.equals("last") ? List.of(cardio, otherCardio) : List.of(cardio, otherCardio, third);
		body.put("cardioPlacements", original.stream().map(id -> cardio(id, null)).toList());
		node(browser.send("POST", "/api/v1/routines", json(body), csrf));
		var removedId = original.get(removed.equals("first") ? 0 : 1);
		var kept = original.reversed().stream().filter(id -> !id.equals(removedId)).toList();
		var input = updateBody(0);
		input.put("weightPlacements", List.of(weight(second, "EXISTING", 4), weight(first, "EXISTING", 3)));
		input.put("cardioPlacements", kept.stream().map(id -> cardio(id, "EXISTING")).toList());
		assertThat(node(put(input)).get("version").asString()).isEqualTo("1");
		assertThat(activeCardioIds()).isEqualTo(kept);
		assertThat(node(browser.get(path() + "/removed-placements")).get("cardioPlacements").get(0).get("id").asString()).isEqualTo(removedId.toString());
		var before = snapshot();
		error(put(input), 409, "ROUTINE_VERSION_CONFLICT");
		assertThat(snapshot()).isEqualTo(before);
		input.put("expectedVersion", "1");
		input.put("cardioPlacements", original.stream().map(id -> cardio(id, id.equals(removedId) ? "RESTORE" : "EXISTING")).toList());
		assertThat(node(put(input)).get("version").asString()).isEqualTo("2");
		assertThat(activeCardioIds()).isEqualTo(original);
		assertThat(jdbc.queryForList("SELECT routine_version FROM routine_plan_history WHERE routine_id=? ORDER BY routine_version", Long.class, routine))
				.containsExactly(0L, 1L, 2L);
	}

	List<UUID> activeCardioIds() {
		return jdbc.queryForList("SELECT id FROM routine_cardio_placements WHERE routine_id=? AND deleted_at IS NULL ORDER BY position", UUID.class, routine);
	}
	@Test void personalDefinitionCannotIdentifyNewRoutineAndInvalidEquipmentRollsBackWholeEdit() throws Exception {
		create();var before=snapshot();var input=updateBody(0);var weight=weight(first,"EXISTING",3);weight.put("manufacturerId",UUID.randomUUID());
		input.put("name","must roll back");input.put("weightPlacements",List.of(weight));error(put(input),400,"INVALID_REQUEST");assertThat(snapshot()).isEqualTo(before);
		UUID inactive=CatalogFixtures.manufacturer(jdbc);jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?",inactive);weight.put("manufacturerId",inactive);
		error(put(input),400,"INVALID_REQUEST");assertThat(snapshot()).isEqualTo(before);
		UUID personal=UUID.randomUUID();
		var fresh=newWeight(UUID.randomUUID(),"1");fresh.put("mode","NEW");fresh.put("standardExerciseId",personal);input.put("weightPlacements",List.of(fresh));
		error(put(input),404,"EXERCISE_NOT_FOUND");assertThat(snapshot()).isEqualTo(before);
	}
	@Test void sharedStandardExerciseDoesNotShareRoutineOwnershipOrApprovedWeights() throws Exception {
		create();String email=UUID.randomUUID()+"@example.test";UUID otherRoutine=UUID.randomUUID(),otherPlacement=UUID.randomUUID();
		try(var other=new Browser()) {
			other.login(email);var body=createBody();body.put("id",otherRoutine);body.put("weightPlacements",List.of(newWeight(otherPlacement,"10")));body.put("cardioPlacements",List.of());
			var result=node(other.send("POST","/api/v1/routines",json(body),other.csrf()));
			assertThat(result.get("weightPlacements").get(0).get("standardExerciseId").asString()).isEqualTo(exercise.toString());
			error(other.get(path()),404,"ROUTINE_NOT_FOUND");
		}
		var input=updateBody(0);input.put("weightApprovals",List.of(approval(first,"65")));put(input);
		assertThat(weightRow(otherPlacement).get("approved_weight").toString()).isEqualTo("10.000000");
		assertThat(jdbc.queryForObject("SELECT version FROM routines WHERE id=?",Long.class,otherRoutine)).isZero();
	}
	@Test void approvalFactsKeepNamesAndValuesAfterLaterRoutineAndDefinitionEdits() throws Exception {
		create(); var oldName = jdbc.queryForObject("SELECT name FROM standard_exercise WHERE id=?", String.class, exercise);
		var input = updateBody(0); input.put("weightApprovals", List.of(approval(first, "65"))); put(input); var facts = events();
		assertThat(facts.getFirst()).contains(oldName, "ROUTINE_EDITOR");
		jdbc.update("UPDATE standard_exercise SET name='later name' WHERE id=?", exercise);
		input = updateBody(1); input.put("name", "later routine"); put(input);
		assertThat(events()).isEqualTo(facts);
		assertThat(weightRow(first).get("initial_weight").toString()).isEqualTo("60.000000");
	}

	@Test void routineFileRoundTripsCurrentMixedPlansAndLeavesHistoryAndScheduleAlone() throws Exception {
		UUID manufacturer = CatalogFixtures.manufacturer(jdbc);
		var creation = createBody();
		var firstWeight = newWeight(first, "60");
		firstWeight.put("manufacturerId", manufacturer);
		firstWeight.put("loadType", "PLATE");
		creation.put("weightPlacements", List.of(firstWeight, newWeight(second, "0")));
		var treadmill = cardio(cardio, null);
		var treadmillPlan = new LinkedHashMap<>((Map<?, ?>) treadmill.get("plan"));
		var richCardio = JSON.valueToTree(treadmillPlan);
		((ObjectNode) richCardio).put("inclinePercent", "4.123456");
		((ObjectNode) richCardio).putObject("heartRateBpm").put("min", 120).putNull("max");
		((ObjectNode) richCardio).putObject("cadence").put("min", 70).put("max", 91);
		treadmill.put("plan", richCardio);
		UUID bikeActivity = UUID.fromString("ca000000-0000-4000-8000-000000000007");
		UUID bikeStandard = CatalogFixtures.reviewedCardio(jdbc, "검수 사이클", bikeActivity);
		var bikePlan = JSON.createObjectNode().put("kind", "BIKE").put("name", "검수 사이클")
				.put("targetSeconds", 713).put("activityId", bikeActivity.toString())
				.put("standardExerciseId", bikeStandard.toString()).put("targetDistanceKm", "3.123456")
				.putNull("inclinePercent").put("resistance", "7.125");
		bikePlan.putObject("intensity").put("mode", "PACE").put("value", "6.5");
		creation.put("cardioPlacements", List.of(treadmill, Map.of("id", otherCardio, "plan", bikePlan)));
		creation.put("tag", "MIXED");
		node(browser.send("POST", "/api/v1/routines", json(creation), csrf));

		var edit = updateBody(0);
		var existing = weight(first, "EXISTING", 4);
		existing.put("manufacturerId", manufacturer);
		existing.put("loadType", "PLATE");
		edit.put("weightPlacements", List.of(existing));
		edit.put("cardioPlacements", List.of(
				Map.of("id", otherCardio, "mode", "EXISTING", "plan", bikePlan),
				Map.of("id", cardio, "mode", "EXISTING", "plan", richCardio)));
		edit.put("weightApprovals", List.of(approval(first, "62.123456")));
		node(put(edit));
		UUID secondRoutine = simpleFileRoutine();
		UUID sessionId = UUID.randomUUID();
		var start = Map.of("id", sessionId, "dataGeneration", "0", "routineId", routine, "editorDeviceId", loginDevice,
				"startedAt", "2026-10-31T16:00:00.123Z", "workoutDate", "2026-11-01", "startedTimeZone", "Asia/Seoul");
		var session = node(browser.send("POST", "/api/v1/workout-sessions", json(start), csrf));
		var state = (ObjectNode) session.at("/snapshot/state").deepCopy();
		String sessionExercise = state.at("/appliedPlan/weightExercises/0/sessionExerciseId").asString();
		var set = ((tools.jackson.databind.node.ArrayNode) state.get("performedSets")).addObject();
		set.put("id", UUID.randomUUID().toString()).put("sessionExerciseId", sessionExercise).put("ordinal", 1)
				.put("weightKg", "62.123456").put("reps", 9).put("completedAt", "2026-10-31T16:02:00Z")
				.put("manufacturerId", manufacturer.toString()).put("loadType", "PLATE");
		set.putObject("weightContext").put("kind", "INITIAL_APPROVED").putNull("requestId");
		var finish = Map.of("dataGeneration", "0", "editorDeviceId", loginDevice, "writerEpoch", "0", "localRevision", "1",
				"snapshot", state, "endedAt", "2026-10-31T16:10:00Z");
		var ended = node(browser.send("POST", "/api/v1/workout-sessions/" + sessionId + "/finish", json(finish), csrf));
		assertThat(ended.get("status").asString()).isEqualTo("FINISHED");
		var beforeExport = snapshot();
		var beforeFacts = fileProtectedFacts();
		assertThat(beforeFacts.get("workout_sessions")).hasSize(1);
		assertThat(beforeFacts.get("performed_sets")).hasSize(1);
		assertThat(beforeFacts.get("progress_change_events")).hasSize(1);
		var single = exportFile(false, List.of(routine));
		assertThat(single.get("routines")).hasSize(1);
		var file = exportFile(false, List.of(secondRoutine, routine));
		assertThat(file.propertyNames()).containsExactlyInAnyOrder("format", "version", "routines");
		assertThat(file.at("/routines/0/cardioPlacements")).isEmpty();
		assertThat(file.at("/routines/1/weightPlacements")).hasSize(1);
		assertThat(file.at("/routines/1/weightPlacements/0/startingWeightKg").asString()).isEqualTo("62.123456");
		assertThat(file.at("/routines/1/weightPlacements/0/manufacturerId").asString()).isEqualTo(manufacturer.toString());
		assertThat(file.at("/routines/1/weightPlacements/0/loadType").asString()).isEqualTo("PLATE");
		for (String field : List.of("initialWeightKg", "approvedWeightKg", "userId", "dataGeneration", "createdAt", "deletedAt",
				"progressChangeEvents", "workoutSessions", "weightApprovals")) assertThat(file.toString()).doesNotContain("\"" + field + "\"");
		assertThat(file.toString()).doesNotContain(routine.toString(), first.toString(), cardio.toString());
		assertThat(snapshot()).isEqualTo(beforeExport);
		assertThat(fileProtectedFacts()).isEqualTo(beforeFacts);

		var result = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
		assertThat(result.get("memoStatus").asString()).isEqualTo("NOT_INCLUDED");
		assertThat(result.get("routineIds")).hasSize(2);
		UUID importedId = UUID.fromString(result.at("/routineIds/1").asString());
		var imported = node(browser.get("/api/v1/routines/" + importedId));
		assertThat(imported.get("name")).isEqualTo(file.at("/routines/1/name"));
		assertThat(imported.get("tag").asString()).isEqualTo("MIXED");
		assertThat(imported.get("version").asString()).isEqualTo("0");
		assertThat(imported.at("/weightPlacements/0/initialWeightKg").asString()).isEqualTo("62.123456");
		assertThat(imported.at("/weightPlacements/0/approvedWeightKg").asString()).isEqualTo("62.123456");
		assertThat(imported.at("/weightPlacements/0/id").asString()).isNotEqualTo(first.toString());
		assertThat(imported.at("/cardioPlacements/0/id").asString()).isNotEqualTo(otherCardio.toString());
		assertThat(imported.at("/cardioPlacements/0/plan")).isEqualTo(file.at("/routines/1/cardioPlacements/0/plan"));
		assertThat(imported.at("/cardioPlacements/1/plan")).isEqualTo(file.at("/routines/1/cardioPlacements/1/plan"));
		var roundTrip = exportFile(false, List.of(UUID.fromString(result.at("/routineIds/0").asString()), importedId));
		assertThat(roundTrip).isEqualTo(file);
		assertThat(jdbc.queryForList("SELECT routine_version FROM routine_plan_history WHERE routine_id=?", Long.class, importedId))
				.containsExactly(0L);
		assertThat(fileProtectedFacts()).isEqualTo(beforeFacts);
	}


	@Test void manufacturerPreferencesRespectOwnerAndCurrentRoutineAllocations() throws Exception {
		String settings = "/api/v1/workout-settings/manufacturers";
		UUID maker = CatalogFixtures.manufacturer(jdbc);
		UUID otherMaker = CatalogFixtures.manufacturer(jdbc);
		jdbc.update("UPDATE manufacturer SET origin_region='DOMESTIC' WHERE id=?", maker);
		jdbc.update("UPDATE manufacturer SET origin_region='FOREIGN' WHERE id=?", otherMaker);
		assertThat(node(browser.get("/api/v1/manufacturers")).get("manufacturers"))
				.anyMatch(row -> row.path("id").asString().equals(maker.toString()) && row.path("originRegion").asString().equals("DOMESTIC"));
		var defaultView = node(browser.get(settings));
		assertThat(defaultView.get("useAll").asBoolean()).isTrue();
		assertThat(defaultView.get("version").asString()).isEqualTo("0");
		assertThat(defaultView.get("routineCounts").isEmpty()).isTrue();
		var empty = Map.of("dataGeneration","0","expectedVersion","0","useAll",false,"selectedIds",List.of());
		assertThat(node(browser.send("PUT", settings, json(empty), csrf)).get("useAll").asBoolean()).isFalse();
		try (var other = new Browser()) {
			other.login(UUID.randomUUID() + "@example.test", UUID.randomUUID());
			assertThat(node(other.get(settings)).get("useAll").asBoolean()).isTrue();
		}
		var placement = Map.of("standardExerciseId",exercise,"manufacturerId",maker,"loadType","PLATE",
				"setCount",1,"minReps",8,"maxReps",8,"startingWeightKg","10");
		var file = JSON.readTree(json(Map.of("format","overload-routines","version",1,"routines",List.of(
				Map.of("name","제조사 가져오기","tag","PUSH","cardioPlacements",List.of(),
						"weightPlacements",List.of(placement, placement))))));
		var imported = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
		UUID importedId = UUID.fromString(imported.at("/routineIds/0").asString());
		assertThat(node(browser.get(settings)).get("routineCounts").path(maker.toString()).asLong()).isEqualTo(1);
		var secondImport = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
		String secondId = secondImport.at("/routineIds/0").asString();
		var locked = node(browser.get(settings));
		assertThat(locked.get("routineCounts").size()).isEqualTo(1);
		assertThat(locked.get("routineCounts").path(maker.toString()).asLong()).isEqualTo(2);
		assertThat(locked.get("selectedIds").valueStream().map(JsonNode::asString)).containsExactly(maker.toString());
		assertThat(locked.get("lockedIds").valueStream().map(JsonNode::asString)).containsExactly(maker.toString());
		var stale = Map.of("dataGeneration","0","expectedVersion","1","useAll",false,"selectedIds",List.of());
		error(browser.send("PUT", settings, json(stale), csrf), 409, "MANUFACTURER_PREFERENCES_CONFLICT");
		var remove = Map.of("dataGeneration","0","expectedVersion",locked.get("version").asString(),"useAll",false,"selectedIds",List.of());
		error(browser.send("PUT", settings, json(remove), csrf), 409, "MANUFACTURER_IN_USE");
		assertThat(browser.send("DELETE", "/api/v1/routines/" + importedId,
				json(Map.of("dataGeneration","0","expectedVersion","0")), csrf).statusCode()).isEqualTo(204);
		assertThat(node(browser.get(settings)).get("routineCounts").path(maker.toString()).asLong()).isEqualTo(1);
		assertThat(browser.send("DELETE", "/api/v1/routines/" + secondId,
				json(Map.of("dataGeneration","0","expectedVersion","0")), csrf).statusCode()).isEqualTo(204);
		var unlocked = node(browser.get(settings));
		assertThat(unlocked.get("routineCounts").isEmpty()).isTrue();
		assertThat(unlocked.get("lockedIds").isEmpty()).isTrue();
		assertThat(unlocked.get("selectedIds").valueStream().map(JsonNode::asString)).containsExactly(maker.toString());
		var after = node(browser.send("PUT", settings, json(remove), csrf));
		assertThat(after.get("selectedIds").isEmpty()).isTrue();
		assertThat(after.get("useAll").asBoolean()).isFalse();
		assertThat(jdbc.queryForObject("SELECT DISTINCT manufacturer_id FROM routine_weight_placements WHERE routine_id=?", UUID.class, importedId)).isEqualTo(maker);
	}

	@Test void routineFileKeepsAssistanceKgAndRejectsAnyOtherLoadType() throws Exception {
		createAssistanceRoutine();
		var file = exportFile(false, List.of(routine));
		assertThat(file.get("version").intValue()).isEqualTo(1);
		assertThat(file.toString()).doesNotContain("loadSemantics");
		for (var weight : file.at("/routines/0/weightPlacements")) {
			assertThat(weight.get("loadType").asString()).isEqualTo("STACK");
		}
		var result = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
		var importedId = UUID.fromString(result.at("/routineIds/0").asString());
		assertThat(exportFile(false, List.of(importedId))).isEqualTo(file);
		var imported = node(browser.get("/api/v1/routines/" + importedId));
		assertThat(imported.at("/weightPlacements/0/approvedWeightKg").asString()).isEqualTo("0");
		assertThat(imported.at("/weightPlacements/1/approvedWeightKg").asString()).isEqualTo("53.125");
		assertThat(imported.at("/weightPlacements/0/loadSemantics").asString()).isEqualTo("ASSISTANCE");
		var invalid = file.deepCopy();
		((ObjectNode) invalid.at("/routines/0/weightPlacements/0")).put("loadType", "PLATE");
		error(importFile(browser, csrf, invalid, UUID.randomUUID(), "0"), 400, "INVALID_REQUEST");
	}

	private void createAssistanceRoutine() throws Exception {
		var standard = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO standard_exercise(id,name,load_semantics,muscle_targets_reviewed,splits_reviewed,
				ppl_split,front_back_split,reviewed_region_code)
				SELECT ?, 'assist fixture','ASSISTANCE',true,true,ppl_split,front_back_split,reviewed_region_code
				FROM standard_exercise WHERE id=?
				""", standard, exercise);
		jdbc.update("""
				INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order)
				SELECT ?,muscle_id,role,primary_order FROM exercise_muscle WHERE standard_exercise_id=?
				""", standard, exercise);
		var zero = newWeight(first, "0");
		var positive = newWeight(second, "53.125");
		for (var placement : List.of(zero, positive)) {
			placement.put("standardExerciseId", standard);
			placement.put("loadType", "STACK");
		}
		var request = createBody();
		request.put("weightPlacements", List.of(zero, positive));
		node(browser.send("POST", "/api/v1/routines", json(request), csrf));
	}

	@Test void routineFileVerifiesSameOwnerAndPreservesExistingAndDeletedMemoRows() throws Exception {
		UUID secondCombination = CatalogFixtures.manufacturer(jdbc);
		var weight = newWeight(second, "30");
		weight.put("manufacturerId", secondCombination);
		weight.put("loadType", "STACK");
		var create = createBody();
		create.put("weightPlacements", List.of(newWeight(first, "60"), weight));
		node(browser.send("POST", "/api/v1/routines", json(create), csrf));
		UUID otherRoutine = simpleFileRoutine();
		saveFileMemo(null, null, "공유 메모 🏋️");
		saveFileMemo(secondCombination, "STACK", "삭제 전 메모");
		var file = exportFile(true, List.of(routine, otherRoutine));
		assertThat(file.get("equipmentMemos")).hasSize(2);
		assertThat(file.get("memoProof").asString()).matches("[A-Za-z0-9_-]{43}");
		assertThat(file.toString()).doesNotContain(owner.id().toString(), email);
		saveFileMemo(null, null, "현재 값");
		saveFileMemo(secondCombination, "STACK", null);
		var before = fileMemos(owner.id());
		var result = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
		assertThat(result.get("memoStatus").asString()).isEqualTo("VERIFIED");
		assertThat(result.get("restoredMemoCount").intValue()).isZero();
		assertThat(result.get("preservedMemoCount").intValue()).isEqualTo(2);
		assertThat(fileMemos(owner.id())).isEqualTo(before);
		var withoutMemos = exportFile(false, List.of(routine));
		assertThat(withoutMemos.has("equipmentMemos")).isFalse();
		assertThat(node(importFile(browser, csrf, withoutMemos, UUID.randomUUID(), "0")).get("memoStatus").asString())
				.isEqualTo("NOT_INCLUDED");
		assertThat(fileMemos(owner.id())).isEqualTo(before);
		assertThat(exportFile(true, List.of(routine)).get("equipmentMemos")).hasSize(1);
	}

	@Test void routineFileRejectsForeignExportsAndSkipsCrossAccountAndAlteredMemoProofs() throws Exception {
		node(create());
		saveFileMemo(null, null, "개인 메모");
		var file = exportFile(true, List.of(routine));
		String anotherEmail = UUID.randomUUID() + "@example.test";
		Account other = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(anotherEmail), null);
		try (var another = new Browser()) {
			another.login(anotherEmail);
			String token = another.csrf();
			error(another.send("POST", "/api/v1/routines/export",
					json(Map.of("dataGeneration", "0", "routineIds", List.of(routine))), token), 404, "ROUTINE_NOT_FOUND");
			var result = node(importFile(another, token, file, UUID.randomUUID(), "0"));
			assertThat(result.get("memoStatus").asString()).isEqualTo("SKIPPED_UNVERIFIED");
			assertThat(fileMemos(other.id())).isEmpty();
			var newRoutine = node(another.get("/api/v1/routines/" + result.at("/routineIds/0").asString()));
			assertThat(newRoutine.get("userId").asString()).isEqualTo(other.id().toString());
		}
		jdbc.update("DELETE FROM exercise_combination_memos WHERE user_id=?", owner.id());
		var alteredProof = (ObjectNode) file.deepCopy();
		String signature = file.get("memoProof").asString();
		alteredProof.put("memoProof", (signature.startsWith("A") ? "B" : "A") + signature.substring(1));
		var alteredText = file.deepCopy();
		((ObjectNode) alteredText.at("/equipmentMemos/0")).put("text", "변조 값");
		var missingProof = (ObjectNode) file.deepCopy();
		missingProof.remove("memoProof");
		for (var unverified : List.of(alteredProof, alteredText, missingProof)) {
			assertThat(node(importFile(browser, csrf, unverified, UUID.randomUUID(), "0")).get("memoStatus").asString())
					.isEqualTo("SKIPPED_UNVERIFIED");
			assertThat(fileMemos(owner.id())).isEmpty();
		}
	}

	@Test void routineFileUsesAccountUuidAcrossGenerationChangeAndSameEmailNewAccount() throws Exception {
		node(create());
		saveFileMemo(null, null, "초기화 후 복원");
		var file = exportFile(true, List.of(routine));
		clearFileFixtureWorkoutData();
		jdbc.update("UPDATE users SET data_generation=1 WHERE id=?", owner.id());
		error(importFile(browser, csrf, file, UUID.randomUUID(), "0"), 409, "DATA_GENERATION_MISMATCH");
		var restored = node(importFile(browser, csrf, file, UUID.randomUUID(), "1"));
		assertThat(restored.get("memoStatus").asString()).isEqualTo("VERIFIED");
		assertThat(restored.get("restoredMemoCount").intValue()).isEqualTo(1);
		assertThat(jdbc.queryForMap("SELECT text, data_generation, version FROM exercise_combination_memos WHERE user_id=?", owner.id()))
				.containsEntry("text", "초기화 후 복원").containsEntry("data_generation", 1L).containsEntry("version", 1L);
		assertThat(node(browser.get("/api/v1/routines/" + restored.at("/routineIds/0").asString())).get("dataGeneration").asString())
				.isEqualTo("1");

		clearFileFixtureWorkoutData();

		jdbc.update("WITH removed AS (DELETE FROM auth_identities WHERE user_id=? RETURNING user_id) DELETE FROM users WHERE id IN(SELECT user_id FROM removed)", owner.id());
		jdbc.update("DELETE FROM email_otp_rate_limits");
		var replacement = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email), null);
		assertThat(replacement.id()).isNotEqualTo(owner.id());
		EmailOtpFixtures.CLOCK.advance(Duration.ofMinutes(5));
		try (var renewed = new Browser()) {
			renewed.login(email);
			var renewedResult = node(importFile(renewed, renewed.csrf(), file, UUID.randomUUID(), "0"));
			assertThat(renewedResult.get("memoStatus").asString()).isEqualTo("SKIPPED_UNVERIFIED");
			assertThat(fileMemos(replacement.id())).isEmpty();
		}
	}

	@Test void routineFileRollsBackWholeBatchForInvalidPlansReferencesAndMemoKeys() throws Exception {
		node(create());
		saveFileMemo(null, null, "서버 값");
		UUID invalidExercise = CatalogFixtures.reviewedExercise(jdbc);
		var secondInput = newWeight(UUID.randomUUID(), "25");
		secondInput.put("standardExerciseId", invalidExercise);
		UUID manufacturer = CatalogFixtures.manufacturer(jdbc);
		secondInput.put("manufacturerId", manufacturer);
		UUID otherRoutine = UUID.randomUUID();
		node(browser.send("POST", "/api/v1/routines", json(Map.of("id", otherRoutine, "dataGeneration", "0", "name", "두 번째 루틴",
				"weightPlacements", List.of(secondInput), "cardioPlacements", List.of(cardio(UUID.randomUUID(), null)))), csrf));
		var file = exportFile(true, List.of(routine, otherRoutine));
		var before = snapshot();
		var beforeMemos = fileMemos(owner.id());
		var requestId = UUID.randomUUID();

		jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?", invalidExercise);
		error(importFile(browser, csrf, file, requestId, "0"), 404, "EXERCISE_NOT_FOUND");
		assertThat(snapshot()).isEqualTo(before);
		assertThat(fileMemos(owner.id())).isEqualTo(beforeMemos);
		jdbc.update("UPDATE standard_exercise SET is_active=true WHERE id=?", invalidExercise);
		jdbc.update("UPDATE manufacturer SET is_active=false WHERE id=?", manufacturer);
		error(importFile(browser, csrf, file, requestId, "0"), 400, "INVALID_REQUEST");
		assertThat(snapshot()).isEqualTo(before);
		jdbc.update("UPDATE manufacturer SET is_active=true WHERE id=?", manufacturer);
		jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?", cardioStandard);
		error(importFile(browser, csrf, file, requestId, "0"), 400, "INVALID_REQUEST");
		assertThat(snapshot()).isEqualTo(before);
		jdbc.update("UPDATE standard_exercise SET is_active=true WHERE id=?", cardioStandard);
		var precision = file.deepCopy();
		((ObjectNode) precision.at("/routines/1/weightPlacements/0")).put("startingWeightKg", "12.0000001");
		var badSetCount = file.deepCopy();
		((ObjectNode) badSetCount.at("/routines/1/weightPlacements/0")).put("setCount", 0);
		var badRepRange = file.deepCopy();
		((ObjectNode) badRepRange.at("/routines/1/weightPlacements/0")).put("minReps", 11);
		var badCardio = file.deepCopy();
		((ObjectNode) badCardio.at("/routines/1/cardioPlacements/0/plan")).put("targetSeconds", 0);
		var badName = file.deepCopy();
		((ObjectNode) badName.at("/routines/1")).put("name", " ");
		var badTag = file.deepCopy();
		((ObjectNode) badTag.at("/routines/1")).put("tag", "CUSTOM");
		var duplicateMemo = file.deepCopy();
		((tools.jackson.databind.node.ArrayNode) duplicateMemo.get("equipmentMemos")).add(duplicateMemo.at("/equipmentMemos/0"));
		var unrelatedMemo = file.deepCopy();
		((ObjectNode) unrelatedMemo.at("/equipmentMemos/0")).put("standardExerciseId", UUID.randomUUID().toString());
		for (var invalid : List.of(precision, badSetCount, badRepRange, badCardio, badName, badTag, duplicateMemo, unrelatedMemo)) {
			error(importFile(browser, csrf, invalid, requestId, "0"), 400, "INVALID_REQUEST");
			assertThat(snapshot()).isEqualTo(before);
			assertThat(fileMemos(owner.id())).isEqualTo(beforeMemos);
		}
		jdbc.update("DELETE FROM exercise_combination_memos WHERE user_id=?", owner.id());
		WorkoutReadFixtures.observer = event -> {
			if (event.before() && event.sql().startsWith("UPDATE routines SET import_request_id=")) {
				throw new org.springframework.dao.DataAccessResourceFailureException("fixture: import result write interrupted");
			}
		};
		try {
			error(importFile(browser, csrf, file, requestId, "0"), 503, "WORKOUT_DATA_UNAVAILABLE");
		} finally { WorkoutReadFixtures.observer = null; }
		assertThat(snapshot()).isEqualTo(before);
		assertThat(fileMemos(owner.id())).isEmpty();

		var result = node(importFile(browser, csrf, file, requestId, "0"));
		assertThat(result.get("routineIds")).hasSize(2);
		assertThat(result.get("restoredMemoCount").intValue()).isEqualTo(1);
		assertThat(fileMemos(owner.id()).getFirst()).contains("서버 값");
	}

	@Test void routineFileRetriesSameResponseAfterCommitAndAllowsExplicitRepeat() throws Exception {
		node(create());
		saveFileMemo(null, null, "내보낸 메모");
		var file = exportFile(true, List.of(routine));
		jdbc.update("DELETE FROM exercise_combination_memos WHERE user_id=?", owner.id());
		UUID request = UUID.randomUUID();
		var firstBody = json(Map.of("dataGeneration", "0", "requestId", request, "file", file));
		assertThat(browser.sendDiscardingBody("/api/v1/routines/import", firstBody, csrf)).isEqualTo(201);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var firstAttempt = executor.submit(() -> importFile(browser, csrf, file, request, "0"));
			var retry = executor.submit(() -> importFile(browser, csrf, file, request, "0"));
			var result = node(retry.get(15, TimeUnit.SECONDS));
			assertThat(node(firstAttempt.get(15, TimeUnit.SECONDS))).isEqualTo(result);
			assertThat(result.get("restoredMemoCount").intValue()).isEqualTo(1);
			String firstImport = result.at("/routineIds/0").asString();
			assertThat(browser.send("DELETE", "/api/v1/routines/" + firstImport,
					json(Map.of("dataGeneration", "0", "expectedVersion", "0")), csrf).statusCode()).isEqualTo(204);
			saveFileMemo(null, null, "나중에 수정");
			assertThat(node(importFile(browser, csrf, file, request, "0"))).isEqualTo(result);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id=?", Integer.class, owner.id())).isEqualTo(2);
			var changed = file.deepCopy();
			((ObjectNode) changed.at("/routines/0")).put("name", "다른 요청");
			error(importFile(browser, csrf, changed, request, "0"), 409, "ROUTINE_IMPORT_REQUEST_CONFLICT");
			var intentionalRepeat = node(importFile(browser, csrf, file, UUID.randomUUID(), "0"));
			assertThat(intentionalRepeat.at("/routineIds/0").asString()).isNotEqualTo(firstImport);
			assertThat(intentionalRepeat.get("preservedMemoCount").intValue()).isEqualTo(1);
			assertThat(fileMemos(owner.id()).getFirst()).contains("나중에 수정");
		}
	}

	@Test void routineFileExportSeesRoutineAndMemoInOneSnapshotAndImportWaitsForMemoWriter() throws Exception {
		node(create());
		saveFileMemo(null, null, "내보낼 메모");
		var observed = new AtomicBoolean();
		var independent = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
		var independentTx = new org.springframework.transaction.support.TransactionTemplate(
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(independent.getDataSource()));
		WorkoutReadFixtures.observer = event -> {
			if (!event.before() && event.sql().equals("SELECT data_generation FROM users WHERE id=?") && observed.compareAndSet(false, true)) {
				independentTx.executeWithoutResult(status -> {
					independent.update("UPDATE routines SET name='new snapshot' WHERE id=?", routine);
					independent.update("UPDATE exercise_combination_memos SET text='new snapshot' WHERE user_id=?", owner.id());
				});
			}
		};
		JsonNode file;
		try { file = exportFile(true, List.of(routine)); } finally { WorkoutReadFixtures.observer = null; }
		assertThat(observed).isTrue();
		assertThat(file.at("/routines/0/name").asString()).isEqualTo("  同名 루틴 Ω  ");
		assertThat(file.at("/equipmentMemos/0/text").asString()).isEqualTo("내보낼 메모");
		assertThat(exportFile(true, List.of(routine)).at("/equipmentMemos/0/text").asString()).isEqualTo("new snapshot");

		jdbc.update("DELETE FROM exercise_combination_memos WHERE user_id=?", owner.id());
		var stored = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		WorkoutReadFixtures.observer = event -> {
			if (!event.before() && event.sql().stripLeading().startsWith("UPDATE exercise_combination_memos")) {
				stored.countDown();
				try {
					if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("memo release timeout");
				} catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
			}
		};
		try (var executor = Executors.newFixedThreadPool(2)) {
			var save = executor.submit(() -> saveFileMemo(null, null, "동시 서버 메모"));
			Future<HttpResponse<String>> importing;
			try {
				assertThat(stored.await(8, TimeUnit.SECONDS)).isTrue();
				importing = executor.submit(() -> importFile(browser, csrf, file, UUID.randomUUID(), "0"));
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
				boolean waiting;
				do {
					waiting = independent.queryForObject("""
							SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE wait_event_type='Lock'
							AND query LIKE 'SELECT data_generation FROM users WHERE id=% FOR UPDATE')
							""", Boolean.class);
					if (!waiting) Thread.sleep(20);
				} while (!waiting && System.nanoTime() < deadline);
				assertThat(waiting).isTrue();
			} finally { release.countDown(); }
			assertThat(save.get(10, TimeUnit.SECONDS).get("text").asString()).isEqualTo("동시 서버 메모");
			var result = node(importing.get(10, TimeUnit.SECONDS));
			assertThat(result.get("preservedMemoCount").intValue()).isEqualTo(1);
			assertThat(fileMemos(owner.id()).getFirst()).contains("동시 서버 메모");
		} finally { release.countDown(); WorkoutReadFixtures.observer = null; }
	}

	@Test void routineFileEnforcesProtocolAndSizeWithoutRoutineCountCap() throws Exception {
		node(create());
		var file = exportFile(false, List.of(routine));
		try (var anonymous = new Browser()) {
			for (String endpoint : List.of("export", "import")) {
				error(anonymous.send("POST", "/api/v1/routines/" + endpoint, "{}", null), 401, "AUTHENTICATION_REQUIRED");
				error(browser.send("POST", "/api/v1/routines/" + endpoint, "{}", null), 403, "CSRF_INVALID");
			}
		}
		String exportPath = "/api/v1/routines/export";
		String importPath = "/api/v1/routines/import";
		error(browser.send("POST", exportPath, json(Map.of("dataGeneration", "0", "routineIds", List.of())), csrf), 400, "INVALID_REQUEST");
		error(browser.send("POST", exportPath, json(Map.of("dataGeneration", "0", "routineIds", List.of(routine, routine))), csrf), 400, "INVALID_REQUEST");
		error(browser.send("POST", exportPath, json(Map.of("dataGeneration", "1", "routineIds", List.of(routine))), csrf), 409, "DATA_GENERATION_MISMATCH");
		error(browser.send("POST", exportPath + "?ignored=1", "{}", csrf), 400, "INVALID_REQUEST");
		error(browser.send("POST", importPath, "{\"requestId\":null,\"requestId\":null}", csrf), 400, "INVALID_REQUEST");
		error(browser.send("POST", importPath, "{} {}", csrf), 400, "INVALID_REQUEST");
		error(browser.send("POST", importPath, " ".repeat(6_000_001), csrf), 413, "ROUTINE_FILE_TOO_LARGE");
		var unsupported = (ObjectNode) file.deepCopy();
		unsupported.put("version", 2);
		error(importFile(browser, csrf, unsupported, UUID.randomUUID(), "0"), 400, "UNSUPPORTED_ROUTINE_FILE");
		var empty = (ObjectNode) file.deepCopy();
		empty.putArray("routines");
		error(importFile(browser, csrf, empty, UUID.randomUUID(), "0"), 400, "INVALID_REQUEST");
		var many = JSON.createObjectNode().put("format", "overload-routines").put("version", 1);
		var entries = many.putArray("routines");
		var entry = JSON.createObjectNode().put("name", "많은 루틴");
		entry.putArray("weightPlacements").add(file.at("/routines/0/weightPlacements/0"));
		entry.putArray("cardioPlacements");
		for (int i = 0; i < 51; i++) entries.add(entry);
		assertThat(node(importFile(browser, csrf, many, UUID.randomUUID(), "0")).get("routineIds")).hasSize(51);
	}

	private UUID simpleFileRoutine() throws Exception {
		UUID id = UUID.randomUUID();
		node(browser.send("POST", "/api/v1/routines", json(Map.of("id", id, "dataGeneration", "0",
				"name", "  同名 루틴 Ω  ", "weightPlacements", List.of(newWeight(UUID.randomUUID(), "47.125")),
				"cardioPlacements", List.of())), csrf));
		return id;
	}

	private JsonNode exportFile(boolean includeMemos, List<UUID> ids) throws Exception {
		var body = new LinkedHashMap<String, Object>(Map.of("routineIds", ids, "dataGeneration", "0"));
		if (includeMemos) body.put("includeEquipmentMemos", true);
		var response = browser.send("POST", "/api/v1/routines/export", json(body), csrf);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Disposition")).hasValue("attachment; filename=\"overload-routines.json\"");
		assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
		return node(response);
	}

	private static HttpResponse<String> importFile(Browser target, String token, JsonNode file, UUID requestId,
			String generation) throws Exception {
		return target.send("POST", "/api/v1/routines/import", json(Map.of("dataGeneration", generation, "requestId", requestId, "file", file)), token);
	}

	private JsonNode saveFileMemo(UUID manufacturer, String loadType, String text) throws Exception {
		var path = "/api/v1/exercise-combination-memos/" + exercise;
		if (manufacturer != null) path += "?manufacturerId=" + manufacturer + "&loadType=" + loadType;
		var body = new HashMap<String, Object>(Map.of("dataGeneration", "0", "writerId", UUID.randomUUID(), "writerRevision", "1"));
		body.put("text", text);
		return node(browser.send("PUT", path, json(body), csrf));
	}

	private static List<String> fileMemos(UUID user) {
		return jdbc.queryForList("SELECT to_jsonb(m)::text FROM exercise_combination_memos m WHERE user_id=? ORDER BY id", String.class, user);
	}

	private Map<String, List<String>> fileProtectedFacts() {
		var result = new LinkedHashMap<String, List<String>>();
		for (String table : List.of("weekly_schedule_presets", "weekly_schedule_state", "weekly_schedule_versions",
				"workout_sessions", "progress_change_events", "workout_assessment_benchmarks",
				"user_workout_settings", "deload_periods")) {
			result.put(table, jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t WHERE user_id=? ORDER BY 1",
					String.class, owner.id()));
		}
		for (String table : List.of("session_exercises", "performed_sets", "cardio_results")) {
			result.put(table, jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table
					+ " t JOIN workout_sessions w ON w.id=t.session_id WHERE w.user_id=? ORDER BY 1",
					String.class, owner.id()));
		}
		return result;
	}

	private void clearFileFixtureWorkoutData() {
		WeeklyPresetFixtures.clear(jdbc, owner.id());
		for (String table : List.of("exercise_combination_memos", "routine_plan_history", "routine_weight_placements",
				"routine_cardio_placements", "routines", "deload_analysis_versions", "user_workout_settings")) {
			jdbc.update("DELETE FROM " + table + " WHERE user_id=?", owner.id());
		}
	}

	Map<String, Object> createBody() { return new LinkedHashMap<>(Map.of("id", routine, "dataGeneration", "0", "name", "  同名 루틴 Ω  ", "weightPlacements", List.of(newWeight(first, "60"), newWeight(second, "0")), "cardioPlacements", List.of(cardio(cardio, null), cardio(otherCardio, null)))); }
	Map<String, Object> updateBody(long version) { return new LinkedHashMap<>(Map.of("dataGeneration", "0", "expectedVersion", Long.toString(version), "name", "  同名 루틴 Ω  ", "weightPlacements", List.of(weight(first, "EXISTING", 3), weight(second, "EXISTING", 3)), "cardioPlacements", List.of(cardio(cardio, "EXISTING"), cardio(otherCardio, "EXISTING")), "weightApprovals", List.of())); }
	Map<String, Object> updateBodyWithCount(long version, int count) { var value = updateBody(version); value.put("weightPlacements", List.of(weight(first, "EXISTING", count), weight(second, "EXISTING", 3))); return value; }
	Map<String, Object> newWeight(UUID id, String initial) { return equipment(new LinkedHashMap<>(Map.of("id", id, "standardExerciseId", exercise, "setCount", 3, "minReps", 6, "maxReps", 10, "initialWeightKg", initial))); }
	static Map<String, Object> weight(UUID id, String mode, int count) { return equipment(new LinkedHashMap<>(Map.of("mode", mode, "id", id, "setCount", count, "minReps", 6, "maxReps", 10))); }
	static Map<String,Object> equipment(Map<String,Object> value) { value.put("manufacturerId", null); value.put("loadType", null); return value; }
	private UUID cardioStandard;
	Map<String, Object> cardio(UUID id, String mode) {
		var plan = new LinkedHashMap<String, Object>(); plan.put("kind", "TREADMILL"); plan.put("name", "러닝머신"); plan.put("targetSeconds", 600);
		plan.put("standardExerciseId", cardioStandard); plan.put("activityId", CatalogFixtures.TREADMILL);
		plan.put("targetDistanceKm", "0.001"); plan.put("intensity", Map.of("mode", "SPEED", "value", "6.5")); plan.put("inclinePercent", "0"); plan.put("resistance", null);
		var result = new LinkedHashMap<String, Object>(); result.put("id", id); result.put("plan", plan); if (mode != null) result.put("mode", mode); return result;
	}
	static Map<String, Object> approval(UUID id, String weight) { return Map.of("placementId", id, "nextApprovedWeightKg", weight, "occurredAt", "2026-10-31T10:00:00.123Z"); }
	String path() { return "/api/v1/routines/" + routine; }
	HttpResponse<String> create() throws Exception { return browser.send("POST", "/api/v1/routines", json(createBody()), csrf); }
	HttpResponse<String> put(Map<String, Object> body) throws Exception { return browser.send("PUT", path(), json(body), csrf); }
	static String json(Object value) { return JSON.writeValueAsString(value); }
	static JsonNode node(HttpResponse<String> response) { headers(response); assertThat(response.statusCode()).isIn(200, 201); return JSON.readTree(response.body()); }
	static void headers(HttpResponse<String> response) { WorkoutReadIntegrationTests.headers(response); }
	static void error(HttpResponse<String> response, int status, String code) { assertThat(response.statusCode()).isEqualTo(status); headers(response); assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(json(Map.of("code", code)))); }
	Map<String, Object> weightRow(UUID id) { return jdbc.queryForMap("SELECT * FROM routine_weight_placements WHERE id=?", id); }
	List<String> events() { return jdbc.queryForList("SELECT to_jsonb(e)::text FROM progress_change_events e WHERE routine_id=? ORDER BY id", String.class, routine); }
	Map<String, List<String>> snapshot() {
		var result = new LinkedHashMap<String, List<String>>();
		result.put("routine_plan_history", jdbc.queryForList("SELECT to_jsonb(h)::text FROM routine_plan_history h WHERE user_id=? ORDER BY routine_id,routine_version", String.class, owner.id()));
		for (String table : List.of("routines", "routine_weight_placements", "routine_cardio_placements", "progress_change_events")) result.put(table, jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t WHERE user_id=? ORDER BY id", String.class, owner.id()));
		return result;
	}
	static boolean domainDml(String sql) { String value = sql.toLowerCase(Locale.ROOT); return (value.startsWith("update") || value.startsWith("insert") || value.startsWith("delete")) && (value.contains("routines") || value.contains("routine_weight_placements") || value.contains("routine_cardio_placements") || value.contains("progress_change_events")); }

	static final class Browser implements AutoCloseable {
		final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(5)).build();
		void login(String email) throws Exception {
			login(email, UUID.randomUUID());
		}
		void login(String email, UUID device) throws Exception {
			String token = csrf(); var issued = send("POST", "/api/v1/auth/email-otp/request", json(com.overload.testfixture.EmailOtpFixtures.signupRequest(email)), token);
			assertThat(issued.statusCode()).isEqualTo(202);
			var message = app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
			assertThat(send("POST", "/api/v1/auth/email-otp/verify", json(Map.of("email", email, "challengeId", message.issuanceId(), "code", message.code(), "deviceId", device)), token).statusCode()).isEqualTo(204);
		}
		String csrf() throws Exception { return JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString(); }
		HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null); }
		int sendDiscardingBody(String path, String body, String token) throws Exception {
			return client.send(request("POST", path, body, token), HttpResponse.BodyHandlers.discarding()).statusCode();
		}
		HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
			return client.send(request(method, path, body, token), HttpResponse.BodyHandlers.ofString());
		}
		private HttpRequest request(String method, String path, String body, String token) {
			var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + ((WebServerApplicationContext) app).getWebServer().getPort() + path)).timeout(Duration.ofSeconds(20));
			if (token != null) request.header("X-CSRF-TOKEN", token); if (body != null) request.header("Content-Type", "application/json");
			return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
		}
		@Override public void close() { client.close(); }
	}
}
