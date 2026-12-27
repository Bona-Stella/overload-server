package com.overload.overload_server.statistics;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.routine.WeeklyScheduleRotation;
import com.overload.overload_server.workoutsession.*;
import com.overload.testfixture.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@Tag("postgres") @Testcontainers
class StatisticsIntegrationTests {
    static final JsonMapper JSON=JsonMapper.builder().build();
    static final String WEEKLY_PLAN = "/api/v1/statistics/weekly-muscle-plan";
    static final String SCHEDULE = "/api/v1/weekly-schedule";
    static final String PATH="/api/v1/statistics/overview?fromDate=2026-10-26&toDateExclusive=2026-11-02";
    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_statistics_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    static ConfigurableApplicationContext app; static JdbcTemplate jdbc;
    Browser browser; UUID owner;
    record Seed(UUID session, List<UUID> sets) { }
    @BeforeAll static void start() {
        assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432,5433);
        assertThat(POSTGRES.getDatabaseName()).isEqualTo("overload_statistics_test");
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,WorkoutReadFixtures.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                        "--spring.datasource.url="+POSTGRES.getJdbcUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
                        "--server.address=127.0.0.1","--server.port=0","--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false",
                        "--GOOGLE_OIDC_ENABLED=false","--GOOGLE_REAUTH_ENABLED=false","--overload.workout.review.enabled=false","--spring.session.jdbc.cleanup-cron=-","--logging.level.root=WARN","--spring.main.banner-mode=off");
        jdbc=app.getBean(JdbcTemplate.class);
    }
    @BeforeEach void login() throws Exception {
        WorkoutReadFixtures.observer=null;EmailOtpFixtures.CLOCK.reset();
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),Instant.parse("2026-10-26T00:00:00Z")));
        app.getBean(EmailOtpFixtures.FakeSender.class).reset();jdbc.update("DELETE FROM email_otp_rate_limits");
        browser=new Browser();browser.login();owner=UUID.fromString(JSON.readTree(browser.send("GET","/__otp_test__/me",null,null).body()).get("id").asString());
    }
    @AfterEach void close() { WorkoutReadFixtures.observer=null;if(browser!=null)browser.close(); }
    @AfterAll static void stop() { if(app!=null)app.close(); }

    Seed seed(UUID user,String status,boolean deleted,String start,String date) {
        return seed(user, status, deleted, start, date, null, null);
    }

    Seed seed(UUID user,String status,boolean deleted,String start,String date, UUID periodId, UUID planId) {
        return seed(user, status, deleted, start, date, periodId, planId, null);
    }

    Seed seed(UUID user,String status,boolean deleted,String start,String date, UUID periodId, UUID planId, String load) {
        return seed(user, status, deleted, start, date, periodId, planId, load, false);
    }

    Seed seed(UUID user,String status,boolean deleted,String start,String date, UUID periodId, UUID planId, String load, boolean assisted) {
        return seed(user, status, deleted, start, date, periodId, planId, load, assisted, UUID.randomUUID());
    }

    Seed seed(UUID user, String status, boolean deleted, String start, String date, UUID periodId, UUID planId,
              String load, boolean assisted, UUID standard) {
        UUID routine=UUID.randomUUID(),session=UUID.randomUUID(),item=UUID.randomUUID();
        jdbc.update("INSERT INTO standard_exercise(id,name,is_active,load_semantics) VALUES (?,'historical standard',false,?)",standard,
                assisted ? "ASSISTANCE" : "RESISTANCE");
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'routine',now(),now())",routine,user);
        var initial=new InitialPlan(2,routine,"original routine","0",List.of(new InitialPlan.Weight(item,UUID.randomUUID(),standard,"historical standard",null,null,3,6,10,"80","80")),List.of());
        var applied=new WorkoutSnapshotData.Plan(2,List.of(new WorkoutSnapshotData.WeightPlan(item,1,6,10,null,null)),List.of());
        jdbc.update("""
                INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,
                initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at,deload_period_id,deload_plan_id)
                VALUES (?,?,0,?,?::timestamptz,?::date,'Asia/Seoul',?,?,?::jsonb,?::jsonb,now(),now(),now(),?,?)
                """,session,user,periodId == null ? routine : null,start,date,UUID.randomUUID(),UUID.randomUUID(),
                JSON.writeValueAsString(initial),JSON.writeValueAsString(applied),periodId,planId);
        jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id) VALUES (?,?,?,0,'WEIGHT',?)",item,session,user,standard);
        var ids=new ArrayList<UUID>();
        for(int n=1;n<=3;n++) {
            UUID id=UUID.randomUUID();ids.add(id);
            jdbc.update("""
                    INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,context_kind,approval_state_at_recording,load_type,bodyweight_load)
                    VALUES (?,?,?,?,?,?,'2026-11-01T16:00:00Z','TODAY_ONLY','TODAY_ONLY',?,?::jsonb)
                    """,id,session,item,n,n==3?70:80,n==2?8:10,"PLATE".equals(load)&&n>1?null:load,
                    "BODYWEIGHT".equals(load)?JSON.writeValueAsString(Map.of("additionalWeightKg", "0")):null);
        }
        int primaryOrder = 0;
        for(String name:List.of("quads","glutes","secondary")) {
            UUID muscle=UUID.randomUUID();jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'LEGS',?)",muscle,name);
            boolean secondary = name.equals("secondary");
            jdbc.update("INSERT INTO exercise_muscle VALUES (?,?,?,?)", standard, muscle,
                    secondary ? "SECONDARY" : "PRIMARY", secondary ? null : ++primaryOrder);
        }
        if(status.equals("FINISHED")) jdbc.update("UPDATE workout_sessions SET status='FINISHED',ended_at='2026-11-01T16:30:00Z',closed_at=now(),completion_assessment_snapshot='{\"schemaVersion\":2}' WHERE id=?",session);
        else if(status.equals("AUTO_CLOSED")) jdbc.update("UPDATE workout_sessions SET status='AUTO_CLOSED',closed_at=now() WHERE id=?",session);
        if(deleted)jdbc.update("UPDATE workout_sessions SET deleted_at=now() WHERE id=?",session);
        return new Seed(session,ids);
    }

    @Test void overviewDistinguishesAccountHistoryFromCompletedSessionsInTheSelectedRangeAndMode() throws Exception {
        String general = PATH + "&sessionScope=GENERAL";
        String deload = PATH + "&sessionScope=DELOAD";
        seed(owner, "AUTO_CLOSED", true, "2026-11-01T14:30:00Z", "2026-11-01");
        var active = seed(owner, "ACTIVE", false, "2026-11-01T14:30:00Z", "2026-11-01");
        var empty = success(browser.get(general));
        assertThat(empty.get("hasCompletedWorkout").asBoolean()).isFalse();
        assertThat(empty.get("completedSessions").asInt()).isZero();
        assertThat(empty.get("noPlannedWorkouts").asBoolean()).isTrue();
        jdbc.update("UPDATE workout_sessions SET status='AUTO_CLOSED', closed_at=now(), deleted_at=now() WHERE id=?", active.session());

        seed(owner, "FINISHED", false, "2026-10-24T14:30:00Z", "2026-10-24");
        var pastOnly = success(browser.get(general));
        assertThat(pastOnly.get("hasCompletedWorkout").asBoolean()).isTrue();
        assertThat(pastOnly.get("completedSessions").asInt()).isZero();

        seed(owner, "AUTO_CLOSED", false, "2026-11-01T12:30:00Z", "2026-11-01");
        seed(owner, "FINISHED", false, "2026-11-01T13:30:00Z", "2026-11-01");
        var free = success(browser.get(general));
        assertThat(free.get("noPlannedWorkouts").asBoolean()).isTrue();
        assertThat(free.get("completedSessions").asInt()).isEqualTo(2);
        assertThat(free.get("statistics").get("summary").get("completedSets").asString()).isEqualTo("6");
        var otherMode = success(browser.get(deload));
        assertThat(otherMode.get("hasCompletedWorkout").asBoolean()).isTrue();
        assertThat(otherMode.get("completedSessions").asInt()).isZero();
    }

    @Test void assistanceContributesZeroWithoutLosingRepsMusclesOrMixedVolume() throws Exception {
        var assisted = seed(owner, "AUTO_CLOSED", false, "2026-11-01T14:30:00Z", "2026-11-01", null, null, "STACK", true);
        jdbc.update("UPDATE performed_sets SET weight=0 WHERE id=?", assisted.sets().getFirst());
        var overviewPath = "/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-02";
        var trendPath = "/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-02&dimension=";
        var pure = success(browser.get(overviewPath)).at("/statistics/summary");
        assertThat(pure.get("volumeLoadKg").asString()).isEqualTo("0");
        assertThat(pure.get("completedSets").asString()).isEqualTo("3");
        assertThat(pure.get("reps").asString()).isEqualTo("28");
        assertThat(pure.get("setsWithoutVolume").asString()).isEqualTo("0");
        assertThat(success(browser.get(trendPath+"ALL")).at("/days/0/volumeKg").asString()).isEqualTo("0");
        seed(owner, "AUTO_CLOSED", false, "2026-11-01T14:30:00Z", "2026-11-01");
        var mixed = success(browser.get(overviewPath)).at("/statistics/summary");
        assertThat(mixed.get("volumeLoadKg").asString()).isEqualTo("2140");
        assertThat(mixed.get("completedSets").asString()).isEqualTo("6");
        assertThat(success(browser.get(trendPath+"ALL")).at("/totals/volumeKg").asString()).isEqualTo("2140");
        assertThat(success(browser.get(trendPath+"EXERCISE&target="+standard(assisted))).at("/totals/volumeKg").asString()).isEqualTo("0");
    }

    @Test void activityCandidatesUsePerformedFactsAndBoundOrderBeforePaging() throws Exception {
        var recent = seed(owner, "AUTO_CLOSED", false, "2026-11-01T14:30:00Z", "2026-11-01");
        var older = seed(owner, "FINISHED", false, "2026-10-30T14:30:00Z", "2026-10-30", null, null, "PLATE");
        var planned = seed(owner, "FINISHED", false, "2026-11-01T14:30:00Z", "2026-11-01");
        jdbc.update("UPDATE performed_sets SET deleted_at=now() WHERE session_id=?", planned.session());
        var standard = standard(older);
        jdbc.update("UPDATE standard_exercise SET name='Archived press', splits_reviewed=true, reviewed_region_code='CHEST' WHERE id=?", standard);
        jdbc.update("INSERT INTO exercise_alias VALUES (?,'Rare alias','rare alias')", standard);
        String path="/api/v1/statistics/performed-exercises?";
        var first=success(browser.get(path+"kind=WEIGHT&limit=1"));
        assertThat(first.get("items").size()).isOne();
        assertThat(first.get("nextCursor").isString()).isTrue();
        String cursor=first.get("nextCursor").asString();
        var next=success(browser.get(path+"kind=WEIGHT&limit=1&cursor="+cursor));
        assertThat(next.get("items").size()).isOne();
        assertThat(next.at("/items/0/key").asString()).isNotEqualTo(first.at("/items/0/key").asString());
        assertThat(next.get("nextCursor").isNull()).isTrue();
        assertThat(browser.get(path+"kind=ALL&cursor="+cursor).statusCode()).isEqualTo(400);
        try (var other = new Browser()) {
            other.login();
            assertThat(other.get(path+"kind=WEIGHT&cursor="+cursor).statusCode()).isEqualTo(400);
            assertThat(success(other.get(path+"kind=WEIGHT")).get("items").isEmpty()).isTrue();
        }
        var aliases=success(browser.get(path+"kind=WEIGHT&limit=1&q=rare+alias&regionCode=CHEST"));
        assertThat(aliases.at("/items/0/standardExerciseId").asString()).isEqualTo(standard.toString());
        assertThat(aliases.at("/items/0/aliases/0").asString()).isEqualTo("Rare alias");
        assertThat(aliases.at("/items/0/lastPerformedAt").asString()).isEqualTo("2026-11-01T16:00:00Z");
        var combos=success(browser.get(path+"kind=WEIGHT&groupBy=COMBINATION&q=rare+alias"));
        assertThat(combos.get("items").size()).isEqualTo(2);
        assertThat(combos.get("items").valueStream().map(item->item.get("loadType").asString()).toList()).contains("PLATE");
        assertThat(combos.at("/items/0/key")).isNotEqualTo(combos.at("/items/1/key"));
        var period=success(browser.get(path+"kind=WEIGHT&fromDate=2026-11-01&toDateExclusive=2026-11-02"));
        assertThat(period.get("items").size()).isOne();
        assertThat(period.at("/items/0/standardExerciseId").asString()).isEqualTo(standard(recent).toString());
        assertThat(browser.get(path+"fromDate=2026-11-01").statusCode()).isEqualTo(400);
        jdbc.update("DELETE FROM performed_sets WHERE session_id IN (SELECT id FROM workout_sessions WHERE user_id=?)",owner);
        for (String table : List.of("deload_weekly_assessments","deload_analysis_versions","daily_training_assessments",
                "workout_calendar_control","session_exercises","workout_sessions","routines","user_workout_settings")) {
            jdbc.update("DELETE FROM "+table+" WHERE user_id=?",owner);
        }
        WeeklyPresetFixtures.clear(jdbc, owner);
        jdbc.update("UPDATE users SET data_generation=1 WHERE id=?",owner);
        assertThat(browser.get(path+"kind=WEIGHT&cursor="+cursor).statusCode()).isEqualTo(400);
        assertThat(success(browser.get(path+"kind=WEIGHT")).get("items")).isEmpty();
    }

    @Test void activityCardsRetainUnlinkedCardioByRecordedKindAndLabel() throws Exception {
        var session = seed(owner, "ACTIVE", false, "2026-11-01T14:30:00Z", "2026-11-01").session();
        var activities = new ArrayList<Map<String, Object>>();
        var activity = CatalogFixtures.OUTDOOR;
        for (int index = 0; index < 3; index++) {
            UUID exercise = UUID.randomUUID();
            activities.add(Map.of("sessionActivityId", exercise, "plan", Map.of(
                    "activityId", activity, "name", index < 2 ? "Archived route" : "Unperformed route",
                    "kind", index == 0 ? "OUTDOOR" : "OTHER")));
            jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind) VALUES (?,?,?,0,'CARDIO')",
                    exercise, session, owner);
            if (index < 2) jdbc.update("""
                    INSERT INTO cardio_results(id,session_id,session_activity_id,status,started_at,occurred_at,timer_ms,active_ms,corrected)
                    VALUES (?,?,?,'COMPLETED','2026-11-01T16:00:00Z','2026-11-01T16:10:00Z',600000,600000,false)
                    """, UUID.randomUUID(), session, exercise);
        }
        jdbc.update("UPDATE workout_sessions SET applied_plan_snapshot=jsonb_set(applied_plan_snapshot,'{cardioActivities}',?::jsonb) WHERE id=?",
                JSON.writeValueAsString(activities), session);
        jdbc.update("UPDATE workout_sessions SET status='AUTO_CLOSED',closed_at=now() WHERE id=?", session);
        String path = "/api/v1/statistics/performed-exercises?kind=CARDIO";
        var results = success(browser.get(path+"&q=archived+route"));
        assertThat(results.get("items").size()).isEqualTo(2);
        assertThat(results.at("/items/0/key")).isNotEqualTo(results.at("/items/1/key"));
        for (var item : results.get("items")) {
            assertThat(item.get("standardExerciseId").isNull()).isTrue();
            assertThat(item.get("cardioActivityId").asString()).isEqualTo(activity.toString());
        }
        assertThat(success(browser.get(path+"&q=unperformed")).get("items")).isEmpty();
    }

    @Test void activityTrendCountsPhysicalParticipationAndKeepsExplicitZeroDistinctFromNoFacts() throws Exception {
        var performed = seed(owner,"FINISHED",false,"2026-11-01T14:30:00Z","2026-11-01");
        var standard = standard(performed);
        jdbc.update("UPDATE standard_exercise SET splits_reviewed=true,reviewed_region_code='CHEST',front_back_split='FRONT',ppl_split='PULL' WHERE id=?", standard);
        UUID secondary=jdbc.queryForObject("SELECT muscle_id FROM exercise_muscle WHERE standard_exercise_id=? AND role='SECONDARY'",UUID.class,standard);
        var bodyweight = seed(owner,"AUTO_CLOSED",false,"2026-11-02T10:00:00Z","2026-11-02",null,null,"BODYWEIGHT");
        String path="/api/v1/statistics/trend?fromDate=2026-11-01&toDateExclusive=2026-11-04&dimension=";
        for (String filter:List.of("EXERCISE&target="+standard,"FRONT_BACK&target=FRONT","PPL&target=PULL","REGION&target=CHEST","MUSCLE&target="+secondary)) {
            var result=success(browser.get(path+filter));
            assertThat(result.at("/totals/completedSets").asString()).isEqualTo("3");
            assertThat(result.at("/totals/volumeKg").asString()).isEqualTo("2140");
            assertThat(result.at("/days/1/volumeKg").asString()).isEqualTo("0");
        }
        var all = success(browser.get(path+"ALL"));
        assertThat(all.at("/days/1/completedSets").asString()).isEqualTo("3");
        assertThat(all.at("/days/1/volumeKg").asString()).isEqualTo("0");
        assertThat(all.at("/totals/volumeKg").asString()).isEqualTo("2140");
        assertThat(all.at("/days/2/volumeKg").asString()).isEqualTo("0");
        var bodyweightPath = path + "EXERCISE&target=" + standard(bodyweight);
        assertThat(success(browser.get(bodyweightPath)).at("/totals/volumeKg").asString()).isEqualTo("0");
        jdbc.update("UPDATE performed_sets SET bodyweight_load='{\"additionalWeightKg\":\"5.000001\"}' WHERE id=?", bodyweight.sets().getFirst());
        assertThat(success(browser.get(bodyweightPath)).at("/totals/volumeKg").asString()).isEqualTo("50.00001");
        var overview = success(browser.get("/api/v1/statistics/overview?fromDate=2026-11-01&toDateExclusive=2026-11-04"));
        assertThat(overview.at("/statistics/summary/volumeLoadKg").asString()).isEqualTo("2190.00001");
        assertThat(success(browser.get(path+"ALL")).at("/totals/volumeKg").asString()).isEqualTo("2190.00001");
        var empty=success(browser.get(path+"REGION&target=ARMS"));
        assertThat(empty.get("days").size()).isEqualTo(3);
        assertThat(empty.at("/totals/completedSets").asString()).isEqualTo("0");
        assertThat(empty.at("/totals/volumeKg").isNull()).isTrue();
        assertThat(browser.get(path+"ALL&target=CHEST").statusCode()).isEqualTo(400);
        assertThat(browser.get(path+"MUSCLE&target="+UUID.randomUUID()).statusCode()).isEqualTo(400);
        jdbc.update("UPDATE performed_sets SET reps=5 WHERE id=?",performed.sets().getFirst());
        jdbc.update("UPDATE performed_sets SET deleted_at=now() WHERE id=?",performed.sets().getLast());
        var corrected=success(browser.get(path+"EXERCISE&target="+standard));
        assertThat(corrected.at("/totals/completedSets").asString()).isEqualTo("2");
        assertThat(corrected.at("/totals/volumeKg").asString()).isEqualTo("1040");
        jdbc.update("UPDATE performed_sets SET weight=0 WHERE session_id=? AND deleted_at IS NULL",performed.session());
        assertThat(success(browser.get(path+"EXERCISE&target="+standard)).at("/totals/volumeKg").asString()).isEqualTo("0");
        jdbc.update("UPDATE workout_sessions SET deleted_at=now() WHERE id=?",performed.session());
        assertThat(success(browser.get(path+"MUSCLE&target="+secondary)).at("/totals/completedSets").asString()).isEqualTo("0");
    }

    private UUID standard(Seed seed) {
        return jdbc.queryForObject("SELECT standard_exercise_id FROM session_exercises WHERE session_id=?",UUID.class,seed.session());
    }

    @Test void authenticatedReadUsesStartDateActualRepsAndRoleDedupWithoutChangingSourceFacts() throws Exception {
        var source=seed(owner,"FINISHED",false,"2026-11-01T14:30:00Z","2026-11-01");
        var before=jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id=?",source.session());
        var data=success(browser.get(PATH)).get("statistics");
        assertThat(data.get("summary").get("volumeLoadKg").asString()).isEqualTo("2140");
        assertThat(data.get("summary").get("completedSets").asString()).isEqualTo("3");
        assertThat(data.get("summary").get("plannedSets").asString()).isEqualTo("0");
        assertThat(data.get("planCoverage").asString()).isEqualTo("FULL_SCHEDULE_HISTORY");
        assertThat(data.get("plannedWorkoutDays").asInt()).isZero();assertThat(data.get("routineAchievementPercent").isNull()).isTrue();
        var groups = success(browser.get(PATH)).get("actualGroups");
        assertThat(groups.at("/unknownByDimension/region").asString()).isEqualTo("3");
        assertThat(groups.at("/byDimension/muscles").size()).isGreaterThanOrEqualTo(32);
        assertThat(data.get("days").get(6).get("date").asString()).isEqualTo("2026-11-01");
        assertThat(data.get("days").get(6).get("weights").get("volumeLoadKg").asString()).isEqualTo("2140");
        assertThat(success(browser.get("/api/v1/statistics/overview?fromDate=2026-11-02&toDateExclusive=2026-11-09")).get("statistics").get("summary").get("completedSets").asString()).isEqualTo("0");
        // A session without a schedule origin is not retroactively classified as a planned START.
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),Instant.parse("2026-11-01T00:00:00Z")));
        schedule(JSON.valueToTree(Map.of("id",before.get("source_routine_id"))),"0",List.of(7));
        var planned=success(browser.get(PATH));
        assertThat(planned.get("statistics").get("summary").get("plannedSets").asString()).isEqualTo("0");
        assertThat(planned.get("statistics").get("summary").get("completedSets").asString()).isEqualTo("3");
        assertThat(planned.get("statistics").get("planCoverage").asString()).isEqualTo("FULL_SCHEDULE_HISTORY");
        assertThat(jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id=?",source.session())).isEqualTo(before);
    }
    @Test void classifiedActualsIncludeDeloadAndKeepUnreviewedSetsInThePhysicalTotal() throws Exception {
        var periodId = UUID.randomUUID();
        var planId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO deload_periods (id,user_id,data_generation,request_id,request_hash,source_hash,
                    started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at)
                VALUES (?,?,0,?,repeat('a',64),repeat('b',64),'2026-11-01T00:00:00Z','2026-11-01','Asia/Seoul',
                    'ACTIVE',0,'KEEP','ORIGINAL','{}','2026-11-01T00:00:00Z')
                """, periodId, owner, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan,current_plan)
                VALUES (?,?,0,?,0,'2026-11-01','{}','{}')
                """, planId, owner, periodId);
        var standard = UUID.randomUUID();
        jdbc.update("""
                UPDATE deload_temporary_plans
                SET current_plan=jsonb_build_object('label','Deload training','weights',jsonb_build_array(
                    jsonb_build_object('id',?::text,'standardExerciseId',?::text,'exerciseName','historical standard',
                        'setCount',3,'minReps',6,'maxReps',10,'initialWeightKg','40','approvedWeightKg',null)), 'cardio','[]'::jsonb)
                WHERE id=?
                """, UUID.randomUUID(), standard, planId);
        var deload = seed(owner, "FINISHED", false, "2026-11-01T14:30:00Z", "2026-11-01", periodId, planId, null, false, standard);
        var unknown = seed(owner, "AUTO_CLOSED", false, "2026-11-01T14:30:00Z", "2026-11-01");
        jdbc.update("""
                UPDATE standard_exercise SET splits_reviewed=true, muscle_targets_reviewed=true, reviewed_region_code='LEGS',
                    ppl_split='LEGS', front_back_split='BACK' WHERE id=?
                """, standard);
        jdbc.update("UPDATE performed_sets SET deleted_at=now() WHERE id=?", unknown.sets().getFirst());
        var overview = success(browser.get(PATH));
        assertThat(overview.at("/actualGroups/byDimension/muscles").valueStream().map(row -> row.get("contributionSets").asString())
                .filter(sets -> !"0".equals(sets))).containsExactlyInAnyOrder("3", "3", "1.5");
        assertThat(overview.at("/statistics/summary/completedSets").asString()).isEqualTo("5");
        assertThat(overview.at("/statistics/summary/volumeLoadKg").asString()).isEqualTo("3480");
        assertThat(overview.at("/statistics/officialWorkoutMs").asString()).isEqualTo("0");
        assertThat(overview.at("/actualGroups/unknownByDimension").valueStream().map(tools.jackson.databind.JsonNode::asString)).containsOnly("2");
        for (var dimension : List.of("frontBack", "ppl", "region")) {
            assertThat(overview.at("/actualGroups/byDimension/" + dimension).valueStream()
                    .mapToInt(row -> Integer.parseInt(row.get("completedSets").asString())).sum()).isEqualTo(3);
            assertThat(overview.at("/plannedGroups/byDimension/" + dimension).valueStream()
                    .allMatch(row -> "0".equals(row.get("plannedSets").asString()))).isTrue();
        }

        var generalView = success(browser.get(PATH + "&sessionScope=GENERAL"));
        var deloadView = success(browser.get(PATH + "&sessionScope=DELOAD"));
        assertThat(generalView.at("/statistics/summary/completedSets").asString()).isEqualTo("2");
        assertThat(deloadView.at("/statistics/summary/completedSets").asString()).isEqualTo("3");
        assertThat(deloadView.at("/statistics/summary/volumeLoadKg").asString()).isEqualTo("2140");
        assertThat(deloadView.at("/statistics/summary/plannedSets").asString()).isEqualTo("3");
        assertThat(deloadView.at("/plannedDays/6/plan/id").asString()).isEqualTo(planId.toString());
        assertThat(deloadView.at("/plannedDays/6/plan/weightPlacements/0/approvedWeightKg").isNull()).isTrue();
        assertThat(deloadView.at("/plannedDays/6/achievement/selectedSessionId").asString()).isEqualTo(deload.session().toString());

        String candidates = "/api/v1/statistics/performed-exercises?kind=WEIGHT&q=quads&sessionScope=";
        var deloadCandidate = success(browser.get(candidates + "DELOAD")).at("/items/0");
        assertThat(deloadCandidate.get("standardExerciseId").asString()).isEqualTo(standard.toString());
        assertThat(deloadCandidate.get("primaryMuscleName").asString()).isEqualTo("quads");
        assertThat(success(browser.get(candidates + "GENERAL")).at("/items/0/standardExerciseId").asString())
                .isEqualTo(standard(unknown).toString());
        assertThat(success(browser.get("/api/v1/statistics/deload-record-dates")).get("dates"))
                .extracting(row -> row.asString()).containsExactly("2026-11-01");

        String trend = "/api/v1/statistics/trend?fromDate=2026-10-26&toDateExclusive=2026-11-02&dimension=";
        assertThat(success(browser.get(trend+"ALL")).at("/totals/completedSets").asString()).isEqualTo("5");
        assertThat(success(browser.get(trend+"ALL&sessionScope=GENERAL")).at("/totals/completedSets").asString()).isEqualTo("2");
        assertThat(success(browser.get(trend+"ALL&sessionScope=DELOAD")).at("/totals/volumeKg").asString()).isEqualTo("2140");
        assertThat(success(browser.get(trend+"REGION&target=LEGS")).at("/totals/completedSets").asString()).isEqualTo("3");
    }

    @Test void latestMappingChangesHistoricalContributionWithoutChangingCompletedFacts() throws Exception {
        var source = seed(owner,"FINISHED",false,"2026-11-01T14:30:00Z","2026-11-01");
        var standard = jdbc.queryForObject("SELECT standard_exercise_id FROM session_exercises WHERE session_id=?", UUID.class, source.session());
        var sets = jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=? ORDER BY ordinal", source.session());
        var original = success(browser.get(PATH));
        var primary = jdbc.queryForObject("SELECT muscle_id FROM exercise_muscle WHERE standard_exercise_id=? AND primary_order=1", UUID.class, standard);
        UUID core = UUID.randomUUID();
        jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'CORE','new assist')", core);
        var reviews = app.getBean(com.overload.overload_server.catalog.CatalogReviewService.class);
        var review = reviews.get(standard);
        var content = review.content();
        var edited = new com.overload.overload_server.catalog.CatalogReviewService.Content(content.name(), content.aliases(),
                content.exerciseType(), content.recordMethod(), content.equipmentDescription(), content.jointType(), content.instructionsKo(),
                List.of(primary), List.of(core), content.pplSplit(), content.frontBackSplit(), content.reviewedRegionCode(), true, content.splitsReviewed());
        reviews.replace(standard, new com.overload.overload_server.catalog.CatalogReviewService.Change(review.updatedAt(), edited, null));
        var updated = success(browser.get(PATH));
        assertThat(updated.at("/statistics/summary")).isEqualTo(original.at("/statistics/summary"));
        var muscles = updated.at("/actualGroups/byDimension/muscles").valueStream()
                .filter(m -> !"0".equals(m.get("participatingSets").asString())).toList();
        assertThat(muscles).extracting(m -> m.get("contributionSets").asString()).containsExactlyInAnyOrder("3", "1.5");
        assertThat(muscles).filteredOn(m -> m.get("muscleId").asString().equals(core.toString()))
                .singleElement().satisfies(m -> {
                    assertThat(m.get("participatingSets").asString()).isEqualTo("3");
                    assertThat(m.get("volumeKg").isNull()).isTrue();
                });
        assertThat(jdbc.queryForList("SELECT * FROM performed_sets WHERE session_id=? ORDER BY ordinal", source.session())).isEqualTo(sets);
    }

    @Test void scopeExcludesOtherOwnersActiveAndDeletedSessionsAndReadsCorrectionsAndMissingFactRecovery() throws Exception {
        UUID other=UUID.randomUUID();com.overload.testfixture.EmailOtpFixtures.insertMember(app, other);
        seed(other,"AUTO_CLOSED",false,"2026-11-01T14:30:00Z","2026-11-01");
        seed(owner,"AUTO_CLOSED",true,"2026-11-01T14:30:00Z","2026-11-01");
        var source=seed(owner,"AUTO_CLOSED",false,"2026-11-01T14:30:00Z","2026-11-01");
        seed(owner,"ACTIVE",false,"2026-11-01T14:30:00Z","2026-11-01");
        jdbc.update("UPDATE performed_sets SET weight=81,reps=9 WHERE id=?",source.sets().get(0));
        jdbc.update("UPDATE performed_sets SET deleted_at=now() WHERE id=?",source.sets().get(1));
        var data=success(browser.get(PATH)).get("statistics");
        assertThat(data.get("summary").get("completedSets").asString()).isEqualTo("2");
        assertThat(data.get("summary").get("volumeLoadKg").asString()).isEqualTo("1429");
        // Simulates a newly recovered missing UUID, never resurrection of the deleted UUID.
        jdbc.update("""
                INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,context_kind,approval_state_at_recording)
                SELECT ?,session_id,session_exercise_id,4,10,5,completed_at,'TODAY_ONLY','TODAY_ONLY' FROM performed_sets WHERE id=?
                """,UUID.randomUUID(),source.sets().get(0));
        var recovered = success(browser.get(PATH)).get("statistics");
        assertThat(recovered.get("summary").get("volumeLoadKg").asString()).isEqualTo("1479");
        assertThat(recovered.at("/summary/completedSets").asString()).isEqualTo("3");
        jdbc.update("UPDATE workout_sessions SET deleted_at=now() WHERE id=?",source.session());
        assertThat(success(browser.get(PATH)).get("statistics").get("summary").get("completedSets").asString()).isEqualTo("0");
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void readsAreReadOnlyRepeatableAndHaveFixedQueryCountWithoutWorkoutActivityUpdates(boolean scheduled) throws Exception {
        if(scheduled){
            EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),Instant.parse("2026-11-01T00:00:00Z")));
            schedule(routine(1),"0",List.of(7));
        }
        seed(owner,"AUTO_CLOSED",false,"2026-11-01T14:30:00Z","2026-11-01");
        var selects=new ArrayList<String>();
        WorkoutReadFixtures.observer = event -> {
            String query = event.sql().stripLeading().toLowerCase(Locale.ROOT);
            if (!event.before() || (!query.startsWith("select") && !query.startsWith("with"))
                    || query.contains("spring_session") || query.startsWith("select recovery_service_open(")
                    || query.startsWith("select recovery_settle(")) return; // Scheduled every five seconds on another thread.
            selects.add(event.sql());assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            try { assertThat(event.connection().isReadOnly()).isTrue();assertThat(event.connection().getTransactionIsolation()).isEqualTo(java.sql.Connection.TRANSACTION_REPEATABLE_READ); }
            catch(java.sql.SQLException failure){throw new AssertionError(failure);}
        };
        try { success(browser.get(PATH)); } finally { WorkoutReadFixtures.observer=null; }
        // Overview reads returned deload rest dates once for the entire period, including unscheduled days.
        assertThat(selects.stream().filter(sql -> sql.contains("AS days(offset_days)") && sql.contains("r.returned_to_general"))).hasSize(1);
        assertThat(selects).hasSize(scheduled ? 14 : 13);
        assertThat(selects.stream().filter(sql -> sql.contains("ws.initial_plan_snapshot::text"))).hasSize(1);
    }
    @Test void authenticationAndStrictQueryContractRejectForgedScopeAndInvalidRanges() throws Exception {
        try(var anonymous=new Browser()){assertThat(anonymous.get(PATH).statusCode()).isEqualTo(401);}
        for(String query:List.of("", "?fromDate=2026-02-30&toDateExclusive=2026-03-01", "?fromDate=2026-11-02&toDateExclusive=2026-11-02",
                "?fromDate=2024-01-01&toDateExclusive=2026-11-02", "?fromDate=2026-10-26&toDateExclusive=2026-11-02&userId="+owner,
                "?fromDate=2026-10-26&fromDate=2026-10-26&toDateExclusive=2026-11-02",
                "?fromDate=2026-10-26&toDateExclusive=2026-11-02&dataGeneration=1")) {
            var response=browser.get("/api/v1/statistics/overview"+query);assertThat(response.statusCode()).isEqualTo(400);assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("INVALID_REQUEST");
        }
        assertThat(browser.send("GET",PATH,"{}",null).statusCode()).isEqualTo(400);
    }
    @Test void overviewUsesCurrentOwnerAndExactLargeGeneration() throws Exception {
        long generation=9007199254740993L;
        jdbc.update("DELETE FROM user_workout_settings WHERE user_id=?",owner);
        String priorPreset = activeId(schedule());
        WeeklyPresetFixtures.clear(jdbc, owner);
        jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", owner); jdbc.update("UPDATE users SET data_generation=? WHERE id=?",generation,owner);
        expectError(browser.get(WEEKLY_PLAN + "?presetId=" + priorPreset), 404, "PRESET_NOT_FOUND");
        var freshPreset = UUID.randomUUID();
        jdbc.update("INSERT INTO weekly_schedule_presets(user_id,data_generation,id,display_order) VALUES (?,?,?,1)",
                owner, generation, freshPreset);
        jdbc.update("INSERT INTO weekly_schedule_state(user_id,data_generation,active_preset_id) VALUES (?,?,?)",
                owner, generation, freshPreset);
        var currentPlan = success(browser.get(WEEKLY_PLAN + "?presetId=" + freshPreset));
        assertThat(currentPlan.get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
        var response=success(browser.get(PATH));var data=response.get("statistics");
        assertThat(data.get("userId").asString()).isEqualTo(owner.toString());
        assertThat(data.get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
        assertThat(data.get("summary").get("completedSets").asString()).isEqualTo("0");
        assertThat(data.get("plannedWorkoutDays").asInt()).isZero();
    }
    @Test void retiredStatisticsEndpointHasNoHandler() {
        var mappings=app.getBean(org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        assertThat(mappings.getHandlerMethods().keySet().stream().flatMap(mapping->mapping.getPatternValues().stream()))
                .doesNotContain("/api/v1/statistics").contains("/api/v1/statistics/overview");
    }
    String csrf() throws Exception{return JSON.readTree(browser.get("/api/v1/auth/csrf").body()).get("token").asString();}
    @Test void unregisteredDatesHaveNoPlanWithTheNewEvidenceQueries(){
        var result=app.getBean(StatisticsService.class).overview(owner,new StatisticsQuery(LocalDate.of(2026,11,2),LocalDate.of(2026,11,9)));
        assertThat(result.unknownPlanDays()).isZero();assertThat(result.statistics().plannedWorkoutDays()).isZero();
    }
    JsonNode routine(int setCount) throws Exception {
        return routine(setCount,CatalogFixtures.reviewedExercise(jdbc));
    }
    JsonNode routine(int setCount,UUID standard) throws Exception {
        return routine(setCount, standard, 4);
    }
    JsonNode routine(int setCount,UUID standard,int placements) throws Exception {
        UUID id=UUID.randomUUID();var weights=new ArrayList<Map<String,Object>>();
        for(int n=0;n<placements;n++){var w=new LinkedHashMap<String,Object>();w.put("id",UUID.randomUUID());w.put("standardExerciseId",standard);w.put("manufacturerId",null);w.put("loadType",null);w.put("setCount",setCount);w.put("minReps",6);w.put("maxReps",10);w.put("initialWeightKg","80");weights.add(w);}
        var body=Map.of("id",id,"dataGeneration","0","name","scheduled routine","weightPlacements",weights,"cardioPlacements",List.of());
        var response=browser.send("POST","/api/v1/routines",JSON.writeValueAsString(body),csrf());assertThat(response.statusCode()).isEqualTo(201);return JSON.readTree(response.body());
    }
    JsonNode schedule() throws Exception { return success(browser.get(SCHEDULE)); }
    String activeId(JsonNode view) { return view.get("activePresetId").asString(); }
    String assignmentsPath(String preset) { return SCHEDULE + "/presets/" + preset + "/assignments"; }
    Map<String, Object> config(JsonNode view) {
        return new LinkedHashMap<>(Map.of("dataGeneration", view.get("dataGeneration").asString(),
                "expectedStateVersion", view.get("stateVersion").asString()));
    }
    Map<String, Object> editBody(JsonNode view, String expected, Object assignments) {
        var body = config(view);
        body.put("expectedPresetVersion", expected);
        body.put("assignments", assignments);
        return body;
    }
    JsonNode edit(JsonNode view, String id, String expected, Object assignments) throws Exception {
        return success(browser.send("PUT", assignmentsPath(id), JSON.writeValueAsString(editBody(view, expected, assignments)), csrf()));
    }
    List<Map<String, Object>> assignments(JsonNode routine, Integer... days) {
        return Arrays.stream(days).map(day -> Map.<String,Object>of("dayOfWeek", day, "routineId", routine.get("id").asString())).toList();
    }
    JsonNode schedule(JsonNode routine,String expected,List<Integer> days) throws Exception {
        var view = schedule();
        var body = editBody(view, expected, assignments(routine, days.toArray(Integer[]::new)));
        body.put("timeZone", "Asia/Seoul");
        return success(browser.send("PUT", assignmentsPath(activeId(view)), JSON.writeValueAsString(body), csrf()));
    }
    JsonNode createPreset(JsonNode view) throws Exception {
        var response = browser.send("POST", SCHEDULE + "/presets", JSON.writeValueAsString(config(view)), csrf());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }
    HttpResponse<String> deletePreset(JsonNode view, String id, String expected) throws Exception {
        var body = config(view);
        body.put("expectedPresetVersion", expected);
        return browser.send("DELETE", SCHEDULE + "/presets/" + id, JSON.writeValueAsString(body), csrf());
    }
    JsonNode activate(JsonNode view, String id, String zone) throws Exception {
        var body = config(view);
        body.put("presetId", id);
        if (zone != null) body.put("timeZone", zone);
        return success(browser.send("PUT", SCHEDULE + "/active", JSON.writeValueAsString(body), csrf()));
    }
    void expectError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
    JsonNode overview(LocalDate from) throws Exception{return success(browser.get("/api/v1/statistics/overview?fromDate="+from+"&toDateExclusive="+from.plusDays(7)));}
    void perform(JsonNode routine,LocalDate day,int completed) throws Exception {
        // The server refuses a start that lies ahead of its own clock, so record at the workout's time and return.
        Instant at=day.atTime(10,0).toInstant(ZoneOffset.UTC),before=EmailOtpFixtures.CLOCK.instant();
        if(before.isBefore(at))EmailOtpFixtures.CLOCK.advance(Duration.between(before,at));
        try{record(routine,day,completed,at);}
        finally{EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),before));}
    }
    private void record(JsonNode routine,LocalDate day,int completed,Instant at) throws Exception {
        UUID id=UUID.randomUUID(),device=UUID.randomUUID();
        var start=Map.of("id",id,"dataGeneration","0","routineId",routine.get("id").asString(),"editorDeviceId",device,"startedAt",at,"workoutDate",day.toString(),"startedTimeZone","Asia/Seoul");
        var started=browser.send("POST","/api/v1/workout-sessions",JSON.writeValueAsString(start),csrf());assertThat(started.statusCode()).isEqualTo(201);
        var detail=JSON.readTree(started.body());var initial=detail.get("initialPlan");
        var registry=new ArrayList<Map<String,Object>>();var plans=new ArrayList<Map<String,Object>>();var sets=new ArrayList<Map<String,Object>>();int n=0;
        for(var w:initial.get("weightExercises")) {
            String exercise=w.get("sessionExerciseId").asString();registry.add(Map.of("id",exercise,"kind","WEIGHT","standardExerciseId",w.get("standardExerciseId").asString()));
            var p=new LinkedHashMap<String,Object>();p.put("sessionExerciseId",exercise);p.put("setCount",1);p.put("minReps",6);p.put("maxReps",10);p.put("manufacturerId",null);p.put("loadType",null);plans.add(p);
            if(n++<completed)for(int set=1;set<=w.get("setCount").asInt();set++) {
                var value=new LinkedHashMap<String,Object>();value.put("id",UUID.randomUUID());value.put("sessionExerciseId",exercise);value.put("ordinal",set);value.put("weightKg","80");value.put("reps",8);value.put("completedAt",at.plusSeconds(10));
                var context=new LinkedHashMap<String,Object>();context.put("kind","INITIAL_APPROVED");context.put("requestId",null);value.put("weightContext",context);value.put("manufacturerId",null);value.put("loadType",null);sets.add(value);
            }
        }
        var snapshot=Map.of("sessionExercises",registry,"appliedPlan",Map.of("schemaVersion",2,"weightExercises",plans,"cardioActivities",List.of()),"performedSets",sets,"cardioResults",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of(),"approvalRequests",List.of());
        var finish=Map.of("dataGeneration","0","editorDeviceId",device,"writerEpoch","0","localRevision","1","snapshot",snapshot,"endedAt",at.plusSeconds(600));
        assertThat(browser.send("POST","/api/v1/workout-sessions/"+id+"/finish",JSON.writeValueAsString(finish),csrf()).statusCode()).isEqualTo(200);
    }
    @Test void weeklyScheduleCountsBestSingleSessionsAndRestDayWorkForTheMissedDay() throws Exception {
        var routine=routine(1);var saved=schedule(routine,"0",List.of(1,2,4,5));var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        assertThat(saved.get("appliedScheduleVersion").asString()).isEqualTo("1");
        perform(routine,monday,4);perform(routine,monday.plusDays(1),2);perform(routine,monday.plusDays(3),3);
        perform(routine,monday.plusDays(1),1);perform(routine,monday.plusDays(2),4);
        var result=overview(monday);var stats=result.get("statistics");
        assertThat(stats.get("plannedWorkoutDays").asInt()).isEqualTo(4);assertThat(stats.get("routineAchievementPercent").asString()).isEqualTo("81.25");
        assertThat(result.get("effectiveWorkoutDays").asString()).isEqualTo("3.25");assertThat(stats.get("summary").get("plannedSets").asString()).isEqualTo("16");
        assertThat(stats.get("summary").get("completedSets").asString()).isEqualTo("14");
        assertThat(result.get("plannedDays").get(4).at("/achievement/officialFraction/numerator").asString()).isEqualTo("0");
        assertThat(result.get("plannedDays").get(2).at("/achievement/displayStatus").asString()).isEqualTo("FULL");
        assertThat(result.get("plannedDays").get(2).at("/achievement/performedRoutine/id").asString()).isEqualTo(routine.get("id").asString());
        var untilTuesday=success(browser.get("/api/v1/statistics/overview?fromDate="+monday+"&toDateExclusive="+monday.plusDays(2)));
        assertThat(untilTuesday.get("plannedDays").size()).isEqualTo(2);assertThat(untilTuesday.at("/statistics/summary/completedSets").asString()).isEqualTo("7");
        assertThat(overview(monday.minusDays(14)).get("statistics").get("plannedWorkoutDays").asInt()).isZero();
    }
    @Test void weeklySetTotalsIncludeUnperformedPlansAndPreserveExtraSessions() throws Exception {
        var standard = CatalogFixtures.reviewedExercise(jdbc);
        var full = routine(3, standard, 4);
        var shorter = routine(3, standard, 2);
        var view = schedule();
        var assignments = new ArrayList<>(assignments(full, 1, 2, 3, 4, 5));
        assignments.addAll(assignments(shorter, 6));
        var body = editBody(view, "0", assignments);
        body.put("timeZone", "Asia/Seoul");
        var applied = success(browser.send("PUT", assignmentsPath(activeId(view)), JSON.writeValueAsString(body), csrf()));
        var monday = LocalDate.parse(applied.get("appliedAt").asString().substring(0, 10));

        var empty = overview(monday);
        assertThat(empty.at("/statistics/planCoverage").asString()).isEqualTo("FULL_SCHEDULE_HISTORY");
        assertThat(empty.at("/statistics/summary/plannedSets").asString()).isEqualTo("66");
        assertThat(empty.at("/statistics/summary/completedSets").asString()).isEqualTo("0");

        perform(full, monday, 4);
        perform(full, monday.plusDays(1), 2);
        var partial = overview(monday);
        assertThat(partial.at("/statistics/summary/plannedSets").asString()).isEqualTo("66");
        assertThat(partial.at("/statistics/summary/completedSets").asString()).isEqualTo("18");
        assertThat(partial.at("/plannedDays/5/achievement/completedExercises").asInt()).isZero();
        assertThat(overview(monday.minusDays(7)).at("/statistics/planCoverage").asString()).isEqualTo("FULL_SCHEDULE_HISTORY");

        for (int i = 0; i < 5; i++) perform(full, monday.plusDays(2), 4);
        var excess = overview(monday);
        assertThat(excess.at("/statistics/summary/plannedSets").asString()).isEqualTo("66");
        assertThat(excess.at("/statistics/summary/completedSets").asString()).isEqualTo("78");
    }
    @Test void sharedJudgmentUsesBestSingleResultAndRestDayWorkWithoutChangingStoredFacts() throws Exception {
        var r=routine(4);var saved=schedule(r,"0",List.of(1,2));var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        perform(r,monday,2);perform(r,monday,3);
        var extra=routine(1);perform(extra,monday,4);perform(r,monday.plusDays(2),4);
        var before=jdbc.queryForList("SELECT to_jsonb(s)::text FROM workout_sessions s WHERE user_id=? ORDER BY id",String.class,owner);
        var setsBefore=jdbc.queryForList("SELECT to_jsonb(p)::text FROM performed_sets p WHERE session_id IN(SELECT id FROM workout_sessions WHERE user_id=?) ORDER BY id",String.class,owner);
        var facts=app.getBean(StatisticsRepository.class).read(owner,0,new StatisticsQuery(monday,monday.plusDays(7)),false).facts();
        var fractions=new ArrayList<com.overload.overload_server.completion.ExactFraction>();
        for(var s:facts.sessions())if(s.date().equals(monday)&&s.initial().routineId().toString().equals(r.get("id").asString())) {
            var counts=new HashMap<UUID,Integer>();facts.sets().stream().filter(p->p.sessionId().equals(s.id())).forEach(p->counts.merge(p.exerciseId(),1,Integer::sum));
            fractions.add(com.overload.overload_server.completion.InitialPlanCompletion.judge(s.id(),s.initial(),counts,Map.of()).lower());
        }
        assertThat(fractions).containsExactlyInAnyOrder(com.overload.overload_server.completion.ExactFraction.of(1,2),com.overload.overload_server.completion.ExactFraction.of(3,4));
        var result=overview(monday);
        assertThat(result.get("effectiveWorkoutDays").asString()).isEqualTo("1.75");
        assertThat(result.get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(2);
        assertThat(result.get("statistics").get("routineAchievementPercent").asString()).isEqualTo("87.5");
        assertThat(result.get("plannedDays").get(2).get("status").asString()).isEqualTo("REST");
        assertThat(jdbc.queryForList("SELECT to_jsonb(s)::text FROM workout_sessions s WHERE user_id=? ORDER BY id",String.class,owner)).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT to_jsonb(p)::text FROM performed_sets p WHERE session_id IN(SELECT id FROM workout_sessions WHERE user_id=?) ORDER BY id",String.class,owner)).isEqualTo(setsBefore);
    }
    @Test void independentDeloadReadIncludesUnscheduledWorkWhileGeneralPlanAcceptsOnlyScheduledRoutines() throws Exception {
        // This historical API fixture uses October's clock; align its new account before creating exercise facts.
        jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?",owner);
        jdbc.update("UPDATE users SET created_at='2026-10-01T00:00:00Z' WHERE id=?",owner);
        app.getBean(com.overload.overload_server.deload.DeloadAnalysisRepository.class).initializeWorkoutGeneration(owner,0);
        var planned=routine(1);var alternate=routine(1);var saved=schedule(planned,"0",List.of(1,2));
        var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        perform(alternate,monday,4);perform(planned,monday.plusDays(2),4);
        var sessions=jdbc.queryForList("SELECT to_jsonb(s)::text FROM workout_sessions s WHERE user_id=? ORDER BY id",String.class,owner);
        var daily=jdbc.queryForList("SELECT to_jsonb(d)::text FROM daily_training_assessments d WHERE user_id=? ORDER BY workout_date",String.class,owner);
        var independent=app.getBean(com.overload.overload_server.deload.DeloadWeeklyCandidates.class).calculate(owner,0,0,monday);
        assertThat(independent.n()).isEqualTo(2);assertThat(independent.lowerE()).isEqualTo(com.overload.overload_server.completion.ExactFraction.of(2,1));
        assertThat(independent.e()).isNull(); // G3 cursor/dirty inputs still await their ordinary review.
        var general=overview(monday);
        assertThat(general.get("effectiveWorkoutDays").asString()).isEqualTo("1");
        assertThat(general.get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(2);
        assertThat(general.get("statistics").get("routineAchievementPercent").asString()).isEqualTo("50");
        assertThat(general.get("plannedDays").get(2).get("status").asString()).isEqualTo("REST");
        assertThat(success(browser.get("/api/v1/deload-analysis")).get("confirmedWeeks").isNull()).isTrue();
        assertThat(jdbc.queryForList("SELECT to_jsonb(s)::text FROM workout_sessions s WHERE user_id=? ORDER BY id",String.class,owner)).isEqualTo(sessions);
        assertThat(jdbc.queryForList("SELECT to_jsonb(d)::text FROM daily_training_assessments d WHERE user_id=? ORDER BY workout_date",String.class,owner)).isEqualTo(daily);
    }
    @Test void firstThursdayRegistrationStartsTodayAndEditsApplyImmediatelyWithoutChangingStartedPlans() throws Exception {
        var thursday=LocalDate.of(2026,11,12);var monday=thursday.minusDays(3);
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),thursday.atTime(5,0).toInstant(ZoneOffset.UTC)));
        assertThat(schedule().get("appliedScheduleVersion").isNull()).isTrue();
        var r=routine(1);var saved=schedule(r,"0",List.of(1,4,5,6));
        assertThat(saved.get("appliedAt").asString().substring(0,10)).isEqualTo(thursday.toString());assertThat(saved.has("pending")).isFalse();
        var original=jdbc.queryForMap("SELECT * FROM weekly_schedule_versions WHERE user_id=? AND version=1",owner);
        perform(r,monday,4);perform(r,thursday,4);perform(r,thursday.plusDays(1),4);
        var first=overview(monday);assertThat(first.get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(3);
        assertThat(first.get("statistics").get("routineAchievementPercent").asString()).isEqualTo("66.666667");
        assertThat(first.get("effectiveWorkoutDays").asString()).isEqualTo("2");assertThat(first.get("unknownPlanDays").asInt()).isZero();
        assertThat(first.get("statistics").get("summary").get("plannedSets").asString()).isEqualTo("12");
        assertThat(first.get("statistics").get("summary").get("completedSets").asString()).isEqualTo("12");
        for(int day=0;day<3;day++){var before=first.get("plannedDays").get(day);assertThat(before.get("status").asString()).isEqualTo("BEFORE_REGISTRATION");assertThat(before.get("plan").isNull()).isTrue();assertThat(before.at("/achievement/officialFraction").isNull()).isTrue();}
        assertThat(first.get("plannedDays").get(5).at("/achievement/officialFraction/numerator").asString()).isEqualTo("0");
        assertThat(overview(monday.plusDays(7)).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(4);
        var changed=schedule(r,"1",List.of(2,4));assertThat(changed.get("appliedAt").asString().substring(0,10)).isEqualTo(thursday.toString());
        assertThat(overview(monday).get("plannedDays").get(3).get("plan")).isEqualTo(first.get("plannedDays").get(3).get("plan"));assertThat(overview(monday.plusDays(7)).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForMap("SELECT * FROM weekly_schedule_versions WHERE user_id=? AND version=1",owner)).isEqualTo(original);
        var beforeFirstWeek=overview(monday.minusDays(7));
        assertThat(beforeFirstWeek.get("statistics").get("plannedWorkoutDays").asInt()).isZero();assertThat(beforeFirstWeek.get("statistics").get("routineAchievementPercent").isNull()).isTrue();
        assertThat(beforeFirstWeek.get("unknownPlanDays").asInt()).isZero();assertThat(beforeFirstWeek.get("noPlannedWorkouts").asBoolean()).isTrue();
    }
    @Test void sundayRegistrationWithNoRemainingPlannedDayDoesNotInventAchievementAndNextWeekHasAllDays() throws Exception {
        var sunday=LocalDate.of(2026,11,15);
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),sunday.atTime(5,0).toInstant(ZoneOffset.UTC)));
        var r=routine(1);schedule(r,"0",List.of(1,4,5,6));
        var first=overview(sunday.minusDays(6));assertThat(first.get("statistics").get("plannedWorkoutDays").asInt()).isZero();
        assertThat(first.get("statistics").get("routineAchievementPercent").isNull()).isTrue();assertThat(first.get("unknownPlanDays").asInt()).isZero();
        assertThat(overview(sunday.plusDays(1)).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(4);
    }
    @Test void readDoesNotProvisionOrApplyAndExplicitEmptyActivationAppliesExactlyOnce() throws Exception {
        var before = schedule();
        assertThat(before.get("userId").asString()).isEqualTo(owner.toString());
        assertThat(before.get("appliedScheduleVersion").isNull()).isTrue();
        assertThat(before.get("appliedAt").isNull()).isTrue();
        assertThat(before.get("timeZone").isNull()).isTrue();
        assertThat(before.get("autoEnabled").asBoolean()).isFalse();
        assertThat(before.get("nextRotationAt").isNull()).isTrue();
        assertThat(before.get("presets").size()).isEqualTo(1);
        assertThat(before.get("presets").get(0).get("assignments").isEmpty()).isTrue();

        var read = browser.get(SCHEDULE);
        assertThat(read.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(success(read)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_calendar_control WHERE user_id=?", Integer.class, owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?", Integer.class, owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=?", Integer.class, owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions WHERE user_id=?", Integer.class, owner)).isEqualTo(1);

        var config = config(before);
        config.put("presetId", activeId(before));
        expectError(browser.send("PUT", SCHEDULE + "/active", JSON.writeValueAsString(config), csrf()), 400, "SCHEDULE_TIME_ZONE_REQUIRED");
        var applied = activate(before, activeId(before), "Asia/Seoul");
        assertThat(applied.get("appliedScheduleVersion").asString()).isEqualTo("1");
        assertThat(applied.get("appliedAt").isNull()).isFalse();
        assertThat(applied.get("presets")).isEqualTo(before.get("presets"));
        assertThat(activate(applied, activeId(applied), null)).isEqualTo(applied);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=?", Integer.class, owner)).isZero();
        var day = LocalDate.parse(applied.get("appliedAt").asString().substring(0,10));
        assertThat(overview(day.minusDays(1)).get("plannedDays").get(0).get("status").asString()).isEqualTo("BEFORE_REGISTRATION");
    }

    @Test void concurrentPresetCreationCapsAtFourAndDeletingCompactsWithoutChangingIds() throws Exception {
        var initial = schedule();
        expectError(deletePreset(initial, activeId(initial), "0"), 409, "LAST_PRESET");
        var three = createPreset(createPreset(initial));
        var gate = new CountDownLatch(1);
        String payload = JSON.writeValueAsString(config(three)), token = csrf();
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<HttpResponse<String>> create = () -> {
                gate.await();
                return browser.send("POST", SCHEDULE + "/presets", payload, token);
            };
            var first = pool.submit(create);
            var second = pool.submit(create);
            gate.countDown();
            var results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(results).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
            expectError(results.stream().filter(r -> r.statusCode() == 409).findFirst().orElseThrow(),
                    409, "SCHEDULE_STATE_VERSION_CONFLICT");
        }
        var four = schedule();
        assertThat(four.get("presets").size()).isEqualTo(4);
        assertThat(activeId(four)).isEqualTo(activeId(initial));
        assertThat(four.get("appliedScheduleVersion").isNull()).isTrue();
        for (var preset : four.get("presets")) {
            assertThat(preset.get("rotationIncluded").asBoolean()).isFalse();
            assertThat(preset.get("presetVersion").asString()).isEqualTo("0");
            assertThat(preset.get("assignments").isEmpty()).isTrue();
        }
        expectError(browser.send("POST", SCHEDULE + "/presets", JSON.writeValueAsString(config(four)), token), 409, "PRESET_LIMIT_REACHED");
        expectError(deletePreset(four, activeId(four), "0"), 409, "ACTIVE_PRESET");
        var presets = four.get("presets");
        String second = presets.get(1).get("id").asString();
        expectError(deletePreset(four, second, "1"), 409, "PRESET_VERSION_CONFLICT");
        var compact = success(deletePreset(four, second, "0")).get("presets");
        assertThat(compact).extracting(p -> p.get("id")).containsExactly(presets.get(0).get("id"), presets.get(2).get("id"), presets.get(3).get("id"));
        assertThat(compact).extracting(p -> p.get("displayOrder").asInt()).containsExactly(1, 2, 3);
        assertThat(schedule().get("appliedScheduleVersion").isNull()).isTrue();
    }

    @Test void weeklyPlanCountsCardioOnlyAssignmentsAndExcludesRestDays() throws Exception {
        UUID standard = CatalogFixtures.reviewedCardio(jdbc, "run", CatalogFixtures.TREADMILL);
        UUID routine = UUID.randomUUID();
        var body = """
                {"id":"%s","dataGeneration":"0","name":"cardio only","weightPlacements":[],"cardioPlacements":[
                  {"id":"%s","plan":{"kind":"TREADMILL","name":"run","targetSeconds":1200,"targetDistanceKm":null,
                      "intensity":null,"inclinePercent":null,"resistance":null,"activityId":"%s","standardExerciseId":"%s"}}
                ]}
                """.formatted(routine, UUID.randomUUID(), CatalogFixtures.TREADMILL, standard);
        var created = browser.send("POST", "/api/v1/routines", body, csrf());
        assertThat(created.statusCode()).isEqualTo(201);
        var schedule = schedule(JSON.readTree(created.body()), "0", List.of(2, 5));
        var plan = success(browser.get(WEEKLY_PLAN + "?presetId=" + activeId(schedule)));
        assertThat(plan.get("plannedWorkoutDays").asInt()).isEqualTo(2);
        assertThat(plan.get("plannedSets").asString()).isEqualTo("0");
    }

    @Test void selectedWeeklyPlanUsesReviewedDimensionsAndCurrentVersionsWithoutChangingAppliedSchedule() throws Exception {
        UUID standard = CatalogFixtures.reviewedExercise(jdbc);
        jdbc.update("""
                UPDATE standard_exercise SET front_back_split='FRONT',ppl_split='PULL',reviewed_region_code='SHOULDERS'
                WHERE id=?
                """, standard);
        jdbc.update("DELETE FROM exercise_muscle WHERE standard_exercise_id=?", standard);
        var muscleIds = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        for (int i = 0; i < muscleIds.size(); i++) {
            jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'ARMS',?)", muscleIds.get(i), "target " + i);
            jdbc.update("INSERT INTO exercise_muscle VALUES (?,?,?,?)", standard, muscleIds.get(i),
                    i < 2 ? "PRIMARY" : "SECONDARY", i < 2 ? i + 1 : null);
        }
        var routine = routine(1, standard);
        var otherRoutine = routine(1);
        var applied = schedule(routine, "0", List.of(1));
        perform(routine, LocalDate.of(2026, 10, 26), 1);
        var two = createPreset(applied);
        String selected = presetId(two, 1);
        String path = WEEKLY_PLAN + "?presetId=" + selected;
        var zero = success(browser.get(path));
        assertThat(zero.get("plannedSets").asString()).isEqualTo("0");
        assertThat(zero.get("routineVersions").isEmpty()).isTrue();
        assertThat(zero.get("plannedWorkoutDays").asInt()).isZero();
        assertThat(zero.at("/byDimension/muscles").valueStream()
                .filter(row -> "EXCLUDED".equals(row.get("recommendationBasis").asString())))
                .extracting(row -> row.get("name").asString()).containsExactly("회전근개", "복횡근");
        assertThat(zero.at("/byDimension/muscles").valueStream()
                .filter(row -> "회전근개".equals(row.get("name").asString())).findFirst().orElseThrow()
                .get("growthGuide").isNull()).isTrue();
        assertThat(zero.at("/byDimension/muscles/0/contributionSets").asString()).isEqualTo("0");

        var edited = edit(two, selected, "0", List.of(assignments(routine, 1).getFirst(),
                assignments(routine, 4).getFirst(), assignments(otherRoutine, 6).getFirst()));
        var response = browser.get(path);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var read = success(response);
        assertThat(read.get("userId").asString()).isEqualTo(owner.toString());
        assertThat(read.get("dataGeneration").asString()).isEqualTo("0");
        assertThat(read.get("presetId").asString()).isEqualTo(selected);
        assertThat(read.get("presetVersion").asString()).isEqualTo("1");
        assertThat(read.get("scheduleVersion")).isEqualTo(edited.get("stateVersion"));
        assertThat(read.get("plannedSets").asString()).isEqualTo("12");
        assertThat(read.get("routineVersions")).extracting(row -> row.get("routineId"))
                .containsExactly(routine.get("id"), otherRoutine.get("id"));
        assertThat(read.at("/byDimension/frontBack/0/plannedSets").asString()).isEqualTo("12");
        assertThat(read.at("/byDimension/ppl/1/plannedSets").asString()).isEqualTo("8");
        assertThat(read.at("/byDimension/region/2/plannedSets").asString()).isEqualTo("8");
        assertThat(read.at("/byDimension/region/3/plannedSets").asString()).isEqualTo("0");
        assertThat(read.get("plannedWorkoutDays").asInt()).isEqualTo(3);
        assertThat(read.at("/muscleGroupSubtotals/ARMS").asString()).isEqualTo("24");
        assertThat(read.at("/byDimension/muscles/0/growthGuide/baseline/min").asInt()).isEqualTo(4);
        for (int i = 0; i < muscleIds.size(); i++) {
            String id = muscleIds.get(i).toString();
            var target = read.at("/byDimension/muscles").valueStream()
                    .filter(muscle -> id.equals(muscle.get("muscleId").asString())).findFirst().orElseThrow();
            assertThat(target.get("participatingSets").asString()).isEqualTo("8");
            assertThat(target.get("contributionSets").asString()).isEqualTo(i < 2 ? "8" : "4");
        }
        assertThat(schedule()).isEqualTo(edited);
        jdbc.update("UPDATE standard_exercise SET reviewed_region_code=NULL WHERE id=?", standard);
        expectError(browser.get(path), 409, "PLAN_CLASSIFICATION_INCOMPLETE");
        jdbc.update("UPDATE standard_exercise SET reviewed_region_code='SHOULDERS' WHERE id=?", standard);
        try (var other = new Browser()) {
            other.login();
            expectError(other.get(path), 404, "PRESET_NOT_FOUND");
        }
        try (var anonymous = new Browser()) {
            assertThat(anonymous.get(path).statusCode()).isEqualTo(401);
        }
        expectError(browser.get(path + "&dataGeneration=0"), 400, "INVALID_REQUEST");
        expectError(browser.get(path + "&presetId=" + selected), 400, "INVALID_REQUEST");

        var updatedWeights = new ArrayList<tools.jackson.databind.node.ObjectNode>();
        for (var row : routine.get("weightPlacements")) {
            var update = JSON.createObjectNode().put("mode", "EXISTING").put("id", row.get("id").asString())
                    .put("minReps", 6).put("maxReps", 10).put("setCount", 2);
            update.putNull("manufacturerId").putNull("loadType");
            updatedWeights.add(update);
        }
        scheduleClock("2026-10-27T08:00:00Z");
        success(browser.send("PUT", "/api/v1/routines/" + routine.get("id").asString(), JSON.writeValueAsString(Map.of(
                "dataGeneration", "0", "expectedVersion", "0", "name", routine.get("name").asString(),
                "weightPlacements", updatedWeights, "cardioPlacements", List.of(), "weightApprovals", List.of())), csrf()));
        var latest = success(browser.get(path));
        assertThat(latest.get("plannedSets").asString()).isEqualTo("20");
        assertThat(latest.at("/routineVersions/0/version").asString()).isEqualTo("1");
        var historical = overview(LocalDate.of(2026, 10, 26));
        assertThat(historical.at("/statistics/summary/plannedSets").asString()).isEqualTo("4");
        assertThat(historical.at("/statistics/summary/completedSets").asString()).isEqualTo("1");
        assertThat(historical.at("/actualGroups/byDimension/region").valueStream().filter(row -> "SHOULDERS".equals(row.get("code").asString())))
                .singleElement().satisfies(row -> assertThat(row.get("completedSets").asString()).isEqualTo("1"));
        assertThat(historical.at("/actualGroups/byDimension/muscles").valueStream().filter(row -> muscleIds.get(2).toString().equals(row.get("muscleId").asString())))
                .singleElement().satisfies(row -> assertThat(row.get("contributionSets").asString()).isEqualTo("0.5"));
        var deleted = success(deletePreset(schedule(), selected, "1"));
        expectError(browser.get(path), 404, "PRESET_NOT_FOUND");
        assertThat(activeId(deleted)).isEqualTo(activeId(applied));
    }

    @Test void inactiveEditsAndIdenticalActivationOnlyChangeTheirOwnVersions() throws Exception {
        var r = routine(1);
        var initial = schedule(r, "0", List.of(1, 5));
        var two = createPreset(initial);
        String second = two.get("presets").get(1).get("id").asString();
        var edited = edit(two, second, "0", assignments(r, 5, 1));
        assertThat(edited.get("appliedScheduleVersion")).isEqualTo(two.get("appliedScheduleVersion"));
        assertThat(edited.get("stateVersion")).isEqualTo(two.get("stateVersion"));
        assertThat(edited.get("presets").get(1).get("presetVersion").asString()).isEqualTo("1");
        assertThat(edited.get("presets").get(1).get("assignments")).isEqualTo(edited.get("presets").get(0).get("assignments"));
        assertThat(edit(edited, second, "1", assignments(r, 1, 5))).isEqualTo(edited);
        var switched = activate(edited, second, null);
        assertThat(activeId(switched)).isEqualTo(second);
        assertThat(switched.get("stateVersion").asInt()).isEqualTo(edited.get("stateVersion").asInt() + 1);
        assertThat(switched.get("appliedScheduleVersion")).isEqualTo(initial.get("appliedScheduleVersion"));
        assertThat(switched.get("appliedAt")).isEqualTo(initial.get("appliedAt"));
        assertThat(activate(switched, second, null)).isEqualTo(switched);
        expectError(browser.send("PUT", assignmentsPath(activeId(two)), JSON.writeValueAsString(editBody(two, "1", List.of())), csrf()),
                409, "SCHEDULE_STATE_VERSION_CONFLICT");
    }

    @Test void wednesdayActivationPreservesMondayAndTuesdayMissAndPlanEvidence() throws Exception {
        var r = routine(1);
        var applied = schedule(r, "0", List.of(1, 2, 3));
        var two = createPreset(applied);
        String second = two.get("presets").get(1).get("id").asString();
        var monday = LocalDate.parse(applied.get("appliedAt").asString().substring(0, 10));
        EmailOtpFixtures.CLOCK.advance(Duration.ofDays(2).plusHours(3));
        app.getBean(DailyTrainingReviewService.class).reviewBatch();
        String query = """
                SELECT workout_date, state, missed_schedule_version, missed_plan_version
                FROM daily_training_assessments WHERE user_id=? AND workout_date<? ORDER BY workout_date
                """;
        var before = jdbc.queryForList(query, owner, monday.plusDays(2));
        assertThat(before).hasSize(2).allSatisfy(row -> {
            assertThat(row.get("state")).isEqualTo("MISSED");
            assertThat(row.get("missed_schedule_version")).isEqualTo(1L);
        });

        var switched = activate(two, second, null);
        assertThat(switched.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(jdbc.queryForList(query, owner, monday.plusDays(2))).isEqualTo(before);
        var days = overview(monday).get("plannedDays");
        assertThat(days.get(0).get("scheduleVersion").asString()).isEqualTo("1");
        assertThat(days.get(1).get("scheduleVersion").asString()).isEqualTo("1");
        assertThat(days.get(2).get("status").asString()).isEqualTo("REST");
        assertThat(days.get(2).get("scheduleVersion").asString()).isEqualTo("2");
    }

    @Test void rejectsCrossOwnerPresetsAndMissingDeletedOrForeignRoutines() throws Exception {
        var r = routine(1);
        var initial = schedule();
        try (var other = new Browser()) {
            other.login();
            var theirView = success(other.get(SCHEDULE));
            String token = JSON.readTree(other.get("/api/v1/auth/csrf").body()).get("token").asString();
            expectError(other.send("PUT", assignmentsPath(activeId(initial)), JSON.writeValueAsString(editBody(theirView, "0", List.of())), token),
                    404, "PRESET_NOT_FOUND");
            var activation = config(theirView);
            activation.put("presetId", activeId(initial));
            expectError(other.send("PUT", SCHEDULE + "/active", JSON.writeValueAsString(activation), token), 404, "PRESET_NOT_FOUND");
            var foreign = editBody(theirView, "0", assignments(r, 1));
            foreign.put("timeZone", "Asia/Seoul");
            expectError(other.send("PUT", assignmentsPath(activeId(theirView)), JSON.writeValueAsString(foreign), token),
                    404, "ROUTINE_NOT_FOUND");
        }

        String path = assignmentsPath(activeId(initial));
        var duplicate = editBody(initial, "0", assignments(r, 1, 1));
        expectError(browser.send("PUT", path, JSON.writeValueAsString(duplicate), csrf()), 400, "INVALID_REQUEST");
        assertThat(browser.send("DELETE", "/api/v1/routines/" + r.get("id").asString(),
                "{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"}", csrf()).statusCode()).isEqualTo(204);
        for (String id : List.of(r.get("id").asString(), UUID.randomUUID().toString())) {
            var invalid = editBody(initial, "0", List.of(Map.of("dayOfWeek", 1, "routineId", id)));
            invalid.put("timeZone", "Asia/Seoul");
            expectError(browser.send("PUT", path, JSON.writeValueAsString(invalid), csrf()), 404, "ROUTINE_NOT_FOUND");
        }
        assertThat(schedule()).isEqualTo(initial);
    }

    private Map<String,Object> rotationEntry(String id, boolean included) {
        return Map.of("id", id, "rotationIncluded", included);
    }

    private HttpResponse<String> rotationRequest(JsonNode view, boolean enabled, String zone,
                                                 List<Map<String,Object>> entries) throws Exception {
        var body = config(view);
        body.put("autoEnabled", enabled);
        body.put("presets", entries);
        if (zone != null) body.put("timeZone", zone);
        return browser.send("PUT", SCHEDULE + "/rotation", JSON.writeValueAsString(body), csrf());
    }

    private JsonNode configure(JsonNode view, boolean enabled, String zone, List<Map<String,Object>> entries) throws Exception {
        return success(rotationRequest(view, enabled, zone, entries));
    }

    private String presetId(JsonNode view, int index) { return view.get("presets").get(index).get("id").asString(); }

    private void scheduleClock(String instant) {
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(), Instant.parse(instant)));
    }

    private WeeklyScheduleRotation rotation() { return app.getBean(WeeklyScheduleRotation.class); }

    @Test void rotationSettingsEnforceScopeAndMinimumAndSwitchOnAndOffAtomically() throws Exception {
        var r = routine(1);
        var two = createPreset(schedule(r, "0", List.of(1)));
        String a = activeId(two), b = presetId(two, 1);
        var invalid = List.of(rotationEntry(b, true), rotationEntry(a, false));
        expectError(rotationRequest(two, true, null, invalid), 409, "ROTATION_REQUIRES_TWO_PRESETS");
        assertThat(schedule()).isEqualTo(two);
        expectError(rotationRequest(two, false, null, List.of(rotationEntry(b, false), rotationEntry(a, true))), 400, "INVALID_REQUEST");
        expectError(rotationRequest(two, false, null, List.of(rotationEntry(UUID.randomUUID().toString(), true), rotationEntry(a, false))),
                404, "PRESET_NOT_FOUND");

        var both = List.of(rotationEntry(b, true), rotationEntry(a, true));
        var on = configure(two, true, null, both);
        assertThat(activeId(on)).isEqualTo(b);
        assertThat(on.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(on.get("nextRotationAt").asString()).isEqualTo("2026-11-01T15:00:00Z");
        var manual = config(on);manual.put("presetId",a);
        expectError(browser.send("PUT", SCHEDULE + "/active", JSON.writeValueAsString(manual), csrf()), 409, "AUTO_ROTATION_ENABLED");
        expectError(rotationRequest(two, true, null, both), 409, "SCHEDULE_STATE_VERSION_CONFLICT");
        var off = configure(on, false, null, List.of(rotationEntry(a, true), rotationEntry(b, false)));
        assertThat(activeId(off)).isEqualTo(b);
        assertThat(off.get("autoEnabled").asBoolean()).isFalse();
        assertThat(off.get("nextRotationAt").isNull()).isTrue();
        assertThat(off.get("appliedScheduleVersion")).isEqualTo(on.get("appliedScheduleVersion"));
    }

    @Test void includedAndExcludedReorderingRestartButNoopAndAssignmentEditsKeepTheCursor() throws Exception {
        var four = createPreset(createPreset(createPreset(schedule())));
        String a = presetId(four, 0), b = presetId(four, 1), c = presetId(four, 2), d = presetId(four, 3);
        var config = List.of(rotationEntry(a, true), rotationEntry(b, true), rotationEntry(c, false), rotationEntry(d, false));
        var on = configure(four, true, "Asia/Seoul", config);
        scheduleClock("2026-11-01T15:00:00Z");
        rotation().runBatch();
        var second = schedule();
        assertThat(activeId(second)).isEqualTo(b);
        assertThat(configure(second, true, null, config)).isEqualTo(second);
        var r = routine(1);
        var inactiveEdit = edit(second, c, "0", assignments(r, 7));
        var activeEdit = edit(inactiveEdit, b, "0", assignments(r, 1));
        assertThat(activeEdit.get("nextRotationAt")).isEqualTo(second.get("nextRotationAt"));
        assertThat(activeEdit.get("stateVersion")).isEqualTo(second.get("stateVersion"));

        var excludedOrder = configure(activeEdit, true, null,
                List.of(rotationEntry(a,true),rotationEntry(b,true),rotationEntry(d,false),rotationEntry(c,false)));
        assertThat(activeId(excludedOrder)).isEqualTo(a);
        assertThat(excludedOrder.get("presets")).extracting(p -> p.get("id").asString()).containsExactly(a,b,d,c);
        var includedOrder = configure(excludedOrder, true, null,
                List.of(rotationEntry(b,true),rotationEntry(a,true),rotationEntry(d,false),rotationEntry(c,false)));
        assertThat(activeId(includedOrder)).isEqualTo(b);

        var excludedActive = configure(includedOrder, true, null,
                List.of(rotationEntry(a,true),rotationEntry(c,true),rotationEntry(d,false),rotationEntry(b,false)));
        assertThat(activeId(excludedActive)).isEqualTo(a);
        expectError(deletePreset(excludedActive, c, "1"), 409, "ROTATION_REQUIRES_TWO_PRESETS");
        assertThat(schedule()).isEqualTo(excludedActive);
        var afterDelete = success(deletePreset(excludedActive, d, "0"));
        assertThat(afterDelete.get("presets")).extracting(p -> p.get("displayOrder").asInt()).containsExactly(1,2,3);
        var afterCreate = createPreset(afterDelete);
        assertThat(activeId(afterCreate)).isEqualTo(activeId(afterDelete));
        assertThat(afterCreate.get("nextRotationAt")).isEqualTo(afterDelete.get("nextRotationAt"));
        assertThat(afterCreate.get("appliedScheduleVersion")).isEqualTo(afterDelete.get("appliedScheduleVersion"));
    }

    @Test void localMondayAcrossDstStartsOnceEvenWithTwoWorkersAndIdenticalAssignments() throws Exception {
        scheduleClock("2026-10-26T12:00:00Z");
        var two = createPreset(schedule());
        String a = presetId(two, 0), b = presetId(two, 1);
        var on = configure(two, true, "America/New_York", List.of(rotationEntry(a,true),rotationEntry(b,true)));
        assertThat(on.get("nextRotationAt").asString()).isEqualTo("2026-11-02T05:00:00Z");
        scheduleClock("2026-11-02T04:59:59.999999Z");
        rotation().runBatch();
        assertThat(schedule()).isEqualTo(on);

        scheduleClock("2026-11-02T05:00:00Z");
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> advance = () -> { gate.await(); return rotation().runBatch(); };
            var one = pool.submit(advance);
            var other = pool.submit(advance);
            gate.countDown();
            one.get(15, TimeUnit.SECONDS);
            other.get(15, TimeUnit.SECONDS);
        }
        var after = schedule();
        assertThat(activeId(after)).isEqualTo(b);
        assertThat(after.get("stateVersion").asInt()).isEqualTo(on.get("stateVersion").asInt()+1);
        assertThat(after.get("appliedScheduleVersion")).isEqualTo(on.get("appliedScheduleVersion"));
        assertThat(after.get("nextRotationAt").asString()).isEqualTo("2026-11-09T05:00:00Z");
    }

    @Test void recoverySkipsPastApplicationsAndFailedApplyKeepsTheOriginalCursor() throws Exception {
        var r = routine(1);
        var three = createPreset(createPreset(schedule()));
        String a = presetId(three, 0), b = presetId(three, 1), c = presetId(three, 2);
        three = edit(three,b,"0",assignments(r,2));
        three = edit(three,c,"0",assignments(r,3));
        var on = configure(three,true,"Asia/Seoul",List.of(rotationEntry(a,true),rotationEntry(b,true),rotationEntry(c,true)));
        scheduleClock("2026-11-15T16:00:00Z"); // Three missed Mondays return to A without a journal row.
        rotation().runBatch();
        var same = schedule();
        assertThat(activeId(same)).isEqualTo(a);
        assertThat(same.get("appliedScheduleVersion")).isEqualTo(on.get("appliedScheduleVersion"));
        assertThat(same.get("nextRotationAt").asString()).isEqualTo("2026-11-22T15:00:00Z");

        scheduleClock("2026-11-22T16:00:00Z");
        try(var healthy=new Browser()) {
            healthy.login();
            String token=JSON.readTree(healthy.get("/api/v1/auth/csrf").body()).get("token").asString();
            var healthyInitial=success(healthy.get(SCHEDULE));
            var created=healthy.send("POST",SCHEDULE+"/presets",JSON.writeValueAsString(config(healthyInitial)),token);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
            var healthyTwo=JSON.readTree(created.body());
            String next=presetId(healthyTwo,1);
            var enable=config(healthyTwo);
            enable.put("autoEnabled",true);enable.put("timeZone","Asia/Seoul");
            enable.put("presets",List.of(rotationEntry(activeId(healthyTwo),true),rotationEntry(next,true)));
            var healthyOn=success(healthy.send("PUT",SCHEDULE+"/rotation",JSON.writeValueAsString(enable),token));
            assertThat(healthyOn.get("nextRotationAt").asString()).isEqualTo("2026-11-29T15:00:00Z");

            scheduleClock("2026-11-29T16:00:00Z"); // Two elapsed Mondays advance the first owner directly to C.
            var failedWrites=new java.util.concurrent.atomic.AtomicInteger();
            WorkoutReadFixtures.observer=event->{
                if(event.before()&&event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("insert into weekly_schedule_versions")) {
                    failedWrites.incrementAndGet();
                    throw new org.springframework.dao.DataAccessResourceFailureException("isolated rotation write failure");
                }
            };
            try {
                rotation().runBatch();
                rotation().runBatch();
            } finally { WorkoutReadFixtures.observer=null; }
            assertThat(failedWrites.get()).isGreaterThanOrEqualTo(2);
            var healthyAfter=success(healthy.get(SCHEDULE));
            assertThat(activeId(healthyAfter)).isEqualTo(next);
            assertThat(healthyAfter.get("stateVersion").asInt()).isEqualTo(healthyOn.get("stateVersion").asInt()+1);
        }
        assertThat(schedule()).isEqualTo(same);
        rotation().runBatch();
        var after = schedule();
        assertThat(activeId(after)).isEqualTo(c);
        assertThat(after.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(after.get("appliedAt").asString()).isEqualTo("2026-11-29T16:00:00Z");
        assertThat(after.get("nextRotationAt").asString()).isEqualTo("2026-12-06T15:00:00Z");
    }

    @Test void scheduleWritesRequireCsrfOwnerGenerationAndExpectedVersionAndKeepImmutableHistory() throws Exception {
        var routine=routine(1);var first=schedule(routine,"0",List.of(1,3));schedule(routine,"1",List.of(2,4));
        assertThat(browser.get(SCHEDULE + "/history?beforeVersion=3").statusCode()).isEqualTo(404);
        var view=schedule();var stale=editBody(view,"0",List.of());String path=assignmentsPath(activeId(view));
        expectError(browser.send("PUT",path,JSON.writeValueAsString(stale),csrf()),409,"PRESET_VERSION_CONFLICT");
        assertThat(browser.send("PUT",path,JSON.writeValueAsString(stale),null).statusCode()).isEqualTo(403);
        stale.put("dataGeneration","1");
        expectError(browser.send("PUT",path,JSON.writeValueAsString(stale),csrf()),409,"DATA_GENERATION_MISMATCH");
        assertThat(overview(LocalDate.parse(first.get("appliedAt").asString().substring(0,10))).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(2);
        try(var other=new Browser()) {other.login();assertThat(success(other.get(SCHEDULE)).get("presets").get(0).get("assignments").isEmpty()).isTrue();}
        var unchanged=jdbc.queryForMap("SELECT assignments::text,effective_from FROM weekly_schedule_versions WHERE user_id=? AND version=1",owner);
        assertThat(unchanged.get("assignments").toString()).contains("\"dayOfWeek\": 1");
        assertThatThrownBy(()->jdbc.update("UPDATE weekly_schedule_versions SET assignments='[]' WHERE user_id=?",owner)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void routineEditsPreserveStartedPlansAndRetainMissedDayHistory() throws Exception {
        var r=routine(1);var saved=schedule(r,"0",List.of(1,2,4,5));var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        perform(r,monday,4);var before=jdbc.queryForList("SELECT initial_plan_snapshot::text,applied_plan_snapshot::text FROM workout_sessions WHERE user_id=?",owner);
        Instant thursday=monday.plusDays(3).atTime(6,0).toInstant(ZoneOffset.UTC);EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),thursday));
        var weights=new ArrayList<Map<String,Object>>();for(var old:r.get("weightPlacements")){
            var w=new LinkedHashMap<String,Object>();w.put("id",old.get("id").asString());w.put("mode","EXISTING");w.put("manufacturerId",null);w.put("loadType",null);w.put("setCount",2);w.put("minReps",6);w.put("maxReps",10);weights.add(w);
        }
        var update=Map.of("dataGeneration","0","expectedVersion","0","name","updated","weightPlacements",weights,"cardioPlacements",List.of(),"weightApprovals",List.of());
        success(browser.send("PUT","/api/v1/routines/"+r.get("id").asString(),JSON.writeValueAsString(update),csrf()));
        var result=overview(monday);assertThat(result.get("statistics").get("summary").get("plannedSets").asString()).isEqualTo("24");
        assertThat(result.at("/plannedDays/0/plan/weightPlacements/0").has("loadSemantics")).isFalse();
        assertThat(result.at("/plannedDays/0/plan/weightPlacements/0/setCount").asInt()).isEqualTo(1);
        assertThat(result.get("statistics").get("routineAchievementPercent").asString()).isEqualTo("25");
        assertThat(result.get("plannedDays").get(1).get("plan").get("weightPlacements").get(0).get("setCount").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT initial_plan_snapshot::text,applied_plan_snapshot::text FROM workout_sessions WHERE user_id=?",owner)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history WHERE user_id=?",Integer.class,owner)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM progress_change_events WHERE user_id=?",Integer.class,owner)).isZero();
        var revision=schedule(r,"1",List.of(1));assertThat(revision.get("appliedAt").asString()).isEqualTo(thursday.toString());
        assertThat(overview(monday).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(2);
    }
    @Test void concurrentScheduleSavesSerializeAndNoopDoesNotCreateAnotherVersion() throws Exception {
        var r=routine(1);schedule(r,"0",List.of(1));String token=csrf();
        var before=schedule();String path=assignmentsPath(activeId(before));
        var bodies=List.of(2,3).stream().map(day->JSON.writeValueAsString(editBody(before,"1",assignments(r,day)))).toList();
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var tasks=bodies.stream().<java.util.concurrent.Callable<Integer>>map(body->()->browser.send("PUT",path,body,token).statusCode()).toList();
            var statuses=new ArrayList<Integer>();for(var future:pool.invokeAll(tasks))statuses.add(future.get());assertThat(statuses).containsExactlyInAnyOrder(200,409);
        }
        var current=schedule();
        var body=editBody(current,"2",current.get("presets").get(0).get("assignments"));
        assertThat(success(browser.send("PUT",path,JSON.writeValueAsString(body),token))).isEqualTo(current);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,owner)).isEqualTo(2);
    }
    @Test void routineDeletionImmediatelyRemovesAssignmentsWithoutErasingPastPlannedDays() throws Exception {
        var r=routine(1);var other=routine(1);var saved=schedule(r,"0",List.of(1,3,5));
        var two=createPreset(saved);String second=two.get("presets").get(1).get("id").asString();
        var view=edit(two,second,"0",List.of(assignments(r,5).getFirst(),assignments(other,6).getFirst()));
        var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        var wednesday=monday.plusDays(2).atTime(6,0).toInstant(ZoneOffset.UTC);EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),wednesday));
        assertThat(browser.send("DELETE","/api/v1/routines/"+r.get("id").asString(),"{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"}",csrf()).statusCode()).isEqualTo(204);
        assertThat(overview(monday).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(1);
        assertThat(overview(monday.plusDays(7)).get("statistics").get("plannedWorkoutDays").asInt()).isZero();
        var after=schedule();
        assertThat(after.get("presets").get(0).get("assignments").isEmpty()).isTrue();
        assertThat(after.get("presets").get(1).get("assignments").get(0).get("routineId")).isEqualTo(other.get("id"));
        assertThat(after.get("presets").get(1).get("assignments").size()).isEqualTo(1);
        assertThat(after.get("presets")).extracting(p -> p.get("presetVersion").asString()).containsExactly("2", "2");
        assertThat(after.get("stateVersion")).isEqualTo(view.get("stateVersion"));
        assertThat(after.get("nextRotationAt")).isEqualTo(view.get("nextRotationAt"));
        assertThat(after.get("appliedScheduleVersion").asString()).isEqualTo("2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history WHERE routine_id=?",Integer.class,
                UUID.fromString(r.get("id").asString()))).isEqualTo(2);
    }
    @Test void latestImmediateVersionRemainsVisibleAndHistorySurvivesManyEdits() throws Exception {
        var r=routine(1);var saved=schedule(r,"0",List.of(1));var monday=LocalDate.parse(saved.get("appliedAt").asString().substring(0,10));
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),monday.atTime(6,0).toInstant(ZoneOffset.UTC)));
        for(int version=1;version<=21;version++)schedule(r,Integer.toString(version),List.of(version%2==1?2:1));
        assertThat(schedule().get("appliedScheduleVersion").asString()).isEqualTo("22");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?", Integer.class, owner)).isEqualTo(22);
        assertThat(overview(monday).get("statistics").get("plannedWorkoutDays").asInt()).isEqualTo(1);
    }
    @Test void failedApplicationRollsBackRoutineDeletionAndEveryPresetEdit() throws Exception {
        var r=routine(1);var two=createPreset(schedule(r,"0",List.of(1)));
        var prior=edit(two,two.get("presets").get(1).get("id").asString(),"0",assignments(r,5));
        UUID id=UUID.fromString(r.get("id").asString());
        var before=jdbc.queryForMap("SELECT * FROM routines WHERE id=?",id);var hit=new java.util.concurrent.atomic.AtomicBoolean();
        WorkoutReadFixtures.observer=event->{if(event.before()&&event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("insert into weekly_schedule_versions")){
            hit.set(true);throw new org.springframework.dao.DataAccessResourceFailureException("isolated schedule history failure");
        }};
        try{assertThat(browser.send("DELETE","/api/v1/routines/"+id,"{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"}",csrf()).statusCode()).isEqualTo(503);}
        finally{WorkoutReadFixtures.observer=null;}
        assertThat(hit).isTrue();assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id=?",id)).isEqualTo(before);
        assertThat(schedule()).isEqualTo(prior);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history WHERE user_id=?",Integer.class,owner)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,owner)).isEqualTo(1);
    }
    String growth(){return "/api/v1/statistics/growth/exercises";}
    JsonNode approve(JsonNode r,int index,String next,String occurred) throws Exception {
        var weights=new ArrayList<Map<String,Object>>();for(var old:r.get("weightPlacements")){
            var w=new LinkedHashMap<String,Object>();w.put("mode","EXISTING");w.put("id",old.get("id").asString());w.put("manufacturerId",null);w.put("loadType",null);w.put("setCount",old.get("setCount").asInt());w.put("minReps",6);w.put("maxReps",10);weights.add(w);
        }
        var change=Map.of("placementId",r.get("weightPlacements").get(index).get("id").asString(),"nextApprovedWeightKg",next,"occurredAt",occurred);
        return success(browser.send("PUT","/api/v1/routines/"+r.get("id").asString(),JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion",r.get("version").asString(),"name",r.get("name").asString(),"weightPlacements",weights,"cardioPlacements",List.of(),"weightApprovals",List.of(change))),csrf()));
    }
    void growthClock(){EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(),Instant.parse("2026-11-20T06:00:00Z")));}
    @Test void growthReadsEveryPlacementAndPreservesExcludedBatchesAndDeletedRoutines() throws Exception {
        growthClock();
        UUID standard = CatalogFixtures.reviewedExercise(jdbc);
        var a = routine(1, standard);
        var b = routine(1, standard);
        String oldPlacement = a.at("/weightPlacements/0/id").asString();
        a = approve(a, 0, "82.5", "2026-09-01T06:00:00Z");
        a = approve(a, 0, "85", "2026-11-10T06:00:00Z");
        b = approve(b, 0, "100", "2026-11-11T06:00:00Z");
        var replacement = new LinkedHashMap<String, Object>();
        String replacementId = UUID.randomUUID().toString();
        replacement.put("mode", "NEW"); replacement.put("id", replacementId);
        replacement.put("standardExerciseId", standard); replacement.put("manufacturerId", null);
        replacement.put("loadType", "DUMBBELL"); replacement.put("setCount", 3);
        replacement.put("minReps", 6); replacement.put("maxReps", 10); replacement.put("initialWeightKg", "30");
        String aPath = "/api/v1/routines/" + a.get("id").asString();
        a = success(browser.send("PUT", aPath, JSON.writeValueAsString(Map.of("dataGeneration", "0",
                "expectedVersion", a.get("version").asString(), "name", "Replacement routine",
                "weightPlacements", List.of(replacement), "cardioPlacements", List.of(), "weightApprovals", List.of())), csrf()));
        assertThat(a.at("/weightPlacements/0/id").asString()).isEqualTo(replacementId);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM routine_weight_placements WHERE id=?",
                Boolean.class, UUID.fromString(oldPlacement))).isTrue();
        var before = jdbc.queryForList("SELECT * FROM progress_change_events WHERE user_id=? ORDER BY id", owner);
        String bPath = "/api/v1/routines/" + b.get("id").asString();
        assertThat(browser.send("DELETE", bPath, JSON.writeValueAsString(Map.of("dataGeneration", "0",
                "expectedVersion", b.get("version").asString())), csrf()).statusCode()).isEqualTo(204);
        String root = growth() + "/" + standard;
        var all = success(browser.get(root + "?period=all&timeZone=UTC")).get("points");
        assertThat(all).extracting(point -> point.get("approvedWeightKg").asString()).containsExactly("100", "85", "82.5");
        assertThat(all.get(1).get("placementId").asString()).isEqualTo(oldPlacement);
        assertThat(all.get(1).get("previousWeightKg").asString()).isEqualTo("82.5");
        assertThat(all.get(1).get("routineName").asString()).isNotEqualTo("Replacement routine");
        assertThat(success(browser.get(root + "?period=1&timeZone=UTC")).get("points").size()).isEqualTo(2);
        assertThat(success(browser.get(growth() + "?period=all&timeZone=UTC")).get("exercises").size()).isOne();
        assertThat(jdbc.queryForList("SELECT * FROM progress_change_events WHERE user_id=? ORDER BY id", owner)).isEqualTo(before);
        try (var other = new Browser()) {
            other.login();
            assertThat(other.get(root + "?period=all&timeZone=UTC").statusCode()).isEqualTo(404);
            assertThat(success(other.get(growth() + "?period=all&timeZone=UTC")).get("exercises")).isEmpty();
        }
    }

    @Test void growthSearchUsesOnlyApprovalsAndHonorsAliasesRegionAndCalendarBoundaries() throws Exception {
        growthClock();
        seed(owner, "FINISHED", false, "2026-11-01T14:30:00Z", "2026-11-01");
        var routine = routine(1);
        UUID standard = UUID.fromString(routine.at("/weightPlacements/0/standardExerciseId").asString());
        routine = approve(routine, 0, "85", "2026-10-19T14:59:59.999Z");
        routine = approve(routine, 0, "90", "2026-10-19T15:00:00Z");
        var old = approve(routine(1), 0, "85", "2026-09-01T06:00:00Z");
        jdbc.update("INSERT INTO exercise_alias VALUES (?,'Approval alias','approval alias')", standard);
        var primary = UUID.randomUUID();
        jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'CHEST','Growth primary')", primary);
        jdbc.update("UPDATE exercise_muscle SET muscle_id=? WHERE standard_exercise_id=? AND primary_order=1",
                primary, standard);
        var result = success(browser.get(growth() + "?period=1&timeZone=Asia/Seoul&q=approval+alias&groupCode=CHEST")).get("exercises");
        assertThat(result.size()).isOne();
        assertThat(result.get(0).get("standardExerciseId").asString()).isEqualTo(standard.toString());
        assertThat(result.get(0).get("lastApprovalAt").asString()).isEqualTo("2026-10-19T15:00:00Z");
        assertThat(result.get(0).at("/aliases/0").asString()).isEqualTo("Approval alias");
        assertThat(result.get(0).get("primaryMuscleName").asString()).isEqualTo("Growth primary");
        assertThat(success(browser.get(growth() + "?period=1&timeZone=Asia/Seoul")).get("exercises").size()).isOne();
        assertThat(success(browser.get(growth() + "?period=all&timeZone=UTC&q=historical")).get("exercises")).isEmpty();
        assertThat(success(browser.get(growth() + "?period=all&timeZone=UTC&q=%25")).get("exercises")).isEmpty();
        assertThat(success(browser.get(growth() + "?period=all&timeZone=UTC&groupCode=BACK")).get("exercises")).isEmpty();
        String history = growth() + "/" + standard + "?period=1&timeZone=Asia/Seoul";
        assertThat(success(browser.get(history)).get("points")).extracting(point -> point.get("approvedWeightKg").asString())
                .containsExactly("90");
        String oldStandard = old.at("/weightPlacements/0/standardExerciseId").asString();
        assertThat(success(browser.get(growth() + "/" + oldStandard + "?period=1&timeZone=Asia/Seoul")).get("points")).isEmpty();
    }

    @Test void growthCursorKeepsEqualEventsAndDoesNotShiftAfterANewerInsert() throws Exception {
        growthClock();
        var routine = routine(1);
        UUID placement = UUID.fromString(routine.at("/weightPlacements/0/id").asString());
        UUID routineId = UUID.fromString(routine.get("id").asString());
        String standard = routine.at("/weightPlacements/0/standardExerciseId").asString();
        jdbc.update("""
            INSERT INTO progress_change_events(id,user_id,data_generation,routine_id,placement_id,routine_name,exercise_name,
                previous_weight,next_weight,occurred_at,recorded_at,source)
            SELECT ('00000000-0000-0000-0000-' || lpad(n::text,12,'0'))::uuid, ?, 0, ?, ?, 'r', 'lift',
                80, 81, '2026-11-01T00:00:00Z', '2026-11-20T06:00:00Z', 'ROUTINE_EDITOR'
            FROM generate_series(1, 105) n
            """, owner, routineId, placement);
        String path = growth() + "/" + standard + "?period=all&timeZone=UTC";
        var first = success(browser.get(path));
        assertThat(first.get("points").size()).isEqualTo(100);
        assertThat(first.get("points").get(0).get("id").asString()).endsWith("105");
        var cursor = first.get("nextCursor").asString();
        approve(routine, 0, "81", "2026-11-02T00:00:00Z");
        var last = success(browser.get(path + "&cursor=" + cursor));
        assertThat(last.get("points").size()).isEqualTo(5);
        assertThat(last.get("nextCursor").isNull()).isTrue();
        assertThat(last.get("points").get(0).get("id").asString()).endsWith("005");
        var ids = new HashSet<String>();
        for (var page : List.of(first, last))
            for (var point : page.get("points")) assertThat(ids.add(point.get("id").asString())).isTrue();
        assertThat(ids).hasSize(105);
        assertThat(browser.get(path.replace("period=all", "period=1") + "&cursor=" + cursor).statusCode()).isEqualTo(400);
    }
    @Test void growthContractIsAuthenticatedReadOnlyAndStrict() throws Exception {
        try(var anonymous=new Browser()){assertThat(anonymous.get(growth()+"?period=all&timeZone=UTC").statusCode()).isEqualTo(401);}
        for(String query:List.of("period=2&timeZone=UTC","period=all&timeZone=bogus","period=all&period=1&timeZone=UTC","period=all&timeZone=UTC&userId="+owner,"period=all&timeZone=UTC&offset=01"))assertThat(browser.get(growth()+"?"+query).statusCode()).isEqualTo(400);
        assertThat(browser.send("GET",growth()+"?period=all&timeZone=UTC","{}",null).statusCode()).isEqualTo(400);
        var seen=new java.util.concurrent.atomic.AtomicInteger();WorkoutReadFixtures.observer=event->{String sql=event.sql().stripLeading().toLowerCase(Locale.ROOT);if(event.before()&&(sql.startsWith("with filter as")||sql.startsWith("select data_generation from users where id=?"))){assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();seen.incrementAndGet();}};
        try{success(browser.get(growth()+"?period=all&timeZone=UTC"));}finally{WorkoutReadFixtures.observer=null;}assertThat(seen.get()).isEqualTo(2);
    }
    static JsonNode success(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.headers().firstValue("X-Request-ID")).isPresent();return JSON.readTree(response.body());
    }
    static class Browser implements AutoCloseable {
        final HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        void login() throws Exception {
            String token=JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString(),email=UUID.randomUUID()+"@example.test";
            var signup = Map.of("termsVersion", "1.0", "privacyNoticeVersion", "1.0");
            var issued=send("POST","/api/v1/auth/email-otp/request",JSON.writeValueAsString(Map.of("email",email,"signupDocuments",signup)),token);assertThat(issued.statusCode()).isEqualTo(202);
            var message=app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
            var verify = Map.of("email", email, "challengeId", message.issuanceId(), "code", message.code(), "deviceId", UUID.randomUUID());
            assertThat(send("POST", "/api/v1/auth/email-otp/verify", JSON.writeValueAsString(verify), token).statusCode()).isEqualTo(204);
        }
        HttpResponse<String> get(String path) throws Exception{return send("GET",path,null,null);}
        HttpResponse<String> send(String method,String path,String body,String token) throws Exception {
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+((WebServerApplicationContext)app).getWebServer().getPort()+path)).timeout(Duration.ofSeconds(15));
            if(token!=null)request.header("X-CSRF-TOKEN",token);if(body!=null)request.header("Content-Type","application/json");
            return client.send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        }
        public void close(){client.close();}
    }
}
