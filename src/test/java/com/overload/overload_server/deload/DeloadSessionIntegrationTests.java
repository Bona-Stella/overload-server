package com.overload.overload_server.deload;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.routine.RoutineResponses;
import com.overload.overload_server.workoutsession.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.net.*;
import java.net.http.*;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import tools.jackson.databind.JsonNode;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.overload.testfixture.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import static org.assertj.core.api.Assertions.*;

import com.overload.overload_server.routine.*;
import java.math.BigDecimal;
import static com.overload.overload_server.deload.DeloadPlan.*;
@Tag("postgres") @Testcontainers
class DeloadSessionIntegrationTests {
    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine").withDatabaseName("overload_catalog_dev").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    private static final String FIXTURE_INTERNAL_CODE="318502";
    static ConfigurableApplicationContext app;static JdbcTemplate jdbc;static final JsonMapper JSON=JsonMapper.builder().build();
    final LocalDate monday=LocalDate.of(2026,11,2);final Instant from=Instant.parse("2026-11-01T15:00:00Z");
    UUID owner;Browser browser;static final String PATH="/api/v1/deload-periods";
    record Session(UUID id,UUID routine,UUID item,List<UUID> sets) { }
    @BeforeAll static void start() {
        assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432,5433,12296,16484);
        boot();
        DeloadScenarioClock.alignAccountDefaults(jdbc, fixtureUrl());
    }
    static String fixtureUrl() { return "jdbc:postgresql://127.0.0.1:"+POSTGRES.getMappedPort(5432)+"/"+POSTGRES.getDatabaseName(); }
    static void boot() {
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,WorkoutReadFixtures.class,SecurityFixtures.Login.class).web(WebApplicationType.SERVLET).run(
            "--spring.profiles.active=local","--spring.datasource.url="+fixtureUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
            "--spring.flyway.url="+fixtureUrl(),"--spring.flyway.user="+POSTGRES.getUsername(),"--spring.flyway.password="+POSTGRES.getPassword(),
            "--OVERLOAD_LOCAL_ENV_FILE=.env.catalog-dev","--OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED=true",
            "--OVERLOAD_LOCAL_CATALOG_LOGIN_CODE="+FIXTURE_INTERNAL_CODE,
            "--OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=true",
            "--overload.workout.review.enabled=false","--overload.workout.expiry.enabled=false",
            "--server.address=127.0.0.1","--server.port=0","--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false",
            "--GOOGLE_OIDC_ENABLED=false","--GOOGLE_REAUTH_ENABLED=false","--spring.session.jdbc.cleanup-cron=-","--logging.level.root=WARN","--spring.main.banner-mode=off");
        jdbc=app.getBean(JdbcTemplate.class);
    }
    @AfterAll static void stop() {if(app!=null)app.close();}

    @BeforeEach void setup()throws Exception {
        DeloadScenarioClock.set(DeloadScenarioClock.START);
        jdbc.update("DELETE FROM email_otp_rate_limits");
        app.getBean(EmailOtpFixtures.FakeSender.class).reset();
        browser=new Browser();browser.login();owner=UUID.fromString(JSON.readTree(browser.get("/__otp_test__/me").body()).get("id").asString());
        DeloadScenarioClock.bindNewAccount(app.getBean(DeloadAnalysisRepository.class), owner);
    }
    @AfterEach void closeBrowser() {
        try {
            if (browser != null) browser.close();
        } finally {
            EmailOtpFixtures.CLOCK.reset();
        }
    }
    static void clock(String value){DeloadScenarioClock.set(Instant.parse(value));}
    Instant at(int day){return monday.plusDays(day).atTime(12,0).atZone(ZoneId.of("Asia/Seoul")).toInstant();}
    DeloadTemporaryPlans temporary(){return app.getBean(DeloadTemporaryPlans.class);}
    DeloadPeriodService service(){return app.getBean(DeloadPeriodService.class);}
    Choice rest(){return new Choice(Method.REST,Split.REST,List.of());}
    DeloadPeriodService.Preview preview(Choice c){return service().preview(owner,0,null,c);}
    DeloadPeriodRequests.Start request(DeloadPeriodService.Preview p){return new DeloadPeriodRequests.Start(0,UUID.randomUUID(),p.previewToken(),null,p.choice());}
    DeloadPeriodService.Current start(Choice c){return service().start(owner,request(preview(c)));}
    JsonNode ok(HttpResponse<String> r){assertThat(r.statusCode()).as(r.body()).isEqualTo(200);return JSON.readTree(r.body());}
    void conflict(Runnable work,String code){assertThatThrownBy(work::run).isInstanceOfSatisfying(DeloadPeriodFailure.class,e->assertThat(e.code).isEqualTo(code));}
    UUID routine(UUID user,long generation) {UUID id=UUID.randomUUID();jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,?,'fixture routine',now(),now())",id,user,generation);return id;}
    Session seed(UUID user,long generation,int day,Instant start,int planned,int actual,String status,boolean cardio,boolean damaged) {
        return seed(user,generation,day,start,planned,actual,status,cardio,damaged,false);
    }
    Session seed(UUID user,long generation,int day,Instant start,int planned,int actual,String status,boolean cardio,boolean damaged,boolean half) {
        return seed(user,generation,day,start,planned,actual,status,cardio,damaged,half,"Asia/Seoul");
    }
    Session seed(UUID user,long generation,int day,Instant start,int planned,int actual,String status,boolean cardio,boolean damaged,boolean half,String zone) {
        UUID routine=routine(user,generation),session=UUID.randomUUID(),item=UUID.randomUUID(),standard=UUID.randomUUID();
        jdbc.update("INSERT INTO standard_exercise(id,name,is_active) VALUES (?,'fixture lift',false)",standard);
        UUID second=UUID.randomUUID();UUID device=UUID.randomUUID();
        var goal=new RoutineResponses.Plan("TREADMILL","run",100,"1",null,null,null);
        var initial=new InitialPlan(2,routine,"sealed fixture","0",cardio?List.of():(half?List.of(new InitialPlan.Weight(item,UUID.randomUUID(),standard,"lift",null,null,1,6,10,"60","60"),new InitialPlan.Weight(second,UUID.randomUUID(),standard,"second",null,null,1,6,10,"60","60")):List.of(new InitialPlan.Weight(item,UUID.randomUUID(),standard,"lift",null,null,planned,6,10,"60","60"))),
            cardio?List.of(new InitialPlan.Cardio(item,UUID.randomUUID(),goal)):List.of());
        String json=damaged?"{\"schemaVersion\":2,\"weightExercises\":null}":JSON.writeValueAsString(initial);
        var applied=new WorkoutSnapshotData.Plan(2,List.of(),List.of());
        jdbc.update("""
            INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,
            initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,now(),now(),now())
            """,session,user,generation,routine,Timestamp.from(start),monday.plusDays(day),zone,device,device,json,JSON.writeValueAsString(applied));
        if(cardio)jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind) VALUES (?,?,?,?,'CARDIO')",item,session,user,generation);
        else jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id) VALUES (?,?,?,?,'WEIGHT',?)",item,session,user,generation,standard);
        if(half)jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id) VALUES (?,?,?,?,'WEIGHT',?)",second,session,user,generation,standard);
        var ids=new ArrayList<UUID>();for(int i=1;i<=actual;i++) {var id=UUID.randomUUID();ids.add(id);jdbc.update("INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,context_kind,approval_state_at_recording) VALUES (?,?,?,?,60,10,?,'TODAY_ONLY','TODAY_ONLY')",id,session,item,i,Timestamp.from(start.plusSeconds(i*60)));}
        if(status.equals("FINISHED"))jdbc.update("UPDATE workout_sessions SET status='FINISHED',ended_at=greatest(now(),started_at+interval '1 hour'),closed_at=greatest(now(),started_at+interval '1 hour'),completion_assessment_snapshot='{\"schemaVersion\":2}' WHERE id=?",session);
        if(status.equals("AUTO_CLOSED"))jdbc.update("UPDATE workout_sessions SET status='AUTO_CLOSED',closed_at=now() WHERE id=?",session);
        if(status.equals("ACTIVE"))app.getBean(com.overload.overload_server.routine.WorkoutCalendarRepository.class).recordStart(user,generation,session,null,monday.plusDays(day),routine);
        return new Session(session,routine,item,ids);
    }
    Session weight(int day,int planned,int actual) {return seed(owner,0,day,at(day),planned,actual,"FINISHED",false,false);}
    void cardio(Session s,String state,long ms,String distance,boolean deleted) {
        jdbc.update("""
            INSERT INTO cardio_results(id,session_id,session_activity_id,status,started_at,occurred_at,timer_ms,active_ms,corrected,distance,deleted_at)
            VALUES (?,?,?,?,now()-interval '1 hour',now(),?,?,?,?::numeric,?)
            """,UUID.randomUUID(),s.id(),s.item(),state,state.equals("COMPLETED")?ms:null,state.equals("COMPLETED")?ms:null,state.equals("COMPLETED")?false:null,distance,deleted?Timestamp.from(Instant.now()):null);
    }


    UUID planRoutine() {
        var muscle=UUID.randomUUID();var standard=UUID.randomUUID();
        jdbc.update("INSERT INTO muscle(id,group_code,name,is_active) VALUES (?,'CHEST','대흉근',true)",muscle);
        jdbc.update("INSERT INTO standard_exercise(id,name,is_active,joint_type,muscle_targets_reviewed,splits_reviewed,ppl_split,front_back_split,reviewed_region_code) VALUES (?,'fixture bench',true,'COMPOUND',true,true,'PUSH','FRONT','CHEST')",standard);
        jdbc.update("INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order) VALUES (?,?,'PRIMARY',1)",standard,muscle);
        UUID id=UUID.randomUUID();var w=new RoutineRequests.Weight(RoutineRequests.Mode.NEW,UUID.randomUUID(),standard,null,"PLATE",3,6,10,new BigDecimal("60"));
        var cardioStandard = CatalogFixtures.reviewedCardio(jdbc, "run", CatalogFixtures.TREADMILL);
        app.getBean(RoutineService.class).create(owner,new RoutineRequests.Create(id,0,"immutable source",List.of(w),List.of(new RoutineRequests.Cardio(RoutineRequests.Mode.NEW,UUID.randomUUID(),new RoutineRequests.Plan("TREADMILL","run",2100,null,"SPEED",new BigDecimal("8"),null,null,CatalogFixtures.TREADMILL,cardioStandard)))));return id;
    }
    void schedule(UUID id,int... days) {
        var assignments=new ArrayList<WeeklySchedule.Assignment>();for(int d:days)assignments.add(new WeeklySchedule.Assignment(d,id));
        saveSourcePreset(assignments);
        jdbc.update("INSERT INTO weekly_schedule_versions(user_id,data_generation,version,recorded_at,effective_from,time_zone,assignments) VALUES (?,0,1,?,?,'Asia/Seoul',?::jsonb)",owner,Timestamp.from(EmailOtpFixtures.CLOCK.instant()),monday,JSON.writeValueAsString(assignments));
        jdbc.update("INSERT INTO workout_calendar_control(user_id,data_generation,time_zone,baseline_version,review_from_date,reviewed_through) VALUES (?,0,'Asia/Seoul',1,?,?)",owner,monday,monday.minusDays(1));
    }
    void saveSourcePreset(List<WeeklySchedule.Assignment> assignments) {
        jdbc.update("UPDATE weekly_schedule_presets SET assignments=?::jsonb,preset_version=1 WHERE user_id=? AND data_generation=0",
                JSON.writeValueAsString(assignments),owner);
    }
    List<String> originals(){var out=new ArrayList<String>();for(String t:List.of("routines","routine_weight_placements","routine_cardio_placements","weekly_schedule_versions","workout_sessions"))out.addAll(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+t+" t WHERE user_id=? ORDER BY to_jsonb(t)::text",String.class,owner));for(String t:List.of("performed_sets","cardio_results"))out.addAll(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+t+" t JOIN workout_sessions ws ON ws.id=t.session_id WHERE ws.user_id=? ORDER BY to_jsonb(t)::text",String.class,owner));return out;}
    DeloadPeriodRepository.Stored begin(int... days) {weight(2,1,1);schedule(planRoutine(),days);return start(new Choice(Method.KEEP,Split.ORIGINAL,List.of())).period();}
    DeloadPeriodRepository.Stored current(){return service().current(owner).period();}
    DeloadPeriodRepository.SavedPlan todayPlan(){return current().plans().stream().filter(p->p.plannedDate().equals(LocalDate.of(2026,11,8))).findFirst().orElseThrow();}
    Map<String,Object> startBody(DeloadPeriodRepository.SavedPlan plan,UUID session,UUID device){return Map.of("id",session,"dataGeneration","0","planId",plan.id(),"expectedPlanVersion",plan.version(),"editorDeviceId",device,"startedAt",EmailOtpFixtures.CLOCK.instant().toString(),"workoutDate",EmailOtpFixtures.CLOCK.instant().atZone(ZoneId.of("Asia/Seoul")).toLocalDate().toString(),"startedTimeZone","Asia/Seoul");}
    JsonNode session(DeloadPeriodRepository.SavedPlan plan)throws Exception {var response=browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(startBody(plan,UUID.randomUUID(),UUID.randomUUID())),browser.csrf());assertThat(response.statusCode()).as(response.body()).isEqualTo(201);return JSON.readTree(response.body());}
    WorkoutSnapshotData.State state(JsonNode session){return JSON.treeToValue(session.get("snapshot").get("state"),WorkoutSnapshotData.State.class);}
    WorkoutSnapshotData.State withSets(JsonNode session,int count){var base=state(session);var initial=JSON.treeToValue(session.get("initialPlan"),InitialPlan.class);var w=initial.weightExercises().getFirst();var sets=new ArrayList<WorkoutSnapshotData.SetValue>();for(int i=1;i<=count;i++)sets.add(new WorkoutSnapshotData.SetValue(UUID.randomUUID(),w.sessionExerciseId(),i,w.initialWeightKg(),8,Instant.parse(session.get("startedAt").asString()).plusSeconds(60),new WorkoutSnapshotData.Context("TODAY_ONLY",null),w.manufacturerId(),w.loadType()));return new WorkoutSnapshotData.State(base.sessionExercises(),base.appliedPlan(),sets,List.of(),List.of(),List.of(),List.of());}
    Map<String,Object> saveBody(JsonNode session,long revision,WorkoutSnapshotData.State state){return new LinkedHashMap<>(Map.of("dataGeneration","0","editorDeviceId",session.get("editorDeviceId").asString(),"writerEpoch",session.get("writerEpoch").asString(),"localRevision",Long.toString(revision),"snapshot",state));}
    HttpResponse<String> save(JsonNode session,long revision,WorkoutSnapshotData.State state)throws Exception {return browser.send("PUT","/api/v1/workout-sessions/"+session.get("id").asString()+"/snapshot",JSON.writeValueAsString(saveBody(session,revision,state)),browser.csrf());}
    JsonNode finish(JsonNode session,long revision,WorkoutSnapshotData.State state)throws Exception {
        return ok(finishAt(session, revision, state, "2026-11-08T03:03:00Z"));
    }
    HttpResponse<String> finishAt(JsonNode session, long revision, WorkoutSnapshotData.State state, String endedAt) throws Exception {
        clock(endedAt);
        var body = saveBody(session, revision, state);
        body.put("endedAt", EmailOtpFixtures.CLOCK.instant());
        return browser.send("POST", "/api/v1/workout-sessions/" + session.get("id").asString() + "/finish", JSON.writeValueAsString(body), browser.csrf());
    }
    JsonNode detail(JsonNode s)throws Exception{return ok(browser.get("/api/v1/workout-sessions/"+s.get("id").asString()));}
    Map<String,Object> command(){return new LinkedHashMap<>(Map.of("dataGeneration","0","expectedVersion",current().version(),"requestId",UUID.randomUUID()));}
    Map<String,Object> assignment(LocalDate date, UUID routine) {
        var row = new LinkedHashMap<String,Object>();
        row.put("date", date); row.put("routineId", routine);
        return row;
    }
    JsonNode schedule(List<Map<String,Object>> assignments) throws Exception {
        var body = command(); body.put("assignments",assignments);
        return ok(browser.send("PUT",PATH+"/"+current().id()+"/schedule",JSON.writeValueAsString(body),browser.csrf()));
    }
    Map<String,Object> methodCommand(String method, String split, List<String> dates) throws Exception {
        var body = command(); body.put("method",method); body.put("split",split); body.put("dates",dates);
        var preview = new LinkedHashMap<>(body); preview.remove("requestId");
        var result = ok(browser.send("POST",PATH+"/"+current().id()+"/method/preview",JSON.writeValueAsString(preview),browser.csrf()));
        body.put("previewToken",result.get("previewToken").asString()); body.put("dates",result.get("choice").get("dates"));
        return body;
    }
    JsonNode abandon(JsonNode session)throws Exception {var s=detail(session);return ok(browser.send("POST","/api/v1/workout-sessions/"+s.get("id").asString()+"/abandon",JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion",s.get("version").asString(),"editorDeviceId",s.get("editorDeviceId").asString(),"writerEpoch",s.get("writerEpoch").asString(),"localRevision",s.get("localRevision").asString(),"confirm",true)),browser.csrf()));}
    @Test void deloadStartHasNoFakeNormalRoutineAndSharesSingleActiveAndIdempotentStart()throws Exception {
        begin(7,1);var p=todayPlan();var body=startBody(p,UUID.randomUUID(),UUID.randomUUID());var first=browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),browser.csrf());assertThat(first.statusCode()).as(first.body()).isEqualTo(201);var s=JSON.readTree(first.body());
        assertThat(s.get("initialPlan").get("routineId").isNull()).isTrue();assertThat(s.get("deloadPeriodId").asString()).isEqualTo(current().id().toString());assertThat(s.get("initialPlan").get("deloadOrigin").get("initialSource").get("weights").get(0).get("sourceRoutineId").asString()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT source_routine_id FROM workout_sessions WHERE id=?",UUID.class,UUID.fromString(s.get("id").asString()))).isNull();
        assertThat(ok(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(s);
        var again=startBody(p,UUID.randomUUID(),UUID.randomUUID());assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(again),browser.csrf()).statusCode()).isEqualTo(409);
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET deload_plan_id=? WHERE id=?",UUID.randomUUID(),UUID.fromString(s.get("id").asString()))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void partialFinishKeepsFactsAndNeverApprovesOrEvaluatesNormalGrowth()throws Exception {
        begin(7);var s=session(todayPlan());var original=originals();var state=withSets(s,1);var ack=ok(save(s,1,state));assertThat(ok(save(s,1,state)).get("duplicate").asBoolean()).isTrue();assertThat(ack.get("acceptedLocalRevision").asString()).isEqualTo("1");
        var result=finish(s,2,state);assertThat(result.get("completionAssessment").get("overallWeightPlanComplete").isNull()).isTrue();assertThat(result.get("completionAssessment").get("exercises").get(0).get("reasonCodes").toString()).contains("DELOAD_SESSION");
        var assessment=detail(s).get("completionAssessment");assertThat(assessment.get("ruleVersion").asString()).isEqualTo("deload-record-only-v1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM progress_change_events WHERE session_id=?",Integer.class,UUID.fromString(s.get("id").asString()))).isZero();assertThat(current().hasActivity()).isTrue();assertThat(original).isNotEmpty();
        assertThat(ok(browser.get("/api/v1/workout-sessions/deload/"+current().id())).get("sessions").size()).isEqualTo(1);
        String closed = "/api/v1/workout-sessions/closed";
        String target = "deload:" + s.get("deloadPlanId").asString();
        assertThat(ok(browser.get(closed + "/routine-candidates")).get("items").valueStream()
                .map(item -> item.get("key").asString())).contains(target);
        var history = ok(browser.get(closed + "?view=SEARCH&searchBy=ROUTINE&target=" + target));
        assertThat(history.at("/sessions/0/id").asString()).isEqualTo(s.get("id").asString());
        assertThat(history.at("/sessions/0/routineId").isNull()).isTrue();
        var overview = ok(browser.get("/api/v1/statistics/overview?fromDate=2026-11-08&toDateExclusive=2026-11-09"));
        assertThat(overview.at("/actualGroups/byDimension/region").valueStream()
                .filter(row -> row.get("code").asString().equals("CHEST")).findFirst().orElseThrow()
                .get("completedSets").asString()).isEqualTo("1");
        assertThat(overview.at("/actualGroups/byDimension/muscles").valueStream()
                .filter(row -> row.get("participatingSets").asString().equals("1")).findFirst().orElseThrow()
                .get("contributionSets").asString()).isEqualTo("1");
        var cardio = s.get("initialPlan").get("cardioActivities").get(0);
        assertThat(cardio.get("plan").get("standardExerciseId").asString()).isNotBlank();
        assertThat(cardio.get("plan").get("activityId").asString()).isEqualTo(CatalogFixtures.TREADMILL.toString());
    }
    @Test void deletedSetAndSessionCannotErasePermanentActivityAndRecoveryCannotApprove()throws Exception {
        begin(7);var s=session(todayPlan());var state=withSets(s,1);finish(s,1,state);var currentSession=detail(s);var id=UUID.fromString(s.get("id").asString());
        var patch=new LinkedHashMap<String,Object>();patch.put("dataGeneration","0");patch.put("expectedVersion",currentSession.get("version").asString());patch.put("setCorrections",List.of());patch.put("cardioCorrections",List.of());patch.put("deletedPerformedSetIds",List.of(state.performedSets().getFirst().id()));patch.put("deletedCardioResultIds",List.of());
        ok(browser.send("PATCH","/api/v1/workout-sessions/"+id+"/records",JSON.writeValueAsString(patch),browser.csrf()));assertThat(current().hasActivity()).isTrue();currentSession=detail(s);
        ok(browser.send("DELETE","/api/v1/workout-sessions/"+id,JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion",currentSession.get("version").asString())),browser.csrf()));assertThat(current().hasActivity()).isTrue();
        assertThat(jdbc.queryForObject("SELECT had_deload_activity FROM workout_sessions WHERE id=?",Boolean.class,id)).isTrue();assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET had_deload_activity=false WHERE id=?",id)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        var options = ok(browser.get(PATH+"/"+current().id()+"/method/options"));
        assertThat(options.get("availableDates").toString()).doesNotContain(todayPlan().plannedDate().toString());
    }
    @Test void emptyStartCanBeExplicitlyAbandonedWithoutHistoryOrLossOfInitialPlan()throws Exception {
        begin(7);var plan=todayPlan();var s=session(plan);var initial=s.get("initialPlan");var body=Map.of("dataGeneration","0","expectedVersion",s.get("version").asString(),"editorDeviceId",s.get("editorDeviceId").asString(),"writerEpoch","0","localRevision","0","confirm",true);
        var path="/api/v1/workout-sessions/"+s.get("id").asString()+"/abandon";var first=ok(browser.send("POST",path,JSON.writeValueAsString(body),browser.csrf()));assertThat(ok(browser.send("POST",path,JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(first);assertThat(current().hasActivity()).isFalse();
        assertThat(ok(browser.get("/api/v1/workout-sessions/deload/"+current().id())).get("sessions").size()).isZero();assertThat(detail(s).get("initialPlan")).isEqualTo(initial);assertThat(session(plan).get("status").asString()).isEqualTo("ACTIVE");
    }
    @Test void scheduleReplacesDatesAtomicallyWithoutRemovingSharedRoutine() throws Exception {
        begin(7,1,3);
        var today = todayPlan();
        var next = today.plannedDate().plusDays(1);
        schedule(List.of(assignment(today.plannedDate(), null), assignment(next, today.routineId()),
            assignment(today.plannedDate().plusDays(2),today.routineId())));
        assertThat(current().plans()).noneMatch(plan -> plan.plannedDate().equals(today.plannedDate()));
        assertThat(current().plans()).filteredOn(plan -> plan.routineId().equals(today.routineId())).hasSize(2);
        assertThat(current().routines()).extracting(DeloadPeriodRepository.SavedRoutine::id).contains(today.routineId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dateSwapPreservesActiveOrFinishedWorkoutAndItsOriginalAssignment(boolean finishFirst) throws Exception {
        var period = begin(7);
        var origin = todayPlan();
        var start = session(origin);
        var snapshot = withSets(start, 1);
        if (finishFirst) {
            finish(start, 1, snapshot);
            clock("2026-11-09T03:00:00Z");
        } else {
            ok(save(start, 1, snapshot));
        }
        var before = originals();
        String overviewPath = "/api/v1/statistics/overview?sessionScope=DELOAD&fromDate=2026-11-08&toDateExclusive=2026-11-09";
        var dayBefore = ok(browser.get(overviewPath)).at("/plannedDays/0");
        assertThat(dayBefore.at("/plan/id").asString()).isEqualTo(origin.id().toString());
        var oldPlan = jdbc.queryForMap("SELECT initial_plan,current_plan,planned_date FROM deload_temporary_plans WHERE id=?", origin.id());
        var target = origin.plannedDate().plusDays(2);
        var command = command();
        command.put("swap", true);
        command.put("assignments", List.of(assignment(origin.plannedDate(), null), assignment(target, origin.routineId())));
        var path = PATH + "/" + period.id() + "/schedule";
        var body = JSON.writeValueAsString(command);
        var saved = ok(browser.send("PUT", path, body, browser.csrf()));
        assertThat(ok(browser.send("PUT", path, body, browser.csrf()))).isEqualTo(saved);
        assertThat(originals()).isEqualTo(before);
        assertThat(jdbc.queryForMap("SELECT initial_plan,current_plan,planned_date FROM deload_temporary_plans WHERE id=?", origin.id())).isEqualTo(oldPlan);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM deload_temporary_plans WHERE id=?", Boolean.class, origin.id())).isTrue();
        assertThatThrownBy(() -> jdbc.update("UPDATE deload_temporary_plans SET current_plan='{}'::jsonb WHERE id=?", origin.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        var moved = current().plans().stream().filter(plan -> plan.plannedDate().equals(target)).findFirst().orElseThrow();
        assertThat(moved.id()).isNotEqualTo(origin.id());
        assertThat(moved.routineId()).isEqualTo(origin.routineId());
        assertThat(moved.current()).isEqualTo(origin.current());
        assertThat(moved.plan().weights()).isEqualTo(origin.plan().weights());
        assertThat(detail(start).get("initialPlan")).isEqualTo(start.get("initialPlan"));
        assertThat(ok(browser.get(overviewPath)).at("/plannedDays/0")).isEqualTo(dayBefore);
        if (!finishFirst) finish(start, 2, snapshot);
    }

    @Test void invalidOrStaleDateSwapLeavesBothAssignmentsUntouched() throws Exception {
        var period = begin(7, 2, 4);
        var from = todayPlan();
        var to = period.plans().get(1);
        var path = PATH + "/" + period.id() + "/schedule";
        var command = command();
        command.put("swap", true);
        command.put("assignments", List.of(assignment(from.plannedDate(), to.routineId()), assignment(period.maximumEndDate(), from.routineId())));
        rejected(browser.send("PUT", path, JSON.writeValueAsString(command), browser.csrf()), "DELOAD_DATE_CONFLICT");
        assertThat(current()).isEqualTo(period);

        command.put("assignments", List.of(assignment(from.plannedDate(), to.routineId()), assignment(to.plannedDate(), from.routineId())));
        var body = JSON.writeValueAsString(command);
        // Permit retirement of the two old rows and the first insert. Fail only the second replacement insert.
        jdbc.execute("""
            ALTER TABLE deload_temporary_plans ADD CONSTRAINT fixture_reject_second_swap_insert
            CHECK (period_id <> '%s'::uuid OR planned_date <> '%s'::date OR id = '%s'::uuid) NOT VALID
            """.formatted(period.id(), to.plannedDate(), to.id()));
        try {
            assertThat(browser.send("PUT", path, body, browser.csrf()).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(current()).isEqualTo(period);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_temporary_plans WHERE period_id=?", Integer.class, period.id()))
                    .isEqualTo(period.plans().size());
        } finally {
            jdbc.execute("ALTER TABLE deload_temporary_plans DROP CONSTRAINT fixture_reject_second_swap_insert");
        }
        ok(browser.send("PUT", path, body, browser.csrf()));
        assertThat(current().plans()).hasSize(period.plans().size());
        assertThat(current().plans().stream().filter(plan -> plan.plannedDate().equals(from.plannedDate())).findFirst().orElseThrow().routineId())
                .isEqualTo(to.routineId());
        assertThat(current().plans().stream().filter(plan -> plan.plannedDate().equals(to.plannedDate())).findFirst().orElseThrow().routineId())
                .isEqualTo(from.routineId());
        command.put("requestId", UUID.randomUUID());
        rejected(browser.send("PUT", path, JSON.writeValueAsString(command), browser.csrf()), "DELOAD_PERIOD_VERSION_CONFLICT");
        rejected(browser.send("PUT", PATH + "/" + UUID.randomUUID() + "/schedule", body, browser.csrf()), "DELOAD_PERIOD_NOT_FOUND");
    }

    @Test void startingAndSwappingTheSameDeloadDateSerializeWithoutAbandoningTheSession() throws Exception {
        var period = begin(7);
        var origin = todayPlan();
        var target = origin.plannedDate().plusDays(2);
        var request = command();
        request.put("swap", true);
        request.put("assignments", List.of(assignment(origin.plannedDate(), null), assignment(target, origin.routineId())));
        var id = UUID.randomUUID();
        var start = JSON.writeValueAsString(startBody(origin, id, UUID.randomUUID()));
        var body = JSON.writeValueAsString(request);
        var csrf = browser.csrf();
        var race = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var starting = pool.submit(() -> {
                race.await();
                return browser.send("POST", "/api/v1/workout-sessions/deload", start, csrf);
            });
            var swapping = pool.submit(() -> {
                race.await();
                return browser.send("PUT", PATH + "/" + period.id() + "/schedule", body, csrf);
            });
            race.countDown();
            var response = starting.get(15, TimeUnit.SECONDS);
            ok(swapping.get(15, TimeUnit.SECONDS));
            assertThat(current().plans()).noneMatch(plan -> plan.plannedDate().equals(origin.plannedDate()));
            if (response.statusCode() == 201) {
                var row = jdbc.queryForMap("SELECT status,deload_plan_id,abandoned_at,deleted_at FROM workout_sessions WHERE id=?", id);
                assertThat(row).containsEntry("status", "ACTIVE").containsEntry("deload_plan_id", origin.id())
                        .containsEntry("abandoned_at", null).containsEntry("deleted_at", null);
            } else {
                rejected(response, "DELOAD_PLAN_DELETED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE id=?", Integer.class, id)).isZero();
            }
        }
    }

    @Test void lastThreeDaysPermitNewGenerationUntilThereAreTooFewDates() throws Exception {
        var period = begin(7,1,3,4);
        var path = PATH+"/"+period.id()+"/method";
        clock("2026-11-15T03:00:00Z");
        var day8 = ok(browser.get(path+"/options"));
        assertThat(day8.get("availableDates").size()).isEqualTo(3);
        ok(browser.send("PUT",path,JSON.writeValueAsString(methodCommand("TWO","EQUAL",List.of("2026-11-15","2026-11-17"))),browser.csrf()));
        assertThat(current().plans()).anyMatch(plan -> plan.plannedDate().equals(period.maximumEndDate()));
        clock("2026-11-16T03:00:00Z");
        var day9 = ok(browser.get(path+"/options"));
        assertThat(day9.get("availableDates").size()).isEqualTo(2);
        assertThat(JSON.writeValueAsString(day9)).contains("DELOAD_INSUFFICIENT_DATES");
        clock("2026-11-17T03:00:00Z");
        var day10 = ok(browser.get(path+"/options"));
        assertThat(day10.get("availableDates").size()).isEqualTo(1);
        var invalid = command(); invalid.remove("requestId");
        invalid.put("method","TWO"); invalid.put("split","EQUAL"); invalid.put("dates",List.of("2026-11-17","2026-11-18"));
        rejected(browser.send("POST",path+"/preview",JSON.writeValueAsString(invalid),browser.csrf()),"DELOAD_INSUFFICIENT_DATES");
        clock("2026-11-18T03:00:00Z");
        rejected(browser.get(path+"/options"),"DELOAD_PERIOD_WINDOW_CLOSED");
    }

    @Test void onlyTheActuallyPerformedDateIsProtectedAfterFinish() throws Exception {
        begin(7,1,3,4);
        var plan = todayPlan();
        var session = session(plan);
        var path = PATH+"/"+current().id()+"/method";
        rejected(browser.get(path+"/options"),"DELOAD_METHOD_FROZEN");
        finish(session,1,withSets(session,1));
        assertThat(ok(browser.get(path+"/options")).get("availableDates").toString()).doesNotContain(plan.plannedDate().toString());
        var body = methodCommand("TWO","EQUAL",List.of("2026-11-09","2026-11-11"));
        ok(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()));
        assertThat(todayPlan()).isEqualTo(plan);
        assertThat(detail(session).get("initialPlan")).isEqualTo(session.get("initialPlan"));
        var invalid = command();
        invalid.put("assignments",List.of(assignment(plan.plannedDate(),null)));
        rejected(browser.send("PUT",PATH+"/"+current().id()+"/schedule",JSON.writeValueAsString(invalid),browser.csrf()),"DELOAD_PLAN_FROZEN");
    }

    @Test void emptyFinishAllowsReselectionAndEachNewRequestAddsRoutines() throws Exception {
        var period = begin(7,1,3,4);
        var empty = session(todayPlan());
        finish(empty,1,state(empty));
        var original = originals();
        var path = PATH+"/"+period.id()+"/method";
        var days = List.of("2026-11-08","2026-11-11");
        var request = methodCommand("TWO","EQUAL",days);
        var result = ok(browser.send("PUT",path,JSON.writeValueAsString(request),browser.csrf()));
        assertThat(ok(browser.send("PUT",path,JSON.writeValueAsString(request),browser.csrf()))).isEqualTo(result);
        var first = current();
        assertThat(first.routines()).containsAll(period.routines());
        assertThat(todayPlan().id()).isNotEqualTo(period.plans().stream().filter(plan -> plan.plannedDate().equals(period.startDate())).findFirst().orElseThrow().id());
        ok(browser.send("PUT",path,JSON.writeValueAsString(methodCommand("TWO","EQUAL",days)),browser.csrf()));
        assertThat(current().routines()).containsAll(first.routines()).hasSizeGreaterThan(first.routines().size());
        assertThat(current().source()).isEqualTo(period.source());
        assertThat(detail(empty).get("initialPlan")).isEqualTo(empty.get("initialPlan"));
        assertThat(originals().getFirst()).isEqualTo(original.getFirst());
    }
    Map<String,Object> editBody(DeloadPeriodRepository.SavedPlan plan,String weight) {
        var body=command();var content=plan.current();body.put("name","edited temporary");var items=new ArrayList<Map<String,Object>>();for(var w:content.weights()){var m=new LinkedHashMap<String,Object>();m.put("id",w.id());m.put("standardExerciseId",w.standardExerciseId());m.put("manufacturerId",w.manufacturerId());m.put("loadType",w.loadType());m.put("setCount",4);m.put("minReps",7);m.put("maxReps",11);m.put("initialWeightKg",weight);items.add(m);}body.put("weightPlacements",items);body.put("cardioPlacements",content.cardio().stream().map(c->Map.of("id",c.id(),"plan",c.plan())).toList());return body;
    }
    @Test void temporaryPlanRetainsStoredWeightButRejectsNewUnreviewedPlacement() throws Exception {
        var period = begin(7);
        var plan = todayPlan();
        var existing = plan.current().weights().getFirst();
        jdbc.update("UPDATE standard_exercise SET muscle_targets_reviewed=false WHERE id=?", existing.standardExerciseId());
        var path = PATH + "/" + period.id() + "/routines/" + plan.routineId();
        var body = editBody(plan, "57");
        @SuppressWarnings("unchecked")
        var placements = (List<Map<String, Object>>) body.get("weightPlacements");
        var extra = new LinkedHashMap<>(placements.getFirst());
        extra.put("id", UUID.randomUUID());
        placements.add(extra);
        var response = browser.send("PUT", path, JSON.writeValueAsString(body), browser.csrf());
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("DELOAD_EXERCISE_UNAVAILABLE");
        assertThat(todayPlan()).isEqualTo(plan);

        ok(browser.send("PUT", path, JSON.writeValueAsString(editBody(plan, "57")), browser.csrf()));
        jdbc.update("UPDATE standard_exercise SET is_active=false WHERE id=?", existing.standardExerciseId());
        var started = session(todayPlan());
        assertThat(started.get("initialPlan").get("weightExercises").get(0).get("standardExerciseId").asString())
                .isEqualTo(existing.standardExerciseId().toString());
    }
    @Test void editingCurrentGoalsNeverReappliesReductionOrChangesInitialSource()throws Exception {
        var period=begin(7);var p=todayPlan();var source=p.plan();var body=editBody(p,"57");var path=PATH+"/"+period.id()+"/routines/"+p.routineId();var first=ok(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()));assertThat(ok(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(first);
        p=todayPlan();assertThat(p.current().weights().getFirst().initialWeightKg()).isEqualTo("57");assertThat(p.current().weights().getFirst().setCount()).isEqualTo(4);assertThat(p.plan()).isEqualTo(source);var s=session(p);assertThat(s.get("initialPlan").get("weightExercises").get(0).get("initialWeightKg").asString()).isEqualTo("57");
        ok(browser.send("PUT",path,JSON.writeValueAsString(editBody(p,"60")),browser.csrf()));assertThat(detail(s).get("initialPlan")).isEqualTo(s.get("initialPlan"));
    }
    @Test void positiveCardioEvenWithoutGoalCompletionPermanentlyPreventsAbandonment()throws Exception {
        begin(7);var s=session(todayPlan());var base=state(s);var at=Instant.parse(s.get("startedAt").asString());var result=new WorkoutSnapshotData.Cardio(UUID.randomUUID(),base.appliedPlan().cardioActivities().getFirst().sessionActivityId(),"COMPLETED",at.plusSeconds(60),at.plusSeconds(120),new WorkoutSnapshotData.CardioValue(60000L,60000L,false,null,null));
        var state=new WorkoutSnapshotData.State(base.sessionExercises(),base.appliedPlan(),List.of(),List.of(result),List.of(),List.of(),List.of());finish(s,1,state);assertThat(current().hasActivity()).isTrue();var id=UUID.fromString(s.get("id").asString());
        var patch=Map.of("dataGeneration","0","expectedVersion",detail(s).get("version").asString(),"setCorrections",List.of(),"cardioCorrections",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of(result.id()));ok(browser.send("PATCH","/api/v1/workout-sessions/"+id+"/records",JSON.writeValueAsString(patch),browser.csrf()));
        assertThat(current().hasActivity()).isTrue();assertThat(jdbc.queryForObject("SELECT had_deload_activity FROM workout_sessions WHERE id=?",Boolean.class,id)).isTrue();
        var latest=detail(s);var abandon=Map.of("dataGeneration","0","expectedVersion",latest.get("version").asString(),"editorDeviceId",latest.get("editorDeviceId").asString(),"writerEpoch",latest.get("writerEpoch").asString(),"localRevision",latest.get("localRevision").asString(),"confirm",true);assertThat(browser.send("POST","/api/v1/workout-sessions/"+id+"/abandon",JSON.writeValueAsString(abandon),browser.csrf()).statusCode()).isEqualTo(409);
    }
    @Test void actualDeloadVolumeAndMusclesAreIncludedWhileGeneralPlanningAndG4CandidatesExcludeIt()throws Exception {
        begin(7);var url="/api/v1/statistics/overview?fromDate=2026-11-02&toDateExclusive=2026-11-09";var before=ok(browser.get(url));var s=session(todayPlan());finish(s,1,withSets(s,1));var after=ok(browser.get(url));
        assertThat(new BigDecimal(after.at("/statistics/summary/volumeLoadKg").asString()).subtract(new BigDecimal(before.at("/statistics/summary/volumeLoadKg").asString()))).isEqualByComparingTo("400");
        assertThat(after.at("/actualGroups/byDimension/muscles").valueStream().anyMatch(row -> "1".equals(row.get("participatingSets").asString()))).isTrue();
        var facts=app.getBean(com.overload.overload_server.statistics.StatisticsRepository.class).completionFacts(owner,0,monday,monday.plusDays(7),from,null);assertThat(facts).noneMatch(f->f.id().toString().equals(s.get("id").asString()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND first_session_id=?",Integer.class,owner,UUID.fromString(s.get("id").asString()))).isZero();
        var candidates="/api/v1/statistics/performed-exercises?fromDate=2026-11-08&toDateExclusive=2026-11-09";
        assertThat(ok(browser.get(candidates)).get("items").size()).isEqualTo(1);
        assertThat(ok(browser.get(candidates+"&sessionScope=GENERAL")).get("items").size()).isZero();
    }
    @Test void completionNoticeIsClaimedOnceAcrossLoginsWithoutChangingPeriodVersion() throws Exception {
        begin(7);
        var period=current();
        String path="/api/v1/deload-periods/"+period.id()+"/completion-notice";
        var request=Map.of("dataGeneration","0","requestId",UUID.randomUUID());
        var raw=JSON.writeValueAsString(request);
        assertThat(ok(browser.send("POST",path,raw,browser.csrf())).get("show").asBoolean()).isFalse();
        clock("2026-11-15T03:00:00Z");
        assertThat(browser.send("POST",path,raw,null).statusCode()).isEqualTo(403);
        assertThat(ok(browser.send("POST",path,raw,browser.csrf())).get("show").asBoolean()).isTrue();
        assertThat(ok(browser.send("POST",path,raw,browser.csrf())).get("show").asBoolean()).isTrue();
        try(var another=new Browser()) {
            assertThat(another.send("POST","/__test__/login?userId="+owner,null,another.csrf()).statusCode()).isEqualTo(204);
            var other=JSON.writeValueAsString(Map.of("dataGeneration","0","requestId",UUID.randomUUID()));
            assertThat(ok(another.send("POST",path,other,another.csrf())).get("show").asBoolean()).isFalse();
        }
        assertThat(current().version()).isEqualTo(period.version());
        assertThat(browser.send("POST",path,raw.replace("\"0\"","\"1\""),browser.csrf()).statusCode()).isEqualTo(409);
    }
    @Test void recentWeightRepetitionsAndCardioUseTheLastGeneralSessionWhenDeloadIsNewer() throws Exception {
        var routine = planRoutine();
        schedule(routine, 7, 1);
        var start = Map.of("id", UUID.randomUUID(), "dataGeneration", "0", "routineId", routine,
                "editorDeviceId", UUID.randomUUID(), "startedAt", EmailOtpFixtures.CLOCK.instant(),
                "workoutDate", "2026-11-08", "startedTimeZone", "Asia/Seoul");
        var response = browser.send("POST", "/api/v1/workout-sessions", JSON.writeValueAsString(start), browser.csrf());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        var normal = JSON.readTree(response.body());
        finish(normal, 1, withCardioAndWeights(normal, "2"));

        clock("2026-11-09T03:00:00Z");
        var period = start(new Choice(Method.KEEP, Split.ORIGINAL, List.of())).period();
        var plan = period.plans().stream().filter(p -> p.plannedDate().equals(LocalDate.of(2026, 11, 9))).findFirst().orElseThrow();
        var deload = session(plan);
        ok(finishAt(deload, 1, withCardioAndWeights(deload, "1"), "2026-11-09T03:03:00Z"));
        var initial = JSON.treeToValue(normal.get("initialPlan"), InitialPlan.class);
        var weight = initial.weightExercises().getFirst();
        var lookup = new LinkedHashMap<String, Object>(Map.of("key", "weight", "standardExerciseId", weight.standardExerciseId(),
                "loadType", weight.loadType(), "sourcePlacementId", weight.sourcePlacementId()));
        lookup.put("manufacturerId", weight.manufacturerId());
        var recentWeight = ok(browser.send("POST", "/api/v1/workout-sessions/recent-performance/lookup",
                JSON.writeValueAsString(Map.of("items", List.of(lookup))), browser.csrf()));
        assertThat(recentWeight.at("/items/0/latestWeight/sessionId")).isEqualTo(normal.get("id"));
        assertThat(recentWeight.at("/items/0/previousRepetitions/sessionId")).isEqualTo(normal.get("id"));
        var cardio = initial.cardioActivities().getFirst().plan();
        var recentCardio = ok(browser.send("POST", "/api/v1/workout-sessions/recent-cardio/lookup",
                JSON.writeValueAsString(Map.of("items", List.of(Map.of("key", "cardio", "standardExerciseId", cardio.standardExerciseId(),
                        "activityId", cardio.activityId(), "kind", cardio.kind())))), browser.csrf()));
        assertThat(recentCardio.at("/items/0/previous/distanceKm").asString()).isEqualTo("2");
        assertThat(ok(browser.get("/api/v1/workout-sessions/deload/" + period.id())).at("/sessions/0/id")).isEqualTo(deload.get("id"));
    }

    private WorkoutSnapshotData.State withCardioAndWeights(JsonNode workout, String distance) {
        var base = withSets(workout, 1);
        var startedAt = Instant.parse(workout.get("startedAt").asString());
        var cardio = new WorkoutSnapshotData.Cardio(UUID.randomUUID(), base.appliedPlan().cardioActivities().getFirst().sessionActivityId(),
                "COMPLETED", startedAt.plusSeconds(60), startedAt.plusSeconds(120),
                new WorkoutSnapshotData.CardioValue(60000L, 60000L, false, distance, 120));
        return new WorkoutSnapshotData.State(base.sessionExercises(), base.appliedPlan(), base.performedSets(),
                List.of(cardio), List.of(), List.of(), List.of());
    }
    @Test void snapshotFailureRollsBackBothActualMarkerAndPartialWrites()throws Exception {
        begin(7);var s=session(todayPlan());var valid=withSets(s,1);var invalid=saveBody(s,1,valid);invalid.put("endedAt",Instant.parse(s.get("startedAt").asString()).plusSeconds(30));
        assertThat(browser.send("POST","/api/v1/workout-sessions/"+s.get("id").asString()+"/finish",JSON.writeValueAsString(invalid),browser.csrf()).statusCode()).isEqualTo(422);assertThat(current().hasActivity()).isFalse();assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=?",Integer.class,UUID.fromString(s.get("id").asString()))).isZero();assertThat(detail(s).get("localRevision").asString()).isEqualTo("0");
        ok(save(s,1,valid));assertThat(current().hasActivity()).isTrue();
    }
    @Test void approvalsAreRejectedAtSnapshotClosedResolutionAndDatabaseBoundaries()throws Exception {
        begin(7);var s=session(todayPlan());var base=withSets(s,1);var approval=new WorkoutSnapshotData.Approval(UUID.randomUUID(),base.performedSets().getFirst().sessionExerciseId(),1,null,0,"50","60",Instant.parse(s.get("startedAt").asString()));var state=new WorkoutSnapshotData.State(base.sessionExercises(),base.appliedPlan(),base.performedSets(),List.of(),List.of(),List.of(),List.of(approval));assertThat(save(s,1,state).statusCode()).isEqualTo(409);assertThat(current().hasActivity()).isFalse();
        finish(s,1,base);var body=new LinkedHashMap<String,Object>(Map.of("dataGeneration","0","expectedVersion",detail(s).get("version").asString(),"sessionExerciseId",approval.sessionExerciseId(),"pendingRequestIds",List.of(approval.id()),"decision","KEEP_CURRENT","occurredAt","2026-11-08T03:03:00Z"));body.put("newApprovalRequest",null);body.put("expectedApprovalEventId",null);var rejected=browser.send("POST","/api/v1/workout-sessions/"+s.get("id").asString()+"/closed-approval-resolutions",JSON.writeValueAsString(body),browser.csrf());assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(409);assertThat(JSON.readTree(rejected.body()).get("code").asString()).isEqualTo("DELOAD_APPROVAL_FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM session_weight_approval_requests WHERE session_id=?",Integer.class,UUID.fromString(s.get("id").asString()))).isZero();
        assertThatThrownBy(()->jdbc.update("INSERT INTO session_weight_approval_requests(id,session_id,session_exercise_id,sequence,expected_routine_version,previous_weight,next_weight,occurred_at,status,reason) VALUES (?,?,?,1,0,50,60,now(),'PENDING','FIXTURE')",UUID.randomUUID(),UUID.fromString(s.get("id").asString()),approval.sessionExerciseId())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void staleAndForeignPlanVersionsCannotStartAndMidnightChangesTheScheduledDate()throws Exception {
        begin(7,1);var p=todayPlan();var body=new LinkedHashMap<>(startBody(p,UUID.randomUUID(),UUID.randomUUID()));body.put("expectedPlanVersion","9");assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),browser.csrf()).statusCode()).isEqualTo(409);
        body.put("expectedPlanVersion",p.version());body.put("dataGeneration","1");assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),browser.csrf()).statusCode()).isEqualTo(409);
        try(var other=new Browser()){other.login();assertThat(other.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(startBody(p,UUID.randomUUID(),UUID.randomUUID())),other.csrf()).statusCode()).isEqualTo(409);assertThat(other.get("/api/v1/workout-sessions/deload/"+current().id()).statusCode()).isEqualTo(404);}
        clock("2026-11-08T15:00:00Z");body=new LinkedHashMap<>(startBody(p,UUID.randomUUID(),UUID.randomUUID()));assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),browser.csrf()).statusCode()).isEqualTo(409);
    }
    @Test void startedSnapshotAndPlanEditRacesNeverChangeTheFrozenSessionPlan()throws Exception {
        begin(7);var p=todayPlan();var version=p.version();var gate=new CountDownLatch(1);var body=editBody(p,"57");var token=browser.csrf();var startBody=startBody(p,UUID.randomUUID(),UUID.randomUUID());
        try(var pool=Executors.newFixedThreadPool(2)){var a=pool.submit(()->{gate.await();return browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(startBody),token);});var b=pool.submit(()->{gate.await();return browser.send("PUT",PATH+"/"+current().id()+"/routines/"+p.routineId(),JSON.writeValueAsString(body),token);});gate.countDown();var started=a.get(15,TimeUnit.SECONDS);var edited=b.get(15,TimeUnit.SECONDS);assertThat(started.statusCode()).as(started.body()).isIn(201,409);assertThat(edited.statusCode()).as(edited.body()).isIn(200,409);assertThat(edited.statusCode()).isEqualTo(200);if(started.statusCode()==201){var s=JSON.readTree(started.body());ok(save(s,1,withSets(s,1)));assertThat(detail(s).get("initialPlan")).isEqualTo(s.get("initialPlan"));}else assertThat(todayPlan().version()).isNotEqualTo(version);}
    }
    @Test void compressedSessionSealsSeveralRealRoutineOriginsWithoutCreatingFakeRoutines()throws Exception {
        weight(2,1,1);var routines=List.of(planRoutine(),planRoutine(),planRoutine(),planRoutine());var assignments=new ArrayList<WeeklySchedule.Assignment>();int[] days={1,2,3,7};for(int i=0;i<4;i++)assignments.add(new WeeklySchedule.Assignment(days[i],routines.get(i)));
        saveSourcePreset(assignments);
        jdbc.update("INSERT INTO weekly_schedule_versions(user_id,data_generation,version,recorded_at,effective_from,time_zone,assignments) VALUES (?,0,1,?,?,'Asia/Seoul',?::jsonb)",owner,Timestamp.from(EmailOtpFixtures.CLOCK.instant()),monday,JSON.writeValueAsString(assignments));jdbc.update("INSERT INTO workout_calendar_control VALUES (?,0,'Asia/Seoul',1,?,?)",owner,monday,monday.minusDays(1));
        var count=jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id=?",Integer.class,owner);start(new Choice(Method.TWO,Split.EQUAL,List.of()));var s=session(todayPlan());var origins=s.get("initialPlan").get("deloadOrigin").get("initialSource").get("weights");var ids=new HashSet<String>();origins.forEach(w->ids.add(w.get("sourceRoutineId").asString()));assertThat(ids).hasSize(2);assertThat(jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id=?",Integer.class,owner)).isEqualTo(count);assertThat(s.get("initialPlan").get("routineId").isNull()).isTrue();
    }
    @Test void autoCloseAndTakeoverReuseWriterEpochAndPreserveSavedState()throws Exception {
        begin(7);var s=session(todayPlan());var oldState=withSets(s,1);var newDevice=UUID.randomUUID();var takeover=ok(browser.send("POST","/api/v1/workout-sessions/"+s.get("id").asString()+"/takeover",JSON.writeValueAsString(Map.of("dataGeneration","0","editorDeviceId",newDevice,"expectedWriterEpoch","0")),browser.csrf()));assertThat(takeover.get("writerEpoch").asString()).isEqualTo("1");assertThat(save(s,1,oldState).statusCode()).isEqualTo(409);ok(save(takeover,1,withSets(takeover,1)));
        clock("2026-11-09T04:00:00Z");
        var closed=detail(takeover);
        assertThat(closed.get("status").asString()).isEqualTo("AUTO_CLOSED");
        assertThat(detail(s).get("writerEpoch").asString()).isEqualTo("1");
    }
    @Test void startAndPlanCommandsEnforceAuthenticationCsrfStrictFieldsAndGeneration()throws Exception {
        begin(7);var plan=todayPlan();var body=startBody(plan,UUID.randomUUID(),UUID.randomUUID());try(var fresh=new Browser()){assertThat(fresh.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),fresh.csrf()).statusCode()).isEqualTo(401);}
        assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(body),null).statusCode()).isEqualTo(403);
        var bad=new LinkedHashMap<>(body);bad.put("periodId",current().id());assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(bad),browser.csrf()).statusCode()).isEqualTo(400);assertThat(browser.send("POST","/api/v1/workout-sessions/deload?userId="+owner,JSON.writeValueAsString(body),browser.csrf()).statusCode()).isEqualTo(400);
        var delete=command();delete.put("dataGeneration","1");assertThat(browser.send("DELETE",PATH+"/"+current().id()+"/routines/"+plan.routineId(),JSON.writeValueAsString(delete),browser.csrf()).statusCode()).isEqualTo(409);
    }
    @Test void assignmentReplayDoesNotOverwriteLaterChanges() throws Exception {
        begin(7,1);
        var plan = todayPlan();
        var body = command();
        body.put("assignments",List.of(assignment(plan.plannedDate().plusDays(2),plan.routineId())));
        var path = PATH+"/"+current().id()+"/schedule";
        var first = ok(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()));
        assertThat(ok(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(first);
        schedule(List.of(assignment(plan.plannedDate().plusDays(2),null)));
        rejected(browser.send("PUT",path,JSON.writeValueAsString(body),browser.csrf()),"DELOAD_PERIOD_VERSION_CONFLICT");
    }

    @Test void anEmptyFinishedSessionCanBeAbandonedWithoutChangingSealedFinishFacts()throws Exception {
        begin(7);var s=session(todayPlan());finish(s,1,state(s));var sealed=detail(s);abandon(s);var after=detail(s);for(String field:List.of("initialPlan","endedAt","closedAt","completionAssessment","status"))assertThat(after.get(field)).as(field).isEqualTo(sealed.get(field));assertThat(current().hasActivity()).isFalse();
    }
    @Test void splitOptionsCombineOriginalAndRemainingDateRequirements() throws Exception {
        var period = begin(7,1);
        var options = PATH+"/"+period.id()+"/method/options";
        assertThat(ok(browser.get(options)).get("options").toString()).doesNotContain("\"THREE\"","\"TWO\"");
        clock("2026-11-14T03:00:00Z");
        assertThat(ok(browser.get(options)).get("availableDates").size()).isEqualTo(1);
    }

    private DeloadPeriodLifecycle lifecycle() {
        return app.getBean(DeloadPeriodLifecycle.class);
    }
    private HttpResponse<String> end(DeloadPeriodRepository.Stored period, String operation) throws Exception {
        var body=Map.of("dataGeneration","0","expectedVersion",period.version(),"requestId",UUID.randomUUID());
        return browser.send("POST",PATH+"/"+period.id()+"/"+operation,JSON.writeValueAsString(body),browser.csrf());
    }
    private void rejected(HttpResponse<String> response,String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }

    @Test void noActivityCancellationCleansClosedSessionsAndPreservesSealedFinishAndRetry() throws Exception {
        begin(7);
        var period=current();
        var workout=session(todayPlan());
        rejected(end(period,"cancel"),"ACTIVE_SESSION_EXISTS");
        rejected(end(period,"complete"),"ACTIVE_SESSION_EXISTS");
        finish(workout,1,state(workout));
        var sealed = detail(workout);
        var cancelPath = PATH + "/" + period.id() + "/cancel";
        var cancel = JSON.writeValueAsString(Map.of("dataGeneration", "0", "expectedVersion", period.version(), "requestId", UUID.randomUUID()));
        var cancelled = ok(browser.send("POST", cancelPath, cancel, browser.csrf()));
        assertThat(cancelled.at("/period/status").asString()).isEqualTo("CANCELLED");
        assertThat(ok(browser.send("POST", cancelPath, cancel, browser.csrf()))).isEqualTo(cancelled);
        var cleaned = detail(workout);
        for (String field : List.of("initialPlan", "status", "endedAt", "closedAt", "completionAssessment")) {
            assertThat(cleaned.get(field)).as(field).isEqualTo(sealed.get(field));
        }
        assertThat(cleaned.get("deletedAt").isNull()).isFalse();
        assertThat(ok(finishAt(workout, 1, state(workout), "2026-11-08T03:03:00Z")).get("duplicate").asBoolean()).isTrue();
        assertThat(ok(browser.get("/api/v1/workout-sessions/deload/" + period.id())).get("sessions").size()).isZero();
        var routine=period.source().days().getFirst().routine().id();
        var body=Map.of("id",UUID.randomUUID(),"dataGeneration","0","routineId",routine,"editorDeviceId",UUID.randomUUID(),
            "startedAt",EmailOtpFixtures.CLOCK.instant().toString(),"workoutDate","2026-11-08","startedTimeZone","Asia/Seoul");
        var normal=browser.send("POST","/api/v1/workout-sessions",JSON.writeValueAsString(body),browser.csrf());
        assertThat(normal.statusCode()).as(normal.body()).isEqualTo(201);
    }

    @Test void internalReviewCanStartAgainWithoutRecentOrPostCompletionActivity() throws Exception {
        var transaction = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
        var internal = transaction.execute(tx -> BaselineAccountFixture.provisionInternal(app)).id();
        DeloadScenarioClock.bindNewAccount(app.getBean(DeloadAnalysisRepository.class), internal);
        var normal = ok(browser.get(PATH + "/eligibility")).get("eligibility");
        assertThat(normal.get("eligible").asBoolean()).isFalse();
        assertThat(normal.get("reasons").toString()).contains("RECENT_GENERAL_ACTIVITY_REQUIRED");
        var choice = new LinkedHashMap<String,Object>(Map.of("dataGeneration", "0", "method", "REST", "split", "REST", "dates", List.of()));
        var ordinaryPreview = ok(browser.send("POST", PATH+"/preview", JSON.writeValueAsString(choice), browser.csrf()));
        var denied = new LinkedHashMap<>(choice);
        denied.put("previewToken", ordinaryPreview.get("previewToken").asString());
        denied.put("requestId", UUID.randomUUID());
        rejected(browser.send("POST", PATH, JSON.writeValueAsString(denied), browser.csrf()), "DELOAD_NOT_ELIGIBLE");
        try (var developer = new Browser()) {
            developer.loginFixed(InternalTestAccount.EMAIL, FIXTURE_INTERNAL_CODE);
            assertThat(ok(developer.get("/api/v1/auth/session")).path("tier").asString()).isEqualTo("TEST");
            var deniedVideo = developer.get("/api/v1/standard-exercises/demo-video");
            assertThat(deniedVideo.statusCode()).isEqualTo(403);
            assertThat(JSON.readTree(deniedVideo.body()).path("code").asString()).isEqualTo("EXERCISE_VIDEO_PLUS_REQUIRED");
            var first = startWithoutActivity(developer, choice, true);
            var path = PATH + "/" + first.get("id").asString() + "/complete";
            var command = Map.of("dataGeneration", "0", "expectedVersion", first.get("version").asString(), "requestId", UUID.randomUUID());
            assertThat(ok(developer.send("POST", path, JSON.writeValueAsString(command), developer.csrf())).at("/period/status").asString()).isEqualTo("COMPLETED");
            startWithoutActivity(developer, choice, false);
        }
    }

    private JsonNode startWithoutActivity(Browser browser, Map<String,Object> choice, boolean first) throws Exception {
        var eligibility = ok(browser.get(PATH + "/eligibility")).get("eligibility");
        assertThat(eligibility.get("recentActual").asBoolean()).isFalse();
        assertThat(eligibility.get("afterPreviousCompletion").asBoolean()).isEqualTo(first);
        assertThat(eligibility.get("eligible").asBoolean()).isTrue();
        var preview = ok(browser.send("POST", PATH+"/preview", JSON.writeValueAsString(choice), browser.csrf()));
        assertThat(preview.get("eligibility")).isEqualTo(eligibility);
        var request = new LinkedHashMap<>(choice);
        request.put("previewToken", preview.get("previewToken").asString());
        request.put("requestId", UUID.randomUUID());
        var period = ok(browser.send("POST", PATH, JSON.writeValueAsString(request), browser.csrf())).get("period");
        assertThat(ok(browser.send("POST", PATH, JSON.writeValueAsString(request), browser.csrf())).get("period")).isEqualTo(period);
        request.put("requestId", UUID.randomUUID());
        rejected(browser.send("POST", PATH, JSON.writeValueAsString(request), browser.csrf()), "DELOAD_ACTIVE_PERIOD");
        return period;
    }

    private static final String DEMO_LOGIN = "/api/v1/auth/public-demo/login";

    @Test void publicDemoLoginRequiresCsrfAndReservedAccountWithoutIssuingOtp() throws Exception {
        var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        var demo = tx.execute(status -> BaselineAccountFixture.lockPublicDemo(app, 0));
        var sender = app.getBean(EmailOtpFixtures.FakeSender.class);
        var messages = sender.messages.size();
        int challenges = jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Integer.class);
        var body = JSON.writeValueAsString(Map.of("email", PublicDemoAccount.EMAIL));
        try (var first = new Browser(); var second = new Browser()) {
            assertThat(first.send("POST", DEMO_LOGIN, body, null).statusCode()).isEqualTo(401);
            assertThat(first.send("POST", DEMO_LOGIN, "{\"email\":\"ordinary@example.test\"}", first.csrf()).statusCode()).isEqualTo(403);
            assertThat(first.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
            assertThat(first.send("POST", "/api/v1/auth/email-otp/request", body, first.csrf()).statusCode()).isEqualTo(503);
            var oldCookie = first.client.cookieHandler().orElseThrow();
            var oldId = ((CookieManager) oldCookie).getCookieStore().getCookies().getFirst().getValue();
            assertThat(first.loginAsPublicDemo()).isNotEqualTo(second.loginAsPublicDemo());
            var newId = ((CookieManager) oldCookie).getCookieStore().getCookies().getFirst().getValue();
            assertThat(newId).isNotEqualTo(oldId);
            assertThat(ok(first.get("/api/v1/auth/session")).get("userId").asString()).isEqualTo(demo.id().toString());
            assertThat(first.send("POST", DEMO_LOGIN, body, first.csrf()).statusCode()).isEqualTo(409);
            assertThat(first.send("POST", "/api/v1/auth/reauth/email/request", "{}", first.csrf()).statusCode()).isEqualTo(403);
        }
        assertThat(sender.messages).hasSize(messages);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Integer.class)).isEqualTo(challenges);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities WHERE provider='email' AND user_id=?", Integer.class, demo.id())).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM spring_session_attributes a JOIN spring_session s ON a.session_primary_id=s.primary_id
                WHERE s.principal_name=? AND a.attribute_name=?
                """, Integer.class, demo.id().toString(), com.overload.overload_server.security.EmailOwnershipProof.ATTRIBUTE)).isZero();
        // Only visitors of the same address share the limit.
        var bucket = "UPDATE email_otp_rate_limits SET hits=? WHERE purpose='LOGIN' AND bucket_key=encode(sha256(convert_to('public-demo-verify-ip', 'UTF8') || '\\x00'::bytea || convert_to(?, 'UTF8')), 'hex')";
        assertThat(jdbc.update(bucket, 20, "203.0.113.7")).isZero();
        assertThat(jdbc.update(bucket, 20, "127.0.0.1")).isOne();
        try (var limited = new Browser()) {
            var rejected = limited.send("POST", DEMO_LOGIN, body, limited.csrf());
            assertThat(rejected.statusCode()).isEqualTo(429);
            assertThat(rejected.headers().firstValue("Retry-After")).hasValue("900");
            assertThat(limited.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
        }
    }

    @Test void publicDemoActivityOnlyRenewsItsOwnIdleWindowAndNeverAbsoluteDeadline() throws Exception {
        var tx = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
        tx.executeWithoutResult(status -> BaselineAccountFixture.lockPublicDemo(app, 0));
        try (var first = new Browser(); var other = new Browser()) {
            var firstDevice = first.loginAsPublicDemo();
            var otherDevice = other.loginAsPublicDemo();
            var activity = "/api/v1/auth/public-demo/activity";
            var body = JSON.writeValueAsString(Map.of("deviceId", firstDevice));
            assertThat(first.send("POST", activity, body, null).statusCode()).isEqualTo(403);
            var started = EmailOtpFixtures.CLOCK.instant();
            var session = ok(first.get("/api/v1/auth/session"));
            assertThat(Instant.parse(session.get("absoluteExpiresAt").asString())).isEqualTo(started.plus(Duration.ofHours(2)));
            assertThat(Instant.parse(session.get("idleExpiresAt").asString())).isEqualTo(started.plus(Duration.ofMinutes(30)));
            clock(started.plusSeconds(1799).toString());
            assertThat(ok(first.get("/api/v1/auth/session")).get("idleExpiresAt")).isEqualTo(session.get("idleExpiresAt"));
            assertThat(ok(first.send("POST", activity, body, first.csrf())).get("idleExpiresAt").asString())
                    .isEqualTo(started.plusSeconds(3599).toString());
            clock(started.plusSeconds(1800).toString());
            assertThat(other.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
            assertThat(first.get("/api/v1/auth/session").statusCode()).isEqualTo(200);
            assertThat(first.send("POST", activity, JSON.writeValueAsString(Map.of("deviceId", otherDevice)), first.csrf()).statusCode()).isEqualTo(401);
            for (long offset : List.of(3500L, 5200L, 6900L)) {
                clock(started.plusSeconds(offset).toString());
                assertThat(first.send("POST", activity, body, first.csrf()).statusCode()).isEqualTo(200);
            }
            clock(started.plusSeconds(7199).toString());
            assertThat(first.get("/api/v1/auth/session").statusCode()).isEqualTo(200);
            clock(started.plusSeconds(7200).toString());
            assertThat(first.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
            assertThat(first.loginAsPublicDemo()).isNotEqualTo(firstDevice);
            assertThat(browser.get("/api/v1/auth/session").statusCode()).isEqualTo(200);
        }
    }

    @Test void publicSessionsCanManageDeloadWithoutOtherLoginControlAndRestoreRejectsOldWrites() throws Exception {
        var transaction = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
        owner = transaction.execute(tx -> BaselineAccountFixture.lockPublicDemo(app, 0)).id();
        assertThat(owner).isEqualTo(PublicDemoAccount.ID);
        DeloadScenarioClock.bindNewAccount(app.getBean(DeloadAnalysisRepository.class), owner);
        try (var writer = new Browser(); var other = new Browser()) {
            var otherDevice = other.loginAsPublicDemo();
            clock("2026-11-08T03:00:10Z");
            var device = writer.loginAsPublicDemo();
            assertThat(otherDevice).isNotEqualTo(device);
            var deniedVideo = writer.get("/api/v1/standard-exercises/" + UUID.randomUUID() + "/demo-video");
            assertThat(deniedVideo.statusCode()).isEqualTo(403);
            assertThat(JSON.readTree(deniedVideo.body()).path("code").asString()).isEqualTo("EXERCISE_VIDEO_PLUS_REQUIRED");
            var fresh = ok(writer.get(PATH + "/eligibility")).get("eligibility");
            assertThat(fresh.get("recentActual").asBoolean()).isFalse();
            assertThat(fresh.get("eligible").asBoolean()).isTrue();
            var analysis = ok(writer.get("/api/v1/deload-analysis"));
            var toggle = Map.of("dataGeneration","0","expectedVersion",analysis.get("version").asString(),"enabled",false,"timeZone","Asia/Seoul");
            assertThat(ok(writer.send("PUT", "/api/v1/deload-analysis/settings", JSON.writeValueAsString(toggle), writer.csrf()))
                    .get("enabled").asBoolean()).isFalse();
            var period = begin(7, 1);
            var today = todayPlan();
            var tomorrow = period.plans().stream().filter(p -> !p.id().equals(today.id())).findFirst().orElseThrow();
            var remove = JSON.writeValueAsString(command());
            var planPath = PATH + "/" + period.id() + "/routines/" + tomorrow.routineId();
            var removed = ok(other.send("DELETE", planPath, remove, other.csrf()));
            assertThat(removed.at("/period/plans").size()).isEqualTo(1);
            assertThat(ok(other.send("DELETE", planPath, remove, other.csrf()))).isEqualTo(removed);

            var start = startBody(today, UUID.randomUUID(), device);
            var started = writer.send("POST", "/api/v1/workout-sessions/deload", JSON.writeValueAsString(start), writer.csrf());
            assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
            var session = JSON.readTree(started.body());
            var sessionPath = "/api/v1/workout-sessions/" + session.get("id").asString();
            var abandon = JSON.writeValueAsString(Map.of("dataGeneration", "0", "expectedVersion", session.get("version").asString(),
                    "editorDeviceId", device, "writerEpoch", "0", "localRevision", "0", "confirm", true));
            assertThat(other.send("DELETE", sessionPath, "{}", other.csrf()).statusCode()).isEqualTo(403);
            assertThat(other.send("POST", sessionPath + "/takeover", "{}", other.csrf()).statusCode()).isEqualTo(403);
            assertThat(writer.send("POST", "/api/v1/account/workout-reset", "{}", writer.csrf()).statusCode()).isEqualTo(403);
            assertThat(writer.send("DELETE", "/api/v1/account", "{}", writer.csrf()).statusCode()).isEqualTo(403);
            rejected(other.send("POST", sessionPath + "/abandon", abandon, other.csrf()), "EDITOR_OWNERSHIP_LOST");
            var cancelPath = PATH + "/" + period.id() + "/cancel";
            var cancel = JSON.writeValueAsString(command());
            rejected(other.send("POST", cancelPath, cancel, other.csrf()), "ACTIVE_SESSION_EXISTS");
            assertThat(ok(writer.send("POST", sessionPath + "/abandon", abandon, writer.csrf())).get("status").asString()).isEqualTo("AUTO_CLOSED");

            var again = startBody(today, UUID.randomUUID(), device);
            var second = writer.send("POST", "/api/v1/workout-sessions/deload", JSON.writeValueAsString(again), writer.csrf());
            assertThat(second.statusCode()).as(second.body()).isEqualTo(201);
            clock("2026-11-08T03:29:59Z");
            rejected(other.send("POST", cancelPath, cancel, other.csrf()), "ACTIVE_SESSION_EXISTS");
            clock("2026-11-08T03:30:00Z");
            assertThat(other.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
            var expiredPath = "/api/v1/workout-sessions/" + again.get("id");
            // The expired observer must not close the current writer's exercise.
            assertThat(ok(writer.get(expiredPath)).get("status").asString()).isEqualTo("ACTIVE");
            assertThat(other.loginAsPublicDemo()).isNotEqualTo(otherDevice);
            // The editor stays signed in past the idle limit while its workout is ACTIVE.
            clock("2026-11-08T03:45:00Z");
            var working = ok(writer.get("/api/v1/auth/session"));
            assertThat(working.get("idleExpiresAt").asString()).isEqualTo("2026-11-08T05:00:10Z");
            assertThat(working.get("absoluteExpiresAt")).isEqualTo(working.get("idleExpiresAt"));
            var activity = JSON.writeValueAsString(Map.of("deviceId", device));
            assertThat(writer.send("POST", "/api/v1/auth/public-demo/activity", activity, writer.csrf()).statusCode()).isEqualTo(200);
            assertThat(ok(writer.get(expiredPath)).get("status").asString()).isEqualTo("ACTIVE");
            rejected(other.send("POST", cancelPath, cancel, other.csrf()), "ACTIVE_SESSION_EXISTS");
            clock("2026-11-08T05:00:09Z");
            assertThat(ok(writer.get(expiredPath)).get("status").asString()).isEqualTo("ACTIVE");
            clock("2026-11-08T05:00:10Z");
            assertThat(writer.get("/api/v1/auth/session").statusCode()).isEqualTo(401);
            other.loginAsPublicDemo();
            assertThat(ok(other.get(expiredPath)).get("status").asString()).isEqualTo("AUTO_CLOSED");
            assertThat(ok(other.send("POST", cancelPath, cancel, other.csrf())).at("/period/status").asString()).isEqualTo("CANCELLED");
            assertThat(ok(other.get(expiredPath)).get("deletedAt").isNull()).isFalse();

            var newDevice = writer.loginAsPublicDemo();
            assertThat(newDevice).isNotEqualTo(device);
            var keep = new LinkedHashMap<String,Object>(Map.of("dataGeneration","0","method","KEEP","split","ORIGINAL","dates",List.of()));
            var preview = ok(writer.send("POST",PATH+"/preview",JSON.writeValueAsString(keep),writer.csrf()));
            keep.put("previewToken",preview.get("previewToken").asString());
            keep.put("requestId",UUID.randomUUID());
            var nextPeriod = ok(writer.send("POST",PATH,JSON.writeValueAsString(keep),writer.csrf())).at("/period/id").asString();
            var exerciseResponse = writer.send("POST","/api/v1/workout-sessions/deload",
                    JSON.writeValueAsString(startBody(todayPlan(),UUID.randomUUID(),newDevice)),writer.csrf());
            assertThat(exerciseResponse.statusCode()).as(exerciseResponse.body()).isEqualTo(201);
            var performedSession = JSON.readTree(exerciseResponse.body());
            // Finishing after a long quiet exercise leaves a full idle window for its summary.
            clock("2026-11-08T05:36:00Z");
            other.loginAsPublicDemo();
            var actual = saveBody(performedSession,1,withSets(performedSession,1));
            actual.put("endedAt",EmailOtpFixtures.CLOCK.instant());
            var finished = ok(writer.send("POST","/api/v1/workout-sessions/"+performedSession.get("id").asString()+"/finish",
                    JSON.writeValueAsString(actual),writer.csrf()));
            assertThat(finished.get("approvalResults").size()).isZero();
            assertThat(ok(writer.get("/api/v1/auth/session")).get("idleExpiresAt").asString()).isEqualTo("2026-11-08T06:06:00Z");
            var completed = ok(writer.send("POST",PATH+"/"+nextPeriod+"/complete",JSON.writeValueAsString(command()),writer.csrf()));
            assertThat(completed.at("/period/status").asString()).isEqualTo("COMPLETED");
            var priorVersion = completed.at("/period/version").asString();
            var returnPath = PATH + "/" + nextPeriod + "/return-to-general";
            var returnBody = "{\"dataGeneration\":\"0\"}";
            assertThat(ok(other.send("PUT", returnPath, returnBody, other.csrf())).at("/period/returnedToGeneral").asBoolean()).isTrue();
            assertThat(ok(writer.get(PATH + "/current")).at("/period/returnedToGeneral").asBoolean()).isTrue();
            assertThat(other.send("DELETE", sessionPath, "{}", other.csrf()).statusCode()).isEqualTo(403);
            var restored = transaction.execute(tx -> BaselineAccountFixture.reset(app, BaselineAccountFixture.lockPublicDemo(app, 0)));
            assertThat(restored.dataGeneration()).isEqualTo(1);
            for (String table : List.of("deload_periods", "deload_temporary_plans", "workout_sessions", "deload_analysis_versions")) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=? AND data_generation=0",
                        Integer.class, owner)).as(table).isZero();
            }
            assertThat(ok(writer.get(PATH + "/current")).get("period").isNull()).isTrue();
            var resetAnalysis = ok(writer.get("/api/v1/deload-analysis"));
            assertThat(resetAnalysis.get("enabled").asBoolean()).isTrue();
            assertThat(resetAnalysis.get("dataGeneration").asString()).isEqualTo("1");
            assertThat(resetAnalysis.get("epoch").asString()).isEqualTo("0");
            assertThat(resetAnalysis.at("/displayWeeks/numerator").asString()).isEqualTo("6");
            assertThat(resetAnalysis.at("/displayWeeks/denominator").asString()).isEqualTo("1");
            assertThat(resetAnalysis.get("confirmedWeeks").isNull()).isTrue();
            assertThat(resetAnalysis.get("recommendationReady").asBoolean()).isFalse();
            rejected(writer.send("POST", sessionPath + "/abandon", abandon, writer.csrf()), "EDITOR_OWNERSHIP_LOST");
            var retiredGeneration = abandon.replace(device.toString(), newDevice.toString());
            rejected(writer.send("POST", sessionPath + "/abandon", retiredGeneration, writer.csrf()), "DATA_GENERATION_MISMATCH");
            var stale = JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion",priorVersion,"requestId",UUID.randomUUID()));
            rejected(other.send("POST", PATH + "/" + nextPeriod + "/complete", stale, other.csrf()), "DATA_GENERATION_MISMATCH");
            rejected(other.send("PUT", returnPath, returnBody, other.csrf()), "DATA_GENERATION_MISMATCH");
        }
    }

    @Test void cancellationRejectsWeightEvenAfterLogicalDeletionAndCompletionRetainsSealedOrigin() throws Exception {
        begin(7);
        var period=current();
        var workout=session(todayPlan());
        var performed=withSets(workout,1);
        finish(workout,1,performed);
        rejected(end(period,"cancel"),"DELOAD_ACTIVITY_RECORDED");
        var latest=detail(workout);
        var workoutId=UUID.fromString(workout.get("id").asString());
        var delete=JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion",latest.get("version").asString()));
        ok(browser.send("DELETE","/api/v1/workout-sessions/"+workoutId,delete,browser.csrf()));
        rejected(end(period,"cancel"),"DELOAD_ACTIVITY_RECORDED");
        var before=originals();
        var completed=ok(end(period,"complete")).get("period");
        assertThat(completed.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("hasActivity").asBoolean()).isTrue();
        assertThat(completed.get("sourceHash").asString()).isEqualTo(period.sourceHash());
        assertThat(originals()).isEqualTo(before);
        var erasedPlan = detail(workout).get("initialPlan");
        assertThat(erasedPlan.at("/deloadOrigin/planId")).isEqualTo(workout.at("/initialPlan/deloadOrigin/planId"));
        assertThat(erasedPlan.get("weightExercises").isEmpty()).isTrue();
        assertThat(erasedPlan.get("cardioActivities").isEmpty()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM progress_change_events WHERE session_id=?",Integer.class,workoutId)).isZero();
    }

    @Test void cancellationRejectsPositiveCardioEvenWhenTargetWasNotMet() throws Exception {
        begin(7);
        var period=current();
        var workout=session(todayPlan());
        var base=state(workout);
        var at=Instant.parse(workout.get("startedAt").asString());
        var activity=new WorkoutSnapshotData.Cardio(UUID.randomUUID(),base.appliedPlan().cardioActivities().getFirst().sessionActivityId(),
            "COMPLETED",at.plusSeconds(60),at.plusSeconds(120),new WorkoutSnapshotData.CardioValue(60000L,60000L,false,null,null));
        finish(workout,1,new WorkoutSnapshotData.State(base.sessionExercises(),base.appliedPlan(),List.of(),List.of(activity),
            List.of(),List.of(),List.of()));
        rejected(end(period,"cancel"),"DELOAD_ACTIVITY_RECORDED");
        assertThat(current().hasActivity()).isTrue();
    }

    @Test void completedHistoryRetainsDeletedTemporaryPlanAndDoesNotAllowNewUse() throws Exception {
        begin(7);
        var plan=todayPlan();
        var delete=PATH+"/"+current().id()+"/routines/"+plan.routineId();
        ok(browser.send("DELETE",delete,JSON.writeValueAsString(command()),browser.csrf()));
        var active=current();
        assertThat(active.plans()).isEmpty();
        var completed=ok(end(active,"complete")).get("period");
        var historical=completed.get("plans").get(0);
        assertThat(historical.get("id").asString()).isEqualTo(plan.id().toString());
        assertThat(historical.get("deletedAt").asString()).isNotBlank();
        assertThat(historical.get("plan")).isEqualTo(JSON.valueToTree(plan.plan()));
        rejected(browser.send("DELETE",delete,JSON.writeValueAsString(command()),browser.csrf()),"DELOAD_PERIOD_NOT_ACTIVE");
    }

    @Test void dayTenSnapshotAndFinishAckSurviveConcurrentAutomaticCompletion() throws Exception {
        begin(7);
        var period=current();
        var plan=todayPlan();
        schedule(List.of(assignment(plan.plannedDate(),null)));
        clock("2026-11-15T03:00:00Z");
        schedule(List.of(assignment(period.maximumEndDate(),plan.routineId())));
        clock("2026-11-17T14:55:00Z");
        var workout=session(current().plans().stream().filter(p->p.plannedDate().equals(period.maximumEndDate())).findFirst().orElseThrow());
        var facts=withSets(workout,1);
        clock("2026-11-17T15:00:00Z");
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var snapshot=pool.submit(()->{gate.await();return save(workout,1,facts);});
            var worker=pool.submit(()->{gate.await();return lifecycle().completeDuePeriods();});
            gate.countDown();
            assertThat(ok(snapshot.get(15,TimeUnit.SECONDS)).get("acceptedLocalRevision").asString()).isEqualTo("1");
            worker.get(15,TimeUnit.SECONDS);
        }
        assertThat(current().status()).isEqualTo("ACTIVE");
        assertThat(ok(save(workout,1,facts)).get("duplicate").asBoolean()).isTrue();
        assertThat(current().hasActivity()).isTrue();
        var body=saveBody(workout,2,facts);
        body.put("endedAt",EmailOtpFixtures.CLOCK.instant());
        var payload=JSON.writeValueAsString(body);
        var path="/api/v1/workout-sessions/"+workout.get("id").asString()+"/finish";
        var first=ok(browser.send("POST",path,payload,browser.csrf()));
        lifecycle().completeDuePeriods();
        assertThat(service().detail(owner,period.id()).period().endReason()).isEqualTo("AUTOMATIC_COMPLETION");
        var retry=ok(browser.send("POST",path,payload,browser.csrf()));
        assertThat(retry.get("duplicate").asBoolean()).isTrue();
        assertThat(retry.get("acceptedLocalRevision")).isEqualTo(first.get("acceptedLocalRevision"));
        assertThat(retry.get("completionAssessment")).isEqualTo(first.get("completionAssessment"));
        assertThat(detail(workout).get("initialPlan")).isEqualTo(workout.get("initialPlan"));
    }

    @Test void overdueActiveRemainsGatedAndHistoryRetainsDeloadAfterSafeAutoClose() throws Exception {
        begin(7,3,4);
        var period=current();
        var plan=todayPlan();
        schedule(List.of(assignment(plan.plannedDate(),null)));
        clock("2026-11-15T03:00:00Z");
        schedule(List.of(assignment(period.maximumEndDate(),plan.routineId())));
        clock("2026-11-17T14:55:00Z");
        var workout=session(current().plans().stream().filter(p->p.plannedDate().equals(period.maximumEndDate())).findFirst().orElseThrow());
        var facts=withSets(workout,1);
        clock("2026-11-19T16:00:00Z");
        var review=app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class);
        lifecycle().completeDuePeriods();
        review.reviewBatch();
        assertThat(current().status()).isEqualTo("ACTIVE");
        var expired=detail(workout);
        assertThat(expired.get("status").asString()).isEqualTo("AUTO_CLOSED");
        lifecycle().completeDuePeriods();
        var done=service().detail(owner,period.id()).period();
        assertThat(done.closedDate()).isEqualTo(LocalDate.of(2026,11,17));
        assertThat(done.processedAt()).isEqualTo(Instant.parse("2026-11-19T16:00:00Z"));
        assertThat(service().detail(owner,period.id()).period().hasActivity()).isFalse();
        assertThat(detail(workout).get("deloadPeriodId").asString()).isEqualTo(period.id().toString());
        review.reviewBatch();
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND workout_date BETWEEN '2026-11-08' AND '2026-11-19'
              AND first_missed_at IS NOT NULL
            """,Integer.class,owner)).isZero();
    }

    static class Browser implements AutoCloseable {
        final HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        void login()throws Exception {
            String token=csrf(),email=UUID.randomUUID()+"@example.test";
            var issued=send("POST","/api/v1/auth/email-otp/request",JSON.writeValueAsString(Map.of("email",email,
                    "signupDocuments",Map.of("termsVersion","1.0","privacyNoticeVersion","1.0"))),token);assertThat(issued.statusCode()).isEqualTo(202);
            var message=app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
            assertThat(send("POST","/api/v1/auth/email-otp/verify",JSON.writeValueAsString(Map.of("email",email,"challengeId",message.issuanceId(),"code",message.code(), "deviceId", java.util.UUID.randomUUID())),token).statusCode()).isEqualTo(204);
        }
        void loginFixed(String email, String code) throws Exception {
            var token=csrf();
            var issued=send("POST","/api/v1/auth/email-otp/request",JSON.writeValueAsString(com.overload.testfixture.EmailOtpFixtures.signupRequest(email)),token);
            assertThat(issued.statusCode()).isEqualTo(202);
            var challenge=JSON.readTree(issued.body()).get("challengeId").asString();
            assertThat(app.getBean(EmailOtpFixtures.FakeSender.class).messages).doesNotContainKey(UUID.fromString(challenge));
            assertThat(send("POST","/api/v1/auth/email-otp/verify",JSON.writeValueAsString(Map.of("email",email,
                    "challengeId",challenge,"code",code,"deviceId",UUID.randomUUID())),token).statusCode()).isEqualTo(204);
        }
        UUID loginAsPublicDemo() throws Exception {
            var loggedIn = send("POST", DEMO_LOGIN, JSON.writeValueAsString(Map.of("email", PublicDemoAccount.EMAIL)), csrf());
            assertThat(loggedIn.statusCode()).as(loggedIn.body()).isEqualTo(204);
            assertThat(loggedIn.headers().allValues("Set-Cookie")).anyMatch(cookie -> cookie.contains("Max-Age=7200"));
            var session = JSON.readTree(get("/api/v1/auth/session").body());
            assertThat(session.get("publicDemo").asBoolean()).isTrue();
            assertThat(session.path("tier").asString()).isEqualTo("TEST");
            return UUID.fromString(session.get("deviceId").asString());
        }
        String csrf()throws Exception{return JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString();}
        HttpResponse<String> get(String path)throws Exception{return send("GET",path,null,null);}
        HttpResponse<String> send(String method,String path,String body,String token)throws Exception {
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+((WebServerApplicationContext)app).getWebServer().getPort()+path)).timeout(Duration.ofSeconds(15));
            if(token!=null)request.header("X-CSRF-TOKEN",token);if(body!=null)request.header("Content-Type","application/json");
            return client.send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        }
        public void close(){client.close();}
    }
}
