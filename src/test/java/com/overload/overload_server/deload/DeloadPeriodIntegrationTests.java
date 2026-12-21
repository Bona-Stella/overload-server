package com.overload.overload_server.deload;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.catalog.CatalogReviewService;
import com.overload.overload_server.catalog.StandardExercise.FrontBackSplit;
import com.overload.overload_server.catalog.StandardExercise.PplSplit;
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
class DeloadPeriodIntegrationTests {
    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine").withDatabaseName("overload_g5_period_isolated").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    static ConfigurableApplicationContext app;static JdbcTemplate jdbc;static final JsonMapper JSON=JsonMapper.builder().build();
    final LocalDate monday=LocalDate.of(2026,11,2);final Instant from=Instant.parse("2026-11-01T15:00:00Z");
    UUID owner;Browser browser;static final String PATH="/api/v1/deload-periods";
    record Session(UUID id,UUID routine,UUID item,List<UUID> sets) { }
    @BeforeAll static void start() {
        assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432,5433,12296);
        boot();
        DeloadScenarioClock.alignAccountDefaults(jdbc, POSTGRES);
    }
    static void boot() { boot(false); }

    static void boot(boolean reviewEnabled) {
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,WorkoutReadFixtures.class).web(WebApplicationType.SERVLET).run(
            "--spring.profiles.active=local,integration","--spring.datasource.url="+POSTGRES.getJdbcUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
            "--server.address=127.0.0.1","--server.port=0","--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false",
            "--GOOGLE_OIDC_ENABLED=false","--GOOGLE_REAUTH_ENABLED=false","--overload.workout.review.enabled="+reviewEnabled,"--spring.session.jdbc.cleanup-cron=-","--logging.level.root=WARN","--spring.main.banner-mode=off");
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
    DeloadPeriodService service(){return app.getBean(DeloadPeriodService.class);}
    Choice rest(){return new Choice(Method.REST,Split.REST,List.of());}
    DeloadPeriodService.Preview preview(Choice c){return service().preview(owner,0,null,c);}
    DeloadPeriodRequests.Start request(DeloadPeriodService.Preview p){return new DeloadPeriodRequests.Start(0,UUID.randomUUID(),p.previewToken(),null,p.choice());}
    DeloadPeriodService.Current start(Choice c){return service().start(owner,request(preview(c)));}
    @Test void policyChangesProtectPreviewAndApplyOnlyToNewAutomaticPlans() {
        weight(2,4,1);
        var routine = planRoutine();
        schedule(routine,1);
        var choice = new Choice(Method.KEEP,Split.ORIGINAL,List.of());
        var analysis = app.getBean(DeloadAnalysisService.class);
        var original = preview(choice);
        var originalRequest = request(original);
        analysis.savePolicy(owner, new DeloadAnalysisRequests.SavePolicy(0,0,new DeloadPolicy(12,DeloadPolicy.DEFAULT.reduction())));
        assertThat(preview(choice).previewToken()).isEqualTo(original.previewToken());
        var reduction = new DeloadPolicy.Reduction(70,50,85);
        analysis.savePolicy(owner, new DeloadAnalysisRequests.SavePolicy(0,1,new DeloadPolicy(12,reduction)));
        conflict(() -> service().start(owner,originalRequest),"DELOAD_PREVIEW_STALE");
        var updated = preview(choice);
        assertThat(updated.generated().plans().getFirst().weights().getFirst().weightKg()).isEqualTo("40");
        var accepted = request(updated);
        var period = service().start(owner,accepted).period();
        var assignments = period.plans();
        var plans = app.getBean(DeloadTemporaryPlans.class);
        var reselect = plans.methodPreview(owner,period.id(),new DeloadPeriodRequests.MethodPreview(0,0,choice));
        var latest = new DeloadPolicy.Reduction(95,50,85);
        analysis.savePolicy(owner, new DeloadAnalysisRequests.SavePolicy(0,2,new DeloadPolicy(12,latest)));
        assertThat(service().start(owner,accepted).period().plans()).isEqualTo(assignments);
        conflict(() -> plans.change(owner,period.id(),new DeloadTemporaryPlans.Change(0,0,UUID.randomUUID(),
            reselect.choice(),reselect.previewToken())),"DELOAD_PREVIEW_STALE");
        var importResult = (DeloadPeriodService.Current) plans.create(owner,period.id(),new DeloadTemporaryPlans.Create(
            new DeloadTemporaryPlans.Write(0,0,UUID.randomUUID()),List.of(routine),null,true));
        assertThat(importResult.period().routines()).hasSize(2);
        assertThat(importResult.period().routines().stream().map(row -> row.content().weights().getFirst().initialWeightKg()))
            .containsExactlyInAnyOrder("40","55");
        assertThat(importResult.period().plans()).isEqualTo(assignments);
        var fresh = plans.methodPreview(owner,period.id(),new DeloadPeriodRequests.MethodPreview(0,1,choice));
        assertThat(fresh.generated().plans().getFirst().weights().getFirst().weightKg()).isEqualTo("55");
        assertThat(original.source().days().getFirst().routine().weightPlacements().getFirst().initialWeightKg()).isEqualTo("60");
    }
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
        jdbc.update("""
            INSERT INTO standard_exercise(id,name,is_active,joint_type,muscle_targets_reviewed,splits_reviewed,ppl_split,front_back_split,reviewed_region_code)
            VALUES (?,'fixture bench',true,'COMPOUND',true,true,'PUSH','FRONT','CHEST')
            """,standard);
        jdbc.update("INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order) VALUES (?,?,'PRIMARY',1)",standard,muscle);
        UUID id=UUID.randomUUID();var w=new RoutineRequests.Weight(RoutineRequests.Mode.NEW,UUID.randomUUID(),standard,null,"PLATE",3,6,10,new BigDecimal("60"));
        app.getBean(RoutineService.class).create(owner,new RoutineRequests.Create(id,0,"immutable source",List.of(w),List.of(),"PUSH"));return id;
    }
    void assertScheduleProtected(java.net.http.HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("DELOAD_ACTIVE_PERIOD");
    }

    String schedulePath() {
        return "/api/v1/weekly-schedule/presets/"+jdbc.queryForObject("SELECT active_preset_id FROM weekly_schedule_state WHERE user_id=?",UUID.class,owner)+"/assignments";
    }
    void schedule(UUID id,int... days) {
        var assignments=new ArrayList<WeeklySchedule.Assignment>();for(int d:days)assignments.add(new WeeklySchedule.Assignment(d,id));
        jdbc.update("UPDATE weekly_schedule_presets SET assignments=?::jsonb, preset_version=1 WHERE user_id=? AND data_generation=0",JSON.writeValueAsString(assignments),owner);
        jdbc.update("INSERT INTO weekly_schedule_versions(user_id,data_generation,version,recorded_at,effective_from,time_zone,assignments) VALUES (?,0,1,?,?,'Asia/Seoul',?::jsonb)",owner,Timestamp.from(EmailOtpFixtures.CLOCK.instant()),monday,JSON.writeValueAsString(assignments));
        jdbc.update("INSERT INTO workout_calendar_control(user_id,data_generation,time_zone,baseline_version,review_from_date,reviewed_through) VALUES (?,0,'Asia/Seoul',1,?,?)",owner,monday,monday.minusDays(1));
    }
    List<String> originals(){var out=new ArrayList<String>();for(String t:List.of("routines","routine_weight_placements","routine_cardio_placements","weekly_schedule_versions","workout_sessions"))out.addAll(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+t+" t WHERE user_id=? ORDER BY to_jsonb(t)::text",String.class,owner));for(String t:List.of("performed_sets","cardio_results"))out.addAll(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+t+" t JOIN workout_sessions ws ON ws.id=t.session_id WHERE ws.user_id=? ORDER BY to_jsonb(t)::text",String.class,owner));return out;}
    @Test void sevenLocalDatesExcludeTodayAndStartOnlyNeverQualifies() {
        weight(-2,1,1);weight(0,1,0);assertThat(service().eligibility(owner).eligibility().eligible()).isFalse();
        weight(-1,4,1);assertThat(service().eligibility(owner).eligibility().eligible()).isTrue();
        weight(6,1,1);assertThat(service().eligibility(owner).eligibility().reasons()).contains("TODAY_GENERAL_ACTIVITY");
        conflict(()->start(rest()),"DELOAD_NOT_ELIGIBLE");
    }
    @Test void activeSessionAndSkippedOrDeletedCardioCannotQualify() {
        var s=seed(owner,0,2,at(2),1,0,"FINISHED",true,false);cardio(s,"SKIPPED",0,null,false);
        assertThat(service().eligibility(owner).eligibility().recentActual()).isFalse();
        var d=seed(owner,0,3,at(3),1,0,"FINISHED",true,false);cardio(d,"COMPLETED",1000,null,true);
        assertThat(service().eligibility(owner).eligibility().recentActual()).isFalse();
        var a=seed(owner,0,4,at(4),1,0,"ACTIVE",false,false);
        assertThat(service().eligibility(owner).eligibility().reasons()).contains("ACTIVE_GENERAL_SESSION");
        assertThat(a.id()).isNotNull();
    }
    @Test void completedCardioWithActivityCountsWithoutGoalCompletionEvidence() {
        var s=seed(owner,0,2,at(2),1,0,"FINISHED",true,false);cardio(s,"COMPLETED",1000,null,false);
        assertThat(service().eligibility(owner).eligibility().eligible()).isTrue();assertThat(start(rest()).period().plans()).isEmpty();
    }
    @Test void restWithNoScheduleAndOffZeroWeeksIsAValidPeriod() {
        weight(2,4,1);var repository=app.getBean(DeloadAnalysisRepository.class);var state=repository.current(owner,0);repository.append(owner,0,state.change(false,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant()));
        var period=start(rest()).period();assertThat(period.method()).isEqualTo(Method.REST);assertThat(period.plans()).isEmpty();
        assertThat(period.recommendedEndDate()).isEqualTo(LocalDate.of(2026,11,14));assertThat(period.maximumEndDate()).isEqualTo(LocalDate.of(2026,11,17));
        assertThat(repository.current(owner,0).enabled()).isFalse();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"FREE","REST"})
    void emptyMethodsAllowIndependentRoutineAndScheduleWrites(String method) throws Exception {
        weight(2,4,1);
        var source = planRoutine();
        schedule(source,1,3,5);
        var original = originals();
        var period = start(new Choice(Method.valueOf(method), Split.valueOf(method), List.of())).period();
        var path = PATH + "/" + period.id();
        var today = period.startDate();
        assertThat(period.plans()).isEmpty();
        deloadWrite("POST",path+"/routines",Map.of("sourceRoutineIds",List.of(source)));
        var imported = service().current(owner).period().routines().getFirst();
        assertThat(imported.retained()).isFalse();
        assertThat(imported.content().tag()).isEqualTo("PUSH");
        var weight = imported.content().weights().getFirst();
        assertThat(weight.initialWeightKg()).isEqualTo("50");
        assertThat(weight.setCount()).isEqualTo(2);
        var placement = new HashMap<String,Object>(Map.of("id",UUID.randomUUID(),"standardExerciseId",weight.standardExerciseId(),
            "loadType","PLATE","setCount",2,"minReps",6,"maxReps",10,"initialWeightKg","30"));
        placement.put("manufacturerId",null);
        var content = new HashMap<>(Map.of("name","My routine","weightPlacements",List.of(placement),"cardioPlacements",List.of(),"tag","PULL"));
        deloadWrite("POST",path+"/routines",content);
        var manual = service().current(owner).period().routines().stream().filter(value -> value.retained()).findFirst().orElseThrow();
        assertThat(manual.content().tag()).isEqualTo("PULL");
        assertThat(service().current(owner).period().plans()).isEmpty();
        var dates = List.of(today, today.plusDays(1), period.recommendedEndDate());
        deloadWrite("PUT",path+"/schedule",Map.of("assignments",dates.stream()
            .map(date -> Map.of("date",date,"routineId",manual.id())).toList()));
        var before = service().current(owner).period().plans();
        assertThat(before).extracting(DeloadPeriodRepository.SavedPlan::routineId).containsOnly(manual.id());
        var retention = path+"/routines/"+manual.id()+"/retention";
        deloadWrite("PUT",retention,Map.of("retained",false));
        assertThat(service().current(owner).period().plans()).isEqualTo(before);
        placement.put("setCount",3);
        content.put("tag", "LEGS");
        deloadWrite("PUT",path+"/routines/"+manual.id(),content);
        var edited = service().current(owner).period();
        assertThat(edited.routines()).noneMatch(DeloadPeriodRepository.SavedRoutine::retained);
        assertThat(edited.routines()).filteredOn(routine -> routine.id().equals(manual.id())).singleElement()
            .satisfies(routine -> assertThat(routine.content().tag()).isEqualTo("LEGS"));
        assertThat(edited.plans()).allSatisfy(plan -> assertThat(plan.current().weights().getFirst().setCount()).isEqualTo(3));
        assertThat(edited.plans().getFirst().plan()).isEqualTo(before.getFirst().plan());
        deloadWrite("PUT",retention,Map.of("retained",true));
        var rest = new LinkedHashMap<String,Object>();
        rest.put("date",today.plusDays(1)); rest.put("routineId",null);
        deloadWrite("PUT",path+"/schedule",Map.of("assignments",List.of(rest)));
        assertThat(service().current(owner).period().plans()).hasSize(2);
        assertThat(originals()).isEqualTo(original);
        var assigned = service().current(owner).period().plans().getFirst();
        var session=Map.of("id",UUID.randomUUID(),"dataGeneration","0","planId",assigned.id(),"expectedPlanVersion",assigned.version(),
            "editorDeviceId",UUID.randomUUID(),"startedAt",EmailOtpFixtures.CLOCK.instant(),"workoutDate",today,"startedTimeZone",period.timeZone());
        var started=browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(session),browser.csrf());
        assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
        deloadWrite("DELETE",path+"/routines/"+manual.id(),Map.of());
        var afterDelete = service().current(owner).period();
        assertThat(afterDelete.plans()).hasSize(1);
        assertThat(afterDelete.plans().getFirst().id()).isEqualTo(assigned.id());
        assertThat(afterDelete.plans().getFirst().current()).isEqualTo(assigned.current());
    }

    @Test void extensionBeginsUnassignedAndKeepsExplicitAssignmentsAcrossDays() throws Exception {
        weight(2,4,1);
        schedule(planRoutine(),1,3,5);
        var period = start(new Choice(Method.KEEP,Split.ORIGINAL,List.of())).period();
        var routine = period.routines().getFirst();
        var path = PATH + "/" + period.id();
        var day8 = period.recommendedEndDate().plusDays(1);
        var day9 = day8.plusDays(1);
        var assignment = Map.of("date",day9,"routineId",routine.id());
        var zone = ZoneId.of(period.timeZone());
        deloadWrite("PUT",path+"/routines/"+routine.id()+"/retention",Map.of("retained",true));
        DeloadScenarioClock.set(day8.atStartOfDay(zone).toInstant().minusSeconds(1));
        var day7View = service().current(owner).period();
        var premature = Map.of("dataGeneration","0","expectedVersion",day7View.version(),"requestId",UUID.randomUUID(),
            "assignments",List.of(Map.of("date",period.recommendedEndDate(),"routineId",routine.id()),assignment));
        var rejected = browser.send("PUT",path+"/schedule",JSON.writeValueAsString(premature),browser.csrf());
        assertThat(rejected.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(rejected.body()).get("code").asString()).isEqualTo("DELOAD_DATE_CONFLICT");
        assertThat(service().current(owner).period()).isEqualTo(day7View);

        DeloadScenarioClock.set(day8.atStartOfDay(zone).toInstant());
        var extension = service().current(owner).period();
        assertThat(extension.plans()).isEqualTo(day7View.plans()).allMatch(plan -> plan.plannedDate().isBefore(day8));
        assertThat(extension.routines()).isEqualTo(day7View.routines()).anyMatch(DeloadPeriodRepository.SavedRoutine::retained);
        var stored = deloadWrite("PUT",path+"/schedule",Map.of("assignments",List.of(assignment))).get("period");
        assertThat(stored.get("plans").size()).isEqualTo(day7View.plans().size()+1);
        assertThat(service().current(owner).period().plans()).filteredOn(plan -> !plan.plannedDate().isBefore(day8))
            .singleElement().satisfies(plan -> {
                assertThat(plan.plannedDate()).isEqualTo(day9);
                assertThat(plan.routineId()).isEqualTo(routine.id());
            });
        for (var date : List.of(day9,period.maximumEndDate())) {
            DeloadScenarioClock.set(date.atStartOfDay(zone).toInstant());
            assertThat(ok(browser.get(PATH+"/current")).get("period")).isEqualTo(stored);
        }
        var past = Map.of("dataGeneration","0","expectedVersion",stored.get("version").asString(),"requestId",UUID.randomUUID(),
            "assignments",List.of(assignment));
        var protectedDate = browser.send("PUT",path+"/schedule",JSON.writeValueAsString(past),browser.csrf());
        assertThat(protectedDate.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(protectedDate.body()).get("code").asString()).isEqualTo("DELOAD_DATE_CONFLICT");
        assertThat(ok(browser.get(PATH+"/current")).get("period")).isEqualTo(stored);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void keptRoutinesSurviveCompletionAndCancellationWithoutCopyingAssignments(boolean cancel) throws Exception {
        weight(2,4,1);
        var source = planRoutine();
        schedule(source,1,3,5);
        var first = start(new Choice(Method.KEEP,Split.ORIGINAL,List.of())).period();
        var retained = first.routines().getFirst();
        assertThat(retained.content().tag()).isEqualTo("PUSH");
        var path = PATH+"/"+first.id();
        deloadWrite("PUT",path+"/routines/"+retained.id()+"/retention",Map.of("retained",true));
        deloadWrite("POST",path+(cancel ? "/cancel" : "/complete"),Map.of());
        clock(first.startDate().plusDays(2).atTime(12,0).atZone(ZoneId.of(first.timeZone())).toInstant().toString());
        weight(7,4,1);
        var next = start(new Choice(cancel ? Method.FREE : Method.REST, cancel ? Split.FREE : Split.REST, List.of())).period();
        assertThat(next.routines()).singleElement().satisfies(routine -> {
            assertThat(routine.id()).isEqualTo(retained.id());
            assertThat(routine.retained()).isTrue();
            assertThat(routine.content()).isEqualTo(retained.content());
        });
        assertThat(next.plans()).isEmpty();
        assertThat(service().detail(owner, first.id()).period().plans())
            .extracting(DeloadPeriodRepository.SavedPlan::plan)
            .containsExactlyElementsOf(first.plans().stream().map(DeloadPeriodRepository.SavedPlan::plan).toList());
    }

    @Test void importsSeveralSourcesInOneVersionAndRollsBackWhenAnySourceIsUnavailable() throws Exception {
        weight(2,4,1);
        var first = planRoutine();
        var second = planRoutine();
        schedule(first,1,3,5);
        var originals = originals();
        var period = start(new Choice(Method.KEEP, Split.ORIGINAL, List.of())).period();
        var path = PATH + "/" + period.id() + "/routines";
        var body = new LinkedHashMap<String,Object>(Map.of("dataGeneration","0", "expectedVersion",period.version(),
            "requestId",UUID.randomUUID(), "sourceRoutineIds",List.of(first,UUID.randomUUID())));
        var invalid = browser.send("POST",path,JSON.writeValueAsString(body),browser.csrf());
        assertThat(invalid.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(invalid.body()).get("code").asString()).isEqualTo("DELOAD_SOURCE_ROUTINE_NOT_AVAILABLE");
        assertThat(service().current(owner).period()).isEqualTo(period);

        body.put("sourceRoutineIds",List.of(first,second));
        var input = JSON.writeValueAsString(body);
        var response = ok(browser.send("POST",path,input,browser.csrf()));
        var imported = service().current(owner).period();
        assertThat(Long.parseLong(imported.version())).isEqualTo(Long.parseLong(period.version())+1);
        assertThat(ok(browser.send("POST",path,input,browser.csrf()))).isEqualTo(response);
        assertThat(imported.plans()).isEqualTo(period.plans());
        assertThat(imported.routines()).containsAll(period.routines());
        var added = imported.routines().stream().filter(routine -> !period.routines().contains(routine)).toList();
        assertThat(added).hasSize(2).allSatisfy(routine -> {
            assertThat(routine.retained()).isFalse();
            assertThat(routine.content().label()).isEqualTo("immutable source");
            assertThat(routine.content().weights().getFirst().initialWeightKg()).isEqualTo("50");
            assertThat(routine.content().weights().getFirst().setCount()).isEqualTo(2);
        });

        body.put("requestId",UUID.randomUUID());
        body.put("sourceRoutineIds",List.of(first));
        var stale = browser.send("POST",path,JSON.writeValueAsString(body),browser.csrf());
        assertThat(JSON.readTree(stale.body()).get("code").asString()).isEqualTo("DELOAD_PERIOD_VERSION_CONFLICT");
        body.put("expectedVersion",imported.version());
        body.put("dataGeneration","1");
        var wrongGeneration = browser.send("POST",path,JSON.writeValueAsString(body),browser.csrf());
        assertThat(JSON.readTree(wrongGeneration.body()).get("code").asString()).isEqualTo("DATA_GENERATION_MISMATCH");
        deloadWrite("POST",path,Map.of("sourceRoutineIds",List.of(first)));
        var repeated = service().current(owner).period();
        assertThat(repeated.routines()).hasSize(imported.routines().size()+1).containsAll(imported.routines());
        assertThat(repeated.routines()).extracting(DeloadPeriodRepository.SavedRoutine::id).doesNotHaveDuplicates();
        assertThat(repeated.plans()).isEqualTo(period.plans());
        assertThat(originals()).isEqualTo(originals);
    }

    @Test void bulkRoutineDeletionPreservesHistoryAndRotationAndRollsBackOnConflict() throws Exception {
        var historical = weight(2,4,1);
        var first = historical.routine();
        var second = planRoutine();
        var two = addPreset(weekly());
        var activeId = weeklyId(two, 0);
        var inactiveId = weeklyId(two, 1);
        var assignments = List.of(Map.of("dayOfWeek", 1, "routineId", first), Map.of("dayOfWeek", 3, "routineId", second));
        var activeSaved = savePreset(two, activeId, two.at("/presets/0/presetVersion").asString(), assignments);
        var bothSaved = savePreset(activeSaved, inactiveId, activeSaved.at("/presets/1/presetVersion").asString(), assignments);
        var scheduled = setRotation(bothSaved, true, activeId, inactiveId);
        long historySize = journalSize();
        var firstTarget = Map.of("id", first, "expectedVersion", "0");
        var secondTarget = Map.of("id", second, "expectedVersion", "0");
        var path = "/api/v1/routines";
        var body = JSON.writeValueAsString(Map.of("dataGeneration", "0", "routines", List.of(firstTarget, secondTarget)));
        var stale = JSON.writeValueAsString(Map.of("dataGeneration", "0", "routines",
            List.of(firstTarget, Map.of("id", second, "expectedVersion", "2"))));
        var originals = originals();
        assertThat(browser.send("DELETE",path,stale,browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(weekly()).isEqualTo(scheduled);
        assertThat(originals()).isEqualTo(originals);
        var duplicates = JSON.writeValueAsString(Map.of("dataGeneration", "0", "routines", List.of(firstTarget, firstTarget)));
        assertThat(browser.send("DELETE",path,duplicates,browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.send("DELETE",path,body,null).statusCode()).isEqualTo(403);

        var inProgress = seed(owner,0,6,at(6),4,0,"ACTIVE",false,false);
        var beforeActiveConflict = originals();
        assertThat(browser.send("DELETE",path,body,browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(originals()).isEqualTo(beforeActiveConflict);
        assertThat(weekly()).isEqualTo(scheduled);
        assertThat(journalSize()).isEqualTo(historySize);
        jdbc.update("UPDATE workout_sessions SET status='AUTO_CLOSED',closed_at=now() WHERE id=?",inProgress.id());

        assertThat(browser.send("DELETE",path,body,browser.csrf()).statusCode()).isEqualTo(204);
        assertThat(browser.send("DELETE",path,body,browser.csrf()).statusCode()).isEqualTo(204);
        var after = weekly();
        for (int slot = 0; slot < 2; slot++) {
            var beforePreset = scheduled.get("presets").get(slot);
            var afterPreset = after.get("presets").get(slot);
            assertThat(afterPreset.get("assignments")).isEmpty();
            assertThat(afterPreset.get("presetVersion").asString()).isEqualTo(Long.toString(beforePreset.get("presetVersion").asLong() + 1));
            assertThat(afterPreset.get("rotationIncluded")).isEqualTo(beforePreset.get("rotationIncluded"));
        }
        for (var field : List.of("activePresetId","autoEnabled","nextRotationAt","stateVersion")) assertThat(after.get(field)).isEqualTo(scheduled.get(field));
        assertThat(journalSize()).isEqualTo(historySize + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM routines WHERE id IN (?,?) AND deleted_at IS NOT NULL", Long.class, first, second)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT source_routine_id FROM workout_sessions WHERE id=?", UUID.class, historical.id())).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=?", Long.class, historical.id())).isEqualTo(1L);
    }

    @Test void bulkTemporaryRoutineDeletionKeepsStartedPlanAndReplaysOnlyTheSameRequest() throws Exception {
        weight(2,4,1);
        var source = planRoutine();
        var period = start(rest()).period();
        var path = PATH + "/" + period.id();
        deloadWrite("POST",path+"/routines",Map.of("sourceRoutineIds",List.of(source)));
        deloadWrite("POST",path+"/routines",Map.of("sourceRoutineIds",List.of(source)));
        var routines = service().current(owner).period().routines();
        var first = routines.getFirst();
        var second = routines.getLast();
        var today = period.startDate();
        deloadWrite("PUT",path+"/routines/"+second.id()+"/retention",Map.of("retained",true));
        deloadWrite("PUT",path+"/schedule",Map.of("assignments",List.of(
            Map.of("date",today,"routineId",first.id()), Map.of("date",today.plusDays(1),"routineId",second.id()))));
        var assigned = service().current(owner).period().plans().getFirst();
        var id = UUID.randomUUID();
        var session = Map.of("id",id,"dataGeneration","0","planId",assigned.id(),"expectedPlanVersion",assigned.version(),
            "editorDeviceId",UUID.randomUUID(),"startedAt",EmailOtpFixtures.CLOCK.instant(),"workoutDate",today,"startedTimeZone",period.timeZone());
        assertThat(browser.send("POST","/api/v1/workout-sessions/deload",JSON.writeValueAsString(session),browser.csrf()).statusCode()).isEqualTo(201);
        var before = service().current(owner).period();
        var original = originals();
        var secondTarget = Map.of("id",second.id(),"expectedVersion","1");
        var body = new LinkedHashMap<String,Object>(Map.of("dataGeneration","0","expectedVersion",before.version(),"requestId",UUID.randomUUID(),
            "routines",List.of(Map.of("id",first.id(),"expectedVersion","1"),secondTarget)));
        var invalid = browser.send("DELETE",path+"/routines",JSON.writeValueAsString(body),browser.csrf());
        assertThat(invalid.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(invalid.body()).get("code").asString()).isEqualTo("DELOAD_ROUTINE_VERSION_CONFLICT");
        assertThat(service().current(owner).period()).isEqualTo(before);
        var firstTarget = Map.of("id",first.id(),"expectedVersion",first.version());
        body.put("routines",List.of(firstTarget,secondTarget));
        var result = ok(browser.send("DELETE",path+"/routines",JSON.writeValueAsString(body),browser.csrf()));
        body.put("routines",List.of(secondTarget,firstTarget));
        assertThat(ok(browser.send("DELETE",path+"/routines",JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(result);
        body.put("routines",List.of(firstTarget));
        assertThat(browser.send("DELETE",path+"/routines",JSON.writeValueAsString(body),browser.csrf()).statusCode()).isEqualTo(409);
        var after = service().current(owner).period();
        assertThat(Long.parseLong(after.version())).isEqualTo(Long.parseLong(before.version())+1);
        assertThat(after.routines()).isEmpty();
        assertThat(after.plans()).singleElement().satisfies(plan -> {
            assertThat(plan.id()).isEqualTo(assigned.id());
            assertThat(plan.current()).isEqualTo(assigned.current());
        });
        assertThat(originals()).isEqualTo(original);
    }

    JsonNode deloadWrite(String method, String path, Map<String,?> fields) throws Exception {
        var body = new LinkedHashMap<String,Object>();
        body.put("dataGeneration","0"); body.put("expectedVersion",service().current(owner).period().version());
        body.put("requestId",UUID.randomUUID()); body.putAll(fields);
        return ok(browser.send(method,path,JSON.writeValueAsString(body),browser.csrf()));
    }

    @Test void oneDayKeepPreservesSourcesAndPersistsReducedImmutablePlan() {
        weight(2,4,1);UUID id=planRoutine();schedule(id,1);var before=originals();var choice=new Choice(Method.KEEP,Split.ORIGINAL,List.of());var p=preview(choice);
        assertThat(originals()).isEqualTo(before);assertThat(service().current(owner).period()).isNull();
        var oldToken = DeloadPeriodService.hash(List.of(2, p.source(), p.eligibility().revision(), p.choice()));
        var stale = new DeloadPeriodRequests.Start(0, UUID.randomUUID(), oldToken, null, p.choice());
        conflict(() -> service().start(owner, stale), "DELOAD_PREVIEW_STALE");
        var period=service().start(owner,request(p)).period();assertThat(period.plans()).hasSize(1);var target=period.plans().getFirst().plan().weights().getFirst();
        assertThat(target.weightKg()).isEqualTo("50");assertThat(target.setCount()).isEqualTo(2);assertThat(target.minReps()).isEqualTo(5);assertThat(target.maxReps()).isEqualTo(8);
        assertThat(target.original().initialWeightKg()).isEqualTo("60");assertThat(period.source().days().getFirst().routine().id()).isEqualTo(id);assertThat(originals()).isEqualTo(before);
        assertThatThrownBy(()->jdbc.update("UPDATE deload_periods SET source_snapshot='{}' WHERE id=?",period.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE deload_temporary_plans SET initial_plan='{}' WHERE period_id=?",period.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void duplicateRequestIsIdempotentButDifferentPayloadOrActivePeriodIsRejected() {
        weight(2,1,1);var req=request(preview(rest()));var first=service().start(owner,req);assertThat(service().start(owner,req)).isEqualTo(first);
        conflict(()->service().start(owner,new DeloadPeriodRequests.Start(0,req.requestId(),"f".repeat(64),null,rest())),"DELOAD_REQUEST_CONFLICT");
        conflict(()->start(rest()),"DELOAD_ACTIVE_PERIOD");assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_periods WHERE user_id=?",Integer.class,owner)).isEqualTo(1);
    }
    private static final String WEEKLY = "/api/v1/weekly-schedule";

    private JsonNode weekly() throws Exception { return ok(browser.get(WEEKLY)); }

    private Map<String,Object> weeklyConfig(JsonNode view) {
        return new LinkedHashMap<>(Map.of("dataGeneration","0","expectedStateVersion",view.get("stateVersion").asString()));
    }

    private JsonNode addPreset(JsonNode view) throws Exception { return addPreset(browser,view); }

    private JsonNode addPreset(Browser client,JsonNode view) throws Exception {
        var response=client.send("POST",WEEKLY+"/presets",JSON.writeValueAsString(weeklyConfig(view)),client.csrf());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private UUID weeklyId(JsonNode view,int position) {
        return UUID.fromString(view.get("presets").get(position).get("id").asString());
    }

    private JsonNode savePreset(JsonNode view,UUID id,String version,List<?> assignments) throws Exception {
        var body=weeklyConfig(view);
        body.put("expectedPresetVersion",version);body.put("assignments",assignments);
        return ok(browser.send("PUT",WEEKLY+"/presets/"+id+"/assignments",JSON.writeValueAsString(body),browser.csrf()));
    }

    private Map<String,Object> rotationBody(JsonNode view,boolean enabled,UUID... order) {
        var body=weeklyConfig(view);
        body.put("autoEnabled",enabled);
        body.put("presets",Arrays.stream(order).map(id->Map.of("id",id,"rotationIncluded",enabled)).toList());
        return body;
    }

    private JsonNode setRotation(JsonNode view,boolean enabled,UUID... order) throws Exception {
        return ok(browser.send("PUT",WEEKLY+"/rotation",JSON.writeValueAsString(rotationBody(view,enabled,order)),browser.csrf()));
    }

    private com.overload.overload_server.routine.WeeklyScheduleRotation rotation() {
        return app.getBean(com.overload.overload_server.routine.WeeklyScheduleRotation.class);
    }

    private long journalSize() {
        return jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Long.class,owner);
    }

    private String renameBody(JsonNode view, int index, String name) {
        var body = weeklyConfig(view);
        body.put("expectedPresetVersion", view.get("presets").get(index).get("presetVersion").asString());
        body.put("name", name);
        return JSON.writeValueAsString(body);
    }

    @Test void renamingPreservesRotationAndWorkoutOriginsAndSharesTheAssignmentVersion() throws Exception {
        weight(2, 1, 1);
        UUID routine = planRoutine();
        schedule(routine, 1);
        var two = addPreset(weekly());
        assertThat(two.get("presets").get(0).get("name").asString()).isEqualTo("01 주간 일정");
        assertThat(two.get("presets").get(1).get("name").asString()).isEqualTo("02 주간 일정");
        UUID first = weeklyId(two, 0), second = weeklyId(two, 1);
        var on = setRotation(two, true, first, second);
        clock(on.get("nextRotationAt").asString());
        rotation().runBatch();
        var before = weekly();
        assertThat(before.get("activePresetId").asString()).isEqualTo(second.toString());
        var protectedRows = originals();
        String path = WEEKLY + "/presets/" + second;
        String rename = renameBody(before, 1, "  훈련 주간  ");
        var saved = ok(browser.send("PUT", path + "/name", rename, browser.csrf()));
        var expected = (tools.jackson.databind.node.ObjectNode) JSON.readTree(before.toString());
        var changed = (tools.jackson.databind.node.ObjectNode) expected.get("presets").get(1);
        changed.put("name", "훈련 주간");
        changed.put("presetVersion", "1");
        assertThat(saved).isEqualTo(expected).isEqualTo(weekly());
        assertThat(originals()).isEqualTo(protectedRows);
        assertThat(ok(browser.send("PUT", path + "/name", renameBody(saved, 1, "훈련 주간"), browser.csrf())))
                .isEqualTo(saved);
        var stale = browser.send("PUT", path + "/name", rename, browser.csrf());
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(stale.body()).get("code").asString()).isEqualTo("PRESET_VERSION_CONFLICT");
        var assignment = weeklyConfig(before);
        assignment.put("expectedPresetVersion", "0");
        assignment.put("assignments", List.of(Map.of("dayOfWeek", 2, "routineId", routine)));
        var staleAssignment = browser.send("PUT", path + "/assignments", JSON.writeValueAsString(assignment), browser.csrf());
        assertThat(staleAssignment.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(staleAssignment.body()).get("code").asString()).isEqualTo("PRESET_VERSION_CONFLICT");
        var reordered = setRotation(saved, false, second, first);
        assertThat(weeklyId(reordered, 0)).isEqualTo(second);
        assertThat(reordered.get("presets").get(0).get("name").asString()).isEqualTo("훈련 주간");
        assertThat(reordered.get("presets").get(1).get("name").asString()).isEqualTo("02 주간 일정");
    }

    @Test void renameRejectsMissingDeletedForeignAndInvalidPresetsWithoutChangingState() throws Exception {
        var view = addPreset(weekly());
        UUID id = weeklyId(view, 1);
        String path = WEEKLY + "/presets/" + id;
        String rename = renameBody(view, 1, "이름");
        assertThat(browser.send("PUT", path + "/name", rename, null).statusCode()).isEqualTo(403);
        assertThat(browser.send("PUT", path + "/name?userId=" + owner, rename, browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.send("PUT", path + "/name", renameBody(view, 1, "　"), browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.send("PUT", path + "/name", rename.replace("\"expectedStateVersion\":\"1\"", "\"expectedStateVersion\":\"0\""), browser.csrf()).statusCode()).isEqualTo(409);
        try (var other = new Browser()) {
            other.login();
            var own = ok(other.get(WEEKLY));
            var foreign = other.send("PUT", path + "/name", renameBody(own, 0, "외부 변경"), other.csrf());
            assertThat(foreign.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(foreign.body()).get("code").asString()).isEqualTo("PRESET_NOT_FOUND");
        }
        assertThat(weekly()).isEqualTo(view);
        var delete = weeklyConfig(view);
        delete.put("expectedPresetVersion", "0");
        var remaining = ok(browser.send("DELETE", path, JSON.writeValueAsString(delete), browser.csrf()));
        for (UUID missing : List.of(id, UUID.randomUUID())) {
            var failure = browser.send("PUT", WEEKLY + "/presets/" + missing + "/name", renameBody(remaining, 0, "없음"), browser.csrf());
            assertThat(failure.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(failure.body()).get("code").asString()).isEqualTo("PRESET_NOT_FOUND");
        }
    }

    @Test void selectedInactiveSourceIsFrozenWithoutApplyingItAndMondayReturnKeepsA() throws Exception {
        weight(2,1,1);
        UUID general=planRoutine(), selected=planRoutine();
        schedule(general,1);
        var two=addPreset(weekly());
        UUID a=weeklyId(two,0), b=weeklyId(two,1);
        two=savePreset(two,b,"0",List.of(Map.of("dayOfWeek",2,"routineId",selected)));
        var on=setRotation(two,true,a,b);
        assertThat(on.get("nextRotationAt").asString()).isEqualTo("2026-11-08T15:00:00Z");
        assertThat(ok(browser.get(PATH+"/options")).get("sourcePresetId").asString()).isEqualTo(a.toString());
        assertThat(ok(browser.get(PATH+"/options?presetId="+b)).get("sourcePresetId").asString()).isEqualTo(b.toString());
        assertThat(browser.get(PATH+"/options?presetId="+UUID.randomUUID()).statusCode()).isEqualTo(404);

        var choice=new Choice(Method.KEEP,Split.ORIGINAL,List.of());
        var preview=ok(browser.send("POST",PATH+"/preview",JSON.writeValueAsString(Map.of("dataGeneration","0",
                "presetId",b,"method",choice.method(),"split",choice.split(),"dates",List.of())),browser.csrf()));
        String requestId=UUID.randomUUID().toString();
        var body=JSON.writeValueAsString(Map.of("dataGeneration","0","requestId",requestId,"presetId",b,
                "previewToken",preview.get("previewToken").asString(),"method",choice.method(),"split",choice.split(),"dates",List.of()));
        var started=ok(browser.send("POST",PATH,body,browser.csrf()));
        var source=started.get("period").get("source");
        assertThat(source.get("presetId").asString()).isEqualTo(b.toString());
        assertThat(source.get("presetVersion").asString()).isEqualTo("1");
        assertThat(source.has("scheduleVersion")).isFalse();
        assertThat(source.get("days").get(0).get("routine").get("id").asString()).isEqualTo(selected.toString());
        assertThat(started.get("period").get("plans").size()).isEqualTo(1);
        assertThat(ok(browser.send("POST",PATH,body,browser.csrf()))).isEqualTo(started);
        var paused=weekly();
        assertThat(paused.get("activePresetId").asString()).isEqualTo(a.toString());
        assertThat(paused.get("autoEnabled").asBoolean()).isTrue();
        assertThat(paused.get("nextRotationAt").isNull()).isTrue();
        assertThat(journalSize()).isEqualTo(1);
        assertScheduleProtected(browser.send("PUT",WEEKLY+"/rotation",
                JSON.writeValueAsString(rotationBody(paused,false,a,b)),browser.csrf()));
        assertScheduleProtected(browser.send("PUT", WEEKLY + "/presets/" + a + "/name",
                renameBody(paused, 0, "차단된 이름"), browser.csrf()));

        var period=service().current(owner).period();
        lifecycle().end(owner,period.id(),new DeloadPeriodRequests.End(0,0,UUID.randomUUID()),false);
        var resumed=weekly();
        assertThat(resumed.get("activePresetId").asString()).isEqualTo(a.toString());
        assertThat(resumed.get("nextRotationAt").asString()).isEqualTo("2026-11-15T15:00:00Z");
        clock("2026-11-08T15:00:00Z");
        rotation().runBatch();
        assertThat(weekly()).isEqualTo(resumed);
        assertThat(journalSize()).isEqualTo(1);
        clock("2026-11-15T15:00:00Z");
        rotation().runBatch();
        assertThat(weekly().get("activePresetId").asString()).isEqualTo(b.toString());
        assertThat(journalSize()).isEqualTo(2);
    }

    @Test void upperLowerOptionsPreviewAndHttpStartPersistBothDatedPlans() throws Exception {
        weight(2, 1, 1);
        var upper = planRoutine();
        var lower = planRoutine();
        jdbc.update("UPDATE standard_exercise SET ppl_split='LEGS' WHERE id=(SELECT standard_exercise_id FROM routine_weight_placements WHERE routine_id=?)", lower);
        schedule(upper, 1, 3, 5);
        var assignments = List.of(new WeeklySchedule.Assignment(1, upper), new WeeklySchedule.Assignment(3, lower), new WeeklySchedule.Assignment(5, upper));
        jdbc.update("UPDATE weekly_schedule_presets SET assignments=?::jsonb WHERE user_id=?", JSON.writeValueAsString(assignments), owner);
        var before = originals();

        var options = ok(browser.get(PATH + "/options")).get("options");
        assertThat(options).anySatisfy(option -> {
            assertThat(option.get("split").asString()).isEqualTo("UPPER_LOWER");
            assertThat(option.get("available").asBoolean()).isTrue();
        });
        var dates = List.of(EmailOtpFixtures.CLOCK.instant().atZone(ZoneId.of("Asia/Seoul")).toLocalDate().plusDays(4),
                EmailOtpFixtures.CLOCK.instant().atZone(ZoneId.of("Asia/Seoul")).toLocalDate().plusDays(1));
        var body = new LinkedHashMap<String, Object>(Map.of(
                "dataGeneration", "0", "method", "TWO", "split", "UPPER_LOWER", "dates", dates));
        var preview = ok(browser.send("POST", PATH + "/preview", JSON.writeValueAsString(body), browser.csrf()));
        var plans = preview.get("generated").get("plans");
        assertThat(plans.get(0).get("tag").asString()).isEqualTo("UPPER");
        assertThat(plans.get(1).get("tag").asString()).isEqualTo("LOWER");
        assertThat(plans.get(0).get("date").asString()).isEqualTo(dates.getFirst().toString());
        assertThat(plans.get(1).get("date").asString()).isEqualTo(dates.getLast().toString());
        body.put("previewToken", preview.get("previewToken").asString());
        body.put("requestId", UUID.randomUUID());
        var started = ok(browser.send("POST", PATH, JSON.writeValueAsString(body), browser.csrf())).get("period");
        assertThat(started.get("currentSplit").asString()).isEqualTo("UPPER_LOWER");
        var current = ok(browser.get(PATH + "/current")).get("period");
        assertThat(current.get("plans")).hasSize(2).allSatisfy(plan -> {
            assertThat(plan.get("current").get("weights")).hasSize(1);
            assertThat(plan.get("plan")).isEqualTo(plan.get("plannedDate").asString().equals(dates.getFirst().toString()) ? plans.get(0) : plans.get(1));
        });
        assertThat(originals()).isEqualTo(before);
    }

    @Test void currentSplitAndPrimaryChangesStaleThePreviewButNeverRewriteStartedPlans() {
        weight(2,1,1);
        UUID routine = planRoutine();
        schedule(routine,1,3,5);
        UUID standard = jdbc.queryForObject("SELECT standard_exercise_id FROM routine_weight_placements WHERE routine_id=?", UUID.class, routine);
        var choice = new Choice(Method.TWO,Split.EQUAL,List.of());
        var old = preview(choice);
        var reviews = app.getBean(CatalogReviewService.class);
        var original = reviews.get(standard);
        var split = editClassification(reviews, original, PplSplit.PULL, FrontBackSplit.BACK, original.content().primary());
        conflict(() -> service().start(owner,request(old)), "DELOAD_PREVIEW_STALE");

        var current = preview(choice);
        var replacement = UUID.randomUUID();
        jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'BACK','arbitrary target')", replacement);
        var remapped = editClassification(reviews, split, PplSplit.PUSH, FrontBackSplit.FRONT, List.of(replacement));
        conflict(() -> service().start(owner,request(current)), "DELOAD_PREVIEW_STALE");

        var started = start(choice).period();
        var sealed = jdbc.queryForMap("SELECT source_snapshot,source_hash FROM deload_periods WHERE id=?", started.id());
        var plans = jdbc.queryForList("SELECT * FROM deload_temporary_plans WHERE period_id=? ORDER BY position", started.id());
        assertThat(started.source().classifications()).singleElement().satisfies(c -> {
            assertThat(c.pplSplit()).isEqualTo("PUSH");
            assertThat(c.frontBackSplit()).isEqualTo("FRONT");
            assertThat(c.primary()).extracting(Muscle::id).containsExactly(replacement);
        });
        editClassification(reviews, remapped, PplSplit.PULL, FrontBackSplit.BACK, original.content().primary());

        assertThat(jdbc.queryForMap("SELECT source_snapshot,source_hash FROM deload_periods WHERE id=?", started.id())).isEqualTo(sealed);
        assertThat(jdbc.queryForList("SELECT * FROM deload_temporary_plans WHERE period_id=? ORDER BY position", started.id())).isEqualTo(plans);
        assertThat(service().current(owner).period().plans()).isEqualTo(started.plans());
    }

    private static CatalogReviewService.Review editClassification(CatalogReviewService reviews, CatalogReviewService.Review review,
            PplSplit ppl, FrontBackSplit frontBack, List<UUID> primary) {
        var current = review.content();
        var edited = new CatalogReviewService.Content(current.name(), current.aliases(), current.exerciseType(), current.recordMethod(),
                current.equipmentDescription(), current.jointType(), current.instructionsKo(), primary, current.secondary(),
                ppl, frontBack, current.reviewedRegionCode(), current.muscleTargetsReviewed(), true);
        return reviews.replace(review.id(), new CatalogReviewService.Change(review.updatedAt(), edited, null));
    }

    @Test void explicitSourceSurvivesReorderingButEditOrDeletionInvalidatesStart() throws Exception {
        weight(2,1,1);
        UUID selected=planRoutine();
        var two=addPreset(weekly());
        UUID a=weeklyId(two,0), b=weeklyId(two,1);
        var assigned=savePreset(two,b,"0",List.of(Map.of("dayOfWeek",2,"routineId",selected)));
        var choice=new Choice(Method.KEEP,Split.ORIGINAL,List.of());
        var old=service().preview(owner,0,b,choice);
        var reordered=setRotation(assigned,false,b,a);
        assertThat(service().preview(owner,0,b,choice).previewToken()).isEqualTo(old.previewToken());
        var changed=savePreset(reordered,b,"1",List.of());
        var oldRequest=new DeloadPeriodRequests.Start(0,UUID.randomUUID(),old.previewToken(),b,old.choice());
        conflict(()->service().start(owner,oldRequest),"DELOAD_PREVIEW_STALE");

        var newest=service().preview(owner,0,b,rest());
        var body=weeklyConfig(changed);body.put("expectedPresetVersion","2");
        ok(browser.send("DELETE",WEEKLY+"/presets/"+b,JSON.writeValueAsString(body),browser.csrf()));
        var removed=new DeloadPeriodRequests.Start(0,UUID.randomUUID(),newest.previewToken(),b,newest.choice());
        conflict(()->service().start(owner,removed),"DELOAD_PREVIEW_STALE");
        assertThat(journalSize()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void cancellationAndDelayedAutoCompletionRestartAfterActualReturnMonday(boolean cancel) throws Exception {
        weight(2,1,1);
        var two=addPreset(weekly());
        UUID a=weeklyId(two,0), b=weeklyId(two,1);
        setRotation(two,true,a,b);
        var period=start(rest()).period();
        clock(cancel?"2026-11-09T03:00:00Z":"2026-11-23T03:00:00Z");
        rotation().runBatch();
        assertThat(weekly().get("nextRotationAt").isNull()).isTrue();
        if(cancel) lifecycle().end(owner,period.id(),new DeloadPeriodRequests.End(0,0,UUID.randomUUID()),true);
        else lifecycle().completeDuePeriods();
        var resumed=weekly();
        assertThat(resumed.get("activePresetId").asString()).isEqualTo(a.toString());
        assertThat(resumed.get("nextRotationAt").asString()).isEqualTo(cancel?"2026-11-15T15:00:00Z":"2026-11-29T15:00:00Z");
        rotation().runBatch();
        assertThat(weekly()).isEqualTo(resumed);
        assertThat(journalSize()).isEqualTo(1);
        clock(cancel?"2026-11-15T15:00:00Z":"2026-11-29T15:00:00Z");
        rotation().runBatch();
        assertThat(weekly().get("activePresetId").asString()).isEqualTo(b.toString());
        assertThat(journalSize()).isEqualTo(1);
    }

    @Test void firstTickAfterRestartCompletesG5AndCatchesUpAnotherOwnerWithoutMovingReturningPreset() throws Exception {
        weight(2,1,1);
        UUID normalRoutine=planRoutine(), excludedRoutine=planRoutine();
        var four=addPreset(addPreset(addPreset(weekly())));
        UUID first=weeklyId(four,0), returning=weeklyId(four,1), following=weeklyId(four,2), excluded=weeklyId(four,3);
        four=savePreset(four,returning,"0",List.of(Map.of("dayOfWeek",2,"routineId",normalRoutine)));
        four=savePreset(four,excluded,"0",List.of(Map.of("dayOfWeek",1,"routineId",excludedRoutine)));
        var command=rotationBody(four,true,first,returning,following);
        command.put("presets",List.of(Map.of("id",first,"rotationIncluded",true),Map.of("id",returning,"rotationIncluded",true),
                Map.of("id",following,"rotationIncluded",true),Map.of("id",excluded,"rotationIncluded",false)));
        ok(browser.send("PUT",WEEKLY+"/rotation",JSON.writeValueAsString(command),browser.csrf()));
        clock("2026-11-09T03:00:00Z");
        rotation().runBatch();
        var active=weekly();
        assertThat(active.get("activePresetId").asString()).isEqualTo(returning.toString());

        var preview=service().preview(owner,0,excluded,new Choice(Method.KEEP,Split.ORIGINAL,List.of()));
        var request=new DeloadPeriodRequests.Start(0,UUID.randomUUID(),preview.previewToken(),excluded,preview.choice());
        var period=service().start(owner,request).period();
        assertThat(period.source().presetId()).isEqualTo(excluded);
        assertThat(period.plans().getFirst().plan().weights().getFirst().sourceRoutineId()).isEqualTo(excludedRoutine);
        assertThat(weekly().get("nextRotationAt").isNull()).isTrue();
        long before=journalSize();

        try(var other=new Browser()) {
            other.login();
            UUID otherOwner=UUID.fromString(ok(other.get("/__otp_test__/me")).get("id").asString());
            var three=addPreset(other,addPreset(other,ok(other.get(WEEKLY))));
            UUID later=weeklyId(three,2);
            var enable=rotationBody(three,true,weeklyId(three,0),weeklyId(three,1),later);
            enable.put("timeZone","Asia/Seoul");
            var otherOn=ok(other.send("PUT",WEEKLY+"/rotation",JSON.writeValueAsString(enable),other.csrf()));
            assertThat(otherOn.get("nextRotationAt").asString()).isEqualTo("2026-11-15T15:00:00Z");

            clock("2026-11-23T03:00:00Z");
            app.close();
            try {
                // The scheduler's first tick is immediate. The next tick is 60 seconds later.
                boot(true);
                var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(System.nanoTime()<deadline && !later.equals(jdbc.queryForObject(
                        "SELECT active_preset_id FROM weekly_schedule_state WHERE user_id=?",UUID.class,otherOwner))) {
                    Thread.sleep(25);
                }
                var caughtUp=ok(other.get(WEEKLY));
                assertThat(caughtUp.get("activePresetId").asString()).isEqualTo(later.toString());
                assertThat(caughtUp.get("stateVersion").asInt()).isEqualTo(otherOn.get("stateVersion").asInt()+1);
                assertThat(caughtUp.get("appliedScheduleVersion")).isEqualTo(otherOn.get("appliedScheduleVersion"));
                assertThat(caughtUp.get("nextRotationAt").asString()).isEqualTo("2026-11-29T15:00:00Z");

                var ended=service().detail(owner,period.id()).period();
                assertThat(ended.endReason()).isEqualTo("AUTOMATIC_COMPLETION");
                assertThat(ended.processedAt()).isEqualTo(Instant.parse("2026-11-23T03:00:00Z"));
                assertThat(ended.source()).isEqualTo(period.source());
                var restored=weekly();
                assertThat(restored.get("activePresetId").asString()).isEqualTo(returning.toString());
                assertThat(restored.get("nextRotationAt").asString()).isEqualTo("2026-11-29T15:00:00Z");
                assertThat(journalSize()).isEqualTo(before);
            } finally {
                // Drain G3/G4 from the first tick before moving the fixture clock to another week.
                app.close();
                boot();
            }

            clock("2026-11-29T15:00:00Z");
            rotation().runBatch();
            assertThat(weekly().get("activePresetId").asString()).isEqualTo(following.toString());
            assertThat(journalSize()).isEqualTo(before+1);
        }
    }

    @Test void rotationWriteFailureRollsBackPeriodStartAndCancellation() throws Exception {
        weight(2,1,1);
        var two=addPreset(weekly());
        var on=setRotation(two,true,weeklyId(two,0),weeklyId(two,1));
        var request=request(preview(rest()));
        WorkoutReadFixtures.observer=event->{
            if(event.before()&&event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("update weekly_schedule_state"))
                throw new org.springframework.dao.DataAccessResourceFailureException("isolated cursor write failure");
        };
        try {
            assertThatThrownBy(()->service().start(owner,request))
                    .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
        } finally { WorkoutReadFixtures.observer=null; }
        assertThat(service().current(owner).period()).isNull();
        assertThat(weekly()).isEqualTo(on);

        var period=service().start(owner,request).period();
        var paused=weekly();
        var end=new DeloadPeriodRequests.End(0,0,UUID.randomUUID());
        WorkoutReadFixtures.observer=event->{
            if(event.before()&&event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("update weekly_schedule_state"))
                throw new org.springframework.dao.DataAccessResourceFailureException("isolated cursor restore failure");
        };
        try {
            assertThatThrownBy(()->lifecycle().end(owner,period.id(),end,true))
                    .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
        } finally { WorkoutReadFixtures.observer=null; }
        assertThat(service().current(owner).period().status()).isEqualTo("ACTIVE");
        assertThat(weekly()).isEqualTo(paused);
        assertThat(lifecycle().end(owner,period.id(),end,true).period().status()).isEqualTo("CANCELLED");
        assertThat(weekly().get("nextRotationAt").isNull()).isFalse();
    }

    @Test void sourceScheduleEligibilityAndDateChangesInvalidatePreview() {
        weight(2,1,1);UUID id=planRoutine();schedule(id,1);var c=new Choice(Method.KEEP,Split.ORIGINAL,List.of());var old=request(preview(c));
        jdbc.update("UPDATE routines SET name='changed',version=version+1 WHERE id=?",id);conflict(()->service().start(owner,old),"DELOAD_PREVIEW_STALE");
        var staleSchedule=request(preview(c));
        jdbc.update("UPDATE weekly_schedule_presets SET assignments='[]',preset_version=preset_version+1 WHERE user_id=?",owner);
        conflict(()->service().start(owner,staleSchedule),"DELOAD_PREVIEW_STALE");
    }
    @Test void tomorrowRequiresFreshPreviewAndTodayActivityRevalidatesEligibility() {
        weight(2,1,1);var old=request(preview(rest()));clock("2026-11-09T03:00:00Z");conflict(()->service().start(owner,old),"DELOAD_PREVIEW_STALE");
        weight(7,1,1);conflict(()->start(rest()),"DELOAD_NOT_ELIGIBLE");assertThat(service().current(owner).period()).isNull();
    }
    void previousCompleted(LocalDate date) {
        var at=date.atTime(13,0).atZone(ZoneId.of("Asia/Seoul")).toInstant();
        jdbc.update("INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,start_date,time_zone,status,version,method,split,source_snapshot,closed_at,closed_date,updated_at) VALUES (?,?,0,?,?,?, ?,?,'Asia/Seoul','COMPLETED',1,'REST','REST','{}',?,?,?)",UUID.randomUUID(),owner,UUID.randomUUID(),"a".repeat(64),"b".repeat(64),Timestamp.from(at.minus(Duration.ofDays(2))),date.minusDays(2),Timestamp.from(at),date,Timestamp.from(at));
    }
    @Test void testTierCanRestartSameDayAndCancelLateWithWorkoutProtection() {
        var regular = owner;
        weight(2, 1, 1);
        var free = start(rest()).period();
        var tx = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
        var accounts = tx.execute(status -> List.of(BaselineAccountFixture.provisionInternal(app),
            BaselineAccountFixture.lockPublicDemo(app, 0)));
        var analysis = app.getBean(DeloadAnalysisRepository.class);
        var views = app.getBean(DeloadAnalysisService.class);
        var sixWeeks = new DeloadAnalysisService.Fraction("6", "1");
        assertThat(views.read(owner).displayWeeks()).isNull();
        for (var account : accounts) {
            owner = account.id();
            clock("2026-11-08T03:00:00Z");
            DeloadScenarioClock.bindNewAccount(analysis, owner);
            assertThat(views.read(owner).displayWeeks()).isEqualTo(sixWeeks);
            var period = start(rest()).period();
            assertThat(views.read(owner).displayWeeks()).isEqualTo(sixWeeks);
            lifecycle().end(owner, period.id(), new DeloadPeriodRequests.End(0, 0, UUID.randomUUID()), false);
            var completed = views.read(owner);
            assertThat(completed.displayWeeks()).isEqualTo(sixWeeks);
            assertThat(completed.confirmedWeeks()).isNull();
            assertThat(completed.epoch()).isNotEqualTo("0");
            assertThat(completed.recommendationReady()).isFalse();
            var sameDay = service().eligibility(owner);
            assertThat(sameDay.activePeriod()).isFalse();
            assertThat(sameDay.eligibility().eligible()).isTrue();
            assertThat(sameDay.eligibility().reasons()).isEmpty();
            var preview = preview(rest());
            assertThat(preview.eligibility()).isEqualTo(sameDay.eligibility());
            var restart = service().start(owner, request(preview)).period();
            assertThat(restart.id()).isNotEqualTo(period.id());
            assertThat(service().current(owner).period().id()).isEqualTo(restart.id());
            conflict(() -> start(rest()), "DELOAD_ACTIVE_PERIOD");
            clock("2026-11-08T03:00:01Z");
            lifecycle().end(owner, restart.id(), new DeloadPeriodRequests.End(0, 0, UUID.randomUUID()), false);
            lifecycle().returnToGeneral(owner, restart.id(), 0);
            assertThat(service().current(owner).period().id()).isEqualTo(restart.id());
            assertThat(app.getBean(DeloadPeriods.class).generalWriteBlocked(owner, 0)).isFalse();
            assertThat(app.getBean(DeloadPeriods.class).generalStartBlocked(owner, 0, EmailOtpFixtures.CLOCK.instant())).isFalse();
            assertThat(service().detail(owner, period.id()).period().returnedToGeneral()).isFalse();
        }
        clock("2026-11-09T03:05:00Z");
        for (var account : accounts) {
            owner = account.id();
            var eligibility = service().eligibility(owner).eligibility();
            assertThat(eligibility.afterPreviousCompletion()).isFalse();
            assertThat(eligibility.eligible()).isTrue();
            weight(7, 1, 1);
            var today = service().eligibility(owner).eligibility();
            assertThat(today.afterPreviousCompletion()).isTrue();
            assertThat(today.todayClear()).isFalse();
            assertThat(today.reasons()).isEmpty();
            var sameDay = start(rest()).period();
            lifecycle().end(owner, sameDay.id(), new DeloadPeriodRequests.End(0, 0, UUID.randomUUID()), true);
        }
        clock("2026-11-10T03:05:00Z");
        for (var account : accounts) {
            owner = account.id();
            var eligibility = service().eligibility(owner).eligibility();
            assertThat(eligibility.afterPreviousCompletion()).isTrue();
            assertThat(eligibility.recentActual()).isTrue();
            var restarted = start(rest()).period();
            assertThat(restarted.status()).isEqualTo("ACTIVE");
            assertThat(views.read(owner).displayWeeks()).isEqualTo(sixWeeks);
            var epoch = views.read(owner).epoch();
            lifecycle().end(owner, restarted.id(), new DeloadPeriodRequests.End(0, 0, UUID.randomUUID()), true);
            assertThat(views.read(owner).epoch()).isEqualTo(epoch);
            assertThat(views.read(owner).displayWeeks()).isEqualTo(sixWeeks);
            var withoutDates = start(new Choice(Method.FREE, Split.FREE, List.of())).period();
            assertThat(withoutDates.status()).isEqualTo("ACTIVE");
            assertThat(withoutDates.plans()).isEmpty();
        }
        owner = accounts.getFirst().id();
        var test = service().current(owner).period();
        clock("2026-11-22T03:05:00Z");
        conflict(() -> lifecycle().end(regular, free.id(), endRequest(free), true), "DELOAD_AUTO_COMPLETION_DUE");
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", regular);
        conflict(() -> lifecycle().end(regular, free.id(), endRequest(free), true), "DELOAD_AUTO_COMPLETION_DUE");
        jdbc.update("DELETE FROM exercise_video_access WHERE user_id=?", regular);
        var cancelled = lifecycle().end(owner, test.id(), endRequest(test), true).period();
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.closedDate()).isEqualTo(test.maximumEndDate());
        var protection = app.getBean(DeloadPeriods.class);
        assertThat(protection.stoppedDates(owner, 0, LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-23")))
            .containsExactlyInAnyOrder(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-21"));
        assertThat(protection.generalStartBlocked(owner, 0, Instant.parse("2026-11-21T03:00:00Z"))).isTrue();
        assertThat(protection.generalStartBlocked(owner, 0, EmailOtpFixtures.CLOCK.instant())).isFalse();

        lifecycle().completeDuePeriods();
        for (var account : accounts) {
            assertThat(service().current(account.id()).period()).isNull();
            var after = views.read(account.id());
            assertThat(after.displayWeeks()).isEqualTo(sixWeeks);
            assertThat(after.confirmedWeeks()).isNull();
            assertThat(after.recommendationReady()).isFalse();
            assertThat(service().current(account.id()).period()).isNull();
        }
    }

    @Test void completionRequiresActualActivityAfterItsClosingInstant() {
        weight(0,1,1);previousCompleted(monday.plusDays(2));assertThat(service().eligibility(owner).eligibility().afterPreviousCompletion()).isFalse();
        weight(2,1,1);assertThat(service().eligibility(owner).eligibility().afterPreviousCompletion()).isFalse();
        seed(owner,0,2,at(2).plusSeconds(7200),1,1,"FINISHED",false,false);assertThat(service().eligibility(owner).eligibility().afterPreviousCompletion()).isTrue();
        weight(3,1,1);assertThat(service().eligibility(owner).eligibility().eligible()).isTrue();
    }
    @Test void concurrentPeriodStartsCreateExactlyOneAndRetryReturnsWinner()throws Exception {
        weight(2,1,1);var p=preview(rest());var a=request(p);var b=request(p);var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=List.of(pool.submit(()->{gate.await();try{return service().start(owner,a).period().id().toString();}catch(DeloadPeriodFailure e){return e.code;}}),pool.submit(()->{gate.await();try{return service().start(owner,b).period().id().toString();}catch(DeloadPeriodFailure e){return e.code;}}));gate.countDown();
            var values=List.of(results.getFirst().get(15,TimeUnit.SECONDS),results.get(1).get(15,TimeUnit.SECONDS));assertThat(values).contains("DELOAD_ACTIVE_PERIOD");assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_periods WHERE user_id=?",Integer.class,owner)).isEqualTo(1);
        }
    }
    @Test void failureDuringChildInsertRollsBackPeriodAndAllChildren() {
        weight(2,1,1);schedule(planRoutine(),1,3);var request=request(preview(new Choice(Method.KEEP,Split.ORIGINAL,List.of())));
        jdbc.execute("CREATE FUNCTION fail_g5_fixture() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.position=1 THEN RAISE EXCEPTION 'fixture rollback'; END IF; RETURN NEW; END $$");jdbc.execute("CREATE TRIGGER fail_g5_fixture BEFORE INSERT ON deload_temporary_plans FOR EACH ROW EXECUTE FUNCTION fail_g5_fixture()");
        try{assertThatThrownBy(()->service().start(owner,request)).isInstanceOf(org.springframework.dao.DataAccessException.class);}finally{jdbc.execute("DROP TRIGGER fail_g5_fixture ON deload_temporary_plans");jdbc.execute("DROP FUNCTION fail_g5_fixture()");}
        assertThat(service().current(owner).period()).isNull();assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_temporary_plans WHERE user_id=?",Integer.class,owner)).isZero();
    }
    @Test void activePeriodBlocksNormalWritesButReadsAndAnalysisToggleRemainAvailable()throws Exception {
        weight(2,1,1);UUID id=planRoutine();schedule(id,1);start(rest());var before=originals();
        var update=Map.of("dataGeneration","0","expectedVersion","0");
        var rejected=browser.send("DELETE","/api/v1/routines/"+id,JSON.writeValueAsString(update),browser.csrf());assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(409);assertThat(JSON.readTree(rejected.body()).get("code").asString()).isEqualTo("DELOAD_ACTIVE_PERIOD");
        String token=browser.csrf();
        var schedule=browser.send("PUT",schedulePath(),JSON.writeValueAsString(Map.of("dataGeneration","0","expectedStateVersion","0","expectedPresetVersion","1","timeZone","Asia/Seoul","assignments",List.of())),token);
        assertScheduleProtected(schedule);
        var view=JSON.readTree(browser.get("/api/v1/weekly-schedule").body());
        String activeId=view.get("activePresetId").asString();
        var config=Map.of("dataGeneration","0","expectedStateVersion","0");
        assertScheduleProtected(browser.send("POST","/api/v1/weekly-schedule/presets",JSON.writeValueAsString(config),token));
        assertScheduleProtected(browser.send("PUT","/api/v1/weekly-schedule/active",
                JSON.writeValueAsString(Map.of("dataGeneration","0","expectedStateVersion","0","presetId",activeId)),token));
        assertScheduleProtected(browser.send("DELETE","/api/v1/weekly-schedule/presets/"+activeId,
                JSON.writeValueAsString(Map.of("dataGeneration","0","expectedStateVersion","0","expectedPresetVersion","1")),token));
        assertThat(JSON.readTree(browser.get("/api/v1/weekly-schedule").body())).isEqualTo(view);
        var start=browser.send("POST","/api/v1/workout-sessions",JSON.writeValueAsString(Map.of("id",UUID.randomUUID(),"dataGeneration","0","routineId",id,"editorDeviceId",UUID.randomUUID(),"startedAt","2026-11-08T03:00:00Z","workoutDate","2026-11-08","startedTimeZone","Asia/Seoul")),browser.csrf());assertThat(start.statusCode()).as(start.body()).isEqualTo(409);
        assertThat(browser.get("/api/v1/routines/"+id).statusCode()).isEqualTo(200);assertThat(originals()).isEqualTo(before);
        var state=app.getBean(DeloadAnalysisRepository.class).current(owner,0);app.getBean(DeloadAnalysisRepository.class).append(owner,0,state.change(false,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant()));assertThat(service().current(owner).period().status()).isEqualTo("ACTIVE");
    }
    @Test void methodPreviewSealsRemainingPlansWithoutChangingTheOriginalPeriod() throws Exception {
        weight(2,1,1);
        schedule(planRoutine(),1,2,3,4,5,6,7);
        var period=start(new Choice(Method.KEEP,Split.ORIGINAL,List.of())).period();
        var today=period.startDate().plusDays(2);
        clock(today.atTime(12,0).atZone(ZoneId.of(period.timeZone())).toInstant().toString());
        var past=period.plans().stream().filter(plan->plan.plannedDate().isBefore(today)).map(plan->plan.id()).toList();
        var path=PATH+"/"+period.id()+"/method";
        var options=ok(browser.get(path+"/options"));
        assertThat(options.get("sourcePresetId").asString()).isEqualTo(period.source().presetId().toString());
        assertThat(options.get("today").asString()).isEqualTo(today.toString());
        var body=Map.of("dataGeneration","0","expectedVersion","0","method","KEEP","split","ORIGINAL","dates",List.of());
        var preview=ok(browser.send("POST",path+"/preview",JSON.writeValueAsString(body),browser.csrf()));
        assertThat(preview.get("generated").get("plans").size()).isEqualTo(5);
        var apply=new HashMap<String,Object>(body);
        apply.put("dates",preview.get("choice").get("dates"));
        apply.put("requestId",UUID.randomUUID());
        apply.put("previewToken","a".repeat(64));
        assertThat(browser.send("PUT",path,JSON.writeValueAsString(apply),browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(service().current(owner).period().version()).isEqualTo("0");
        apply.put("previewToken",preview.get("previewToken").asString());
        var result=ok(browser.send("PUT",path,JSON.writeValueAsString(apply),browser.csrf()));
        assertThat(ok(browser.send("PUT",path,JSON.writeValueAsString(apply),browser.csrf()))).isEqualTo(result);
        var after=service().current(owner).period();
        assertThat(after.id()).isEqualTo(period.id());
        assertThat(after.source()).isEqualTo(period.source());
        assertThat(after.startDate()).isEqualTo(period.startDate());
        assertThat(after.recommendedEndDate()).isEqualTo(period.recommendedEndDate());
        assertThat(after.maximumEndDate()).isEqualTo(period.maximumEndDate());
        assertThat(after.plans().stream().filter(plan->plan.plannedDate().isBefore(today)).map(plan->plan.id()).toList()).containsExactlyElementsOf(past);
        assertThat(JSON.<JsonNode>valueToTree(after.plans().stream().filter(plan->!plan.plannedDate().isBefore(today)).map(plan->plan.plan()).toList()))
            .isEqualTo(preview.get("generated").get("plans"));
    }

    @Test void sameDayReturnReopensOrdinaryStartAcrossDevicesAndKeepsTrainingDayProtected() throws Exception {
        weight(2, 1, 1);
        var routine = planRoutine();
        schedule(routine, 1, 2, 3, 4, 5, 6, 7);
        var period = start(rest()).period();
        var path = PATH + "/" + period.id() + "/return-to-general";
        clock(period.startedAt().plus(java.time.Duration.ofDays(2)).toString());
        var body = "{\"dataGeneration\":\"0\"}";
        assertThat(browser.send("PUT", path, body, browser.csrf()).statusCode()).isEqualTo(409);
        var finish = new DeloadPeriodRequests.End(0, 0, UUID.randomUUID());
        var completed = lifecycle().end(owner, period.id(), finish, false).period();
        var date = completed.closedDate();
        var sameDayId = UUID.randomUUID();
        var device = UUID.randomUUID();
        String startPath = "/api/v1/workout-sessions";
        var sameDay = JSON.writeValueAsString(Map.of("id", sameDayId, "dataGeneration", "0", "routineId", routine,
            "editorDeviceId", device, "startedAt", completed.closedAt().toString(), "workoutDate", date.toString(), "startedTimeZone", "Asia/Seoul"));
        assertScheduleProtected(browser.send("POST", startPath, sameDay, browser.csrf()));
        var originals = originals();
        var scheduleBefore = weekly();
        var analysis = app.getBean(DeloadAnalysisRepository.class).current(owner, 0);
        var g4 = app.getBean(DeloadWeeklyCandidates.class);
        var expectedWeek = g4.calculate(owner, 0, analysis.epoch(), monday);
        assertThat(browser.send("PUT", path, body, null).statusCode()).isEqualTo(403);
        assertThat(browser.send("PUT", path, "{\"dataGeneration\":\"1\"}", browser.csrf()).statusCode()).isEqualTo(409);
        var returned = ok(browser.send("PUT", path, body, browser.csrf())).get("period");
        assertThat(returned.get("returnedToGeneral").asBoolean()).isTrue();
        assertThat(ok(browser.send("PUT", path, body, browser.csrf())).get("period")).isEqualTo(returned);
        assertThat(lifecycle().end(owner, period.id(), finish, false).period().closedAt()).isEqualTo(completed.closedAt());
        assertThat(originals()).isEqualTo(originals);
        assertThat(weekly()).isEqualTo(scheduleBefore);
        var overview = ok(browser.get("/api/v1/statistics/overview?fromDate=" + period.startDate() + "&toDateExclusive=" + date.plusDays(1)));
        assertThat(overview.get("plannedDays").size()).isEqualTo(3);
        assertThat(overview.get("plannedDays")).allSatisfy(day -> assertThat(day.get("status").asString()).isEqualTo("REST"));
        assertThat(overview.get("statistics").get("plannedWorkoutDays").asInt()).isZero();
        assertThat(app.getBean(DeloadAnalysisRepository.class).current(owner, 0)).isEqualTo(analysis);
        assertThat(g4.calculate(owner, 0, analysis.epoch(), monday)).usingRecursiveComparison()
            .ignoringFields("observedAt").isEqualTo(expectedWeek);
        var protection = app.getBean(DeloadPeriods.class);
        assertThat(protection.stoppedDates(owner, 0, date, date.plusDays(2))).containsExactly(date);
        assertThat(protection.generalWriteBlocked(owner, 0)).isFalse();
        clock(completed.closedAt().plusSeconds(300).toString());
        JsonNode sameDayStart;
        try (var other = new Browser()) {
            other.login(browser.email);
            assertThat(ok(other.get(PATH + "/current")).get("period")).isEqualTo(returned);
            var started=other.send("POST", startPath, sameDay, other.csrf());
            assertThat(started.statusCode()).as(started.body()).isIn(200, 201);
            sameDayStart=JSON.readTree(started.body());
        }
        assertThat(jdbc.queryForObject("SELECT deload_period_id IS NULL FROM workout_sessions WHERE id=?",Boolean.class,sameDayId)).isTrue();
        var preCompletion=completed.closedAt().minusSeconds(1);
        assertThat(protection.generalStartBlocked(owner,0,preCompletion)).isTrue();
        var snapshot=(tools.jackson.databind.node.ObjectNode) sameDayStart.at("/snapshot/state");
        var exercise=UUID.fromString(snapshot.at("/appliedPlan/weightExercises/0/sessionExerciseId").asString());
        var set=new WorkoutSnapshotData.SetValue(UUID.randomUUID(),exercise,1,"60",8,completed.closedAt().plusSeconds(120),
            new WorkoutSnapshotData.Context("INITIAL_APPROVED",null),null,"PLATE");
        snapshot.set("performedSets",JSON.valueToTree(List.of(set)));
        var finishWorkout=Map.of("dataGeneration","0","editorDeviceId",device,"writerEpoch","0","localRevision","1",
            "snapshot",snapshot,"endedAt",completed.closedAt().plusSeconds(300).toString());
        ok(browser.send("POST",startPath+"/"+sameDayId+"/finish",JSON.writeValueAsString(finishWorkout),browser.csrf()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=?",Integer.class,sameDayId)).isEqualTo(1);
        var tomorrow = date.plusDays(1).atTime(12, 0).atZone(ZoneId.of("Asia/Seoul")).toInstant();
        var next = JSON.writeValueAsString(Map.of("id", UUID.randomUUID(), "dataGeneration", "0", "routineId", routine,
            "editorDeviceId", device, "startedAt", tomorrow.toString(), "workoutDate", date.plusDays(1).toString(), "startedTimeZone", "Asia/Seoul"));
        clock(tomorrow.toString());
        assertThat(ok(browser.get(PATH + "/current")).get("period").isNull()).isTrue();
        assertThat(browser.send("PUT", path, body, browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(protection.generalStartBlocked(owner, 0, preCompletion)).isTrue();
        app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND workout_date=? AND first_missed_at IS NOT NULL",
            Integer.class, owner, date)).isZero();
        var reviewedWeek = g4.calculate(owner, 0, analysis.epoch(), monday);
        assertThat(reviewedWeek.days()).isEqualTo(expectedWeek.days());
        assertThat(reviewedWeek.e()).isEqualTo(expectedWeek.e());
        assertThat(reviewedWeek.n()).isEqualTo(expectedWeek.n());
        assertThat(browser.send("POST", startPath, next, browser.csrf()).statusCode()).isIn(200, 201);
    }

    @Test void authenticatedApiIsReadOnlyStrictAndIsolated()throws Exception {
        weight(2,1,1);var before=originals();for(String path:List.of("/eligibility","/options","/current")){assertThat(browser.get(PATH+path).statusCode()).isEqualTo(200);assertThat(browser.get(PATH+path+"?userId="+owner).statusCode()).isEqualTo(400);}
        var body=JSON.writeValueAsString(Map.of("dataGeneration","0","method","REST","split","REST","dates",List.of()));var p=ok(browser.send("POST",PATH+"/preview",body,browser.csrf()));assertThat(p.get("previewToken").asString()).hasSize(64);
        assertThat(browser.send("POST",PATH+"/preview",body,null).statusCode()).isEqualTo(403);assertThat(browser.send("POST",PATH+"/preview",body.replace("\"0\"","\"1\""),browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(browser.send("POST",PATH+"/preview",body.replace("{","{\"userId\":\""+owner+"\","),browser.csrf()).statusCode()).isEqualTo(400);
        try(var fresh=new Browser()){assertThat(fresh.get(PATH+"/current").statusCode()).isEqualTo(401);fresh.login();assertThat(ok(fresh.get(PATH+"/current")).get("period").isNull()).isTrue();}
        assertThat(originals()).isEqualTo(before);assertThat(service().current(owner).period()).isNull();
    }
    @Test void g3StopsAtPeriodDatesAndG4HoldsWithoutFakeResetOrAdd() {
        weight(2,1,1);schedule(planRoutine(),1,2,3,4,5,6,7);start(rest());clock("2026-11-16T03:00:00Z");
        app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class).reviewBatch();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND workout_date>='2026-11-08'",Integer.class,owner)).isZero();
        var state=app.getBean(DeloadAnalysisRepository.class).current(owner,0);var week=app.getBean(DeloadWeeklyCandidates.class).calculate(owner,0,state.epoch(),monday.plusWeeks(1));assertThat(week.pending()).contains(DeloadCandidateCalculator.Pending.DELOAD_PERIOD);assertThat(week.e()).isNull();
        var result=app.getBean(DeloadWeeklyFinalization.class).finalizeWeek(owner,0,state.epoch(),monday);assertThat(result.status().name()).isEqualTo("PENDING");
        var rows=app.getBean(DeloadWeeklyRepository.class).rows(owner,0,state.epoch());assertThat(rows.stream().filter(r->r.week().equals(monday)).findFirst().orElseThrow().operation()).isNull();
    }
    @Test void httpStartPersistsOnlyTheAuthenticatedOwnersCurrentGeneration()throws Exception {
        weight(2,1,1);var p=preview(rest());var body=new LinkedHashMap<String,Object>();body.put("dataGeneration","0");body.put("requestId",UUID.randomUUID());body.put("previewToken",p.previewToken());body.put("method","REST");body.put("split","REST");body.put("dates",List.of());
        var response=browser.send("POST",PATH,JSON.writeValueAsString(body),browser.csrf());var value=ok(response);assertThat(value.get("period").get("status").asString()).isEqualTo("ACTIVE");assertThat(value.get("userId").asString()).isEqualTo(owner.toString());assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(ok(browser.send("POST",PATH,JSON.writeValueAsString(body),browser.csrf()))).isEqualTo(value);
    }
    @Test void activePeriodBlocksOriginalRecordCorrectionsAndDeleteWithoutChangingFacts()throws Exception {
        var session=weight(2,1,1);start(rest());var before=originals();var body=JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion","0"));
        var response=browser.send("DELETE","/api/v1/workout-sessions/"+session.id(),body,browser.csrf());assertThat(response.statusCode()).as(response.body()).isEqualTo(409);assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("DELOAD_ACTIVE_PERIOD");assertThat(originals()).isEqualTo(before);
    }
    @Test void databaseEnforcesActiveUniquenessPlanOwnerAndInitialDateRange() {
        weight(2,1,1);schedule(planRoutine(),1);var p=start(new Choice(Method.KEEP,Split.ORIGINAL,List.of())).period();
        assertThatThrownBy(()->jdbc.update("INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at) SELECT ?,user_id,data_generation,?,request_hash,source_hash,started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at FROM deload_periods WHERE id=?",UUID.randomUUID(),UUID.randomUUID(),p.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan) VALUES (?,?,1,?,5,?,'{}')",UUID.randomUUID(),owner,p.id(),p.startDate())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan) VALUES (?,?,0,?,5,?,'{}')",UUID.randomUUID(),owner,p.id(),p.startDate().plusDays(10))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void newSnapshotIsRejectedEvenForInconsistentOutOfBandActiveSessionFixture()throws Exception {
        var session=seed(owner,0,6,at(6),1,0,"ACTIVE",false,false);
        jdbc.update("INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at) VALUES (?,?,0,?,?,?,?,'2026-11-08','Asia/Seoul','ACTIVE',0,'REST','REST','{}',?)",UUID.randomUUID(),owner,UUID.randomUUID(),"a".repeat(64),"b".repeat(64),Timestamp.from(EmailOtpFixtures.CLOCK.instant()),Timestamp.from(EmailOtpFixtures.CLOCK.instant()));
        var device=jdbc.queryForObject("SELECT editor_device_id FROM workout_sessions WHERE id=?",UUID.class,session.id());var standard=jdbc.queryForObject("SELECT standard_exercise_id FROM session_exercises WHERE id=?",UUID.class,session.item());
        var weight=new LinkedHashMap<String,Object>();weight.put("sessionExerciseId",session.item());weight.put("setCount",1);weight.put("minReps",6);weight.put("maxReps",10);weight.put("manufacturerId",null);weight.put("loadType",null);
        var snapshot=Map.of("sessionExercises",List.of(Map.of("id",session.item(),"kind","WEIGHT","standardExerciseId",standard)),"appliedPlan",Map.of("schemaVersion",2,"weightExercises",List.of(weight),"cardioActivities",List.of()),"performedSets",List.of(),"cardioResults",List.of(),"deletedPerformedSetIds",List.of(),"deletedCardioResultIds",List.of(),"approvalRequests",List.of());
        var body=JSON.writeValueAsString(Map.of("dataGeneration","0","editorDeviceId",device,"writerEpoch","0","localRevision","1","snapshot",snapshot));var before=originals();
        var response=browser.send("PUT","/api/v1/workout-sessions/"+session.id()+"/snapshot",body,browser.csrf());assertThat(response.statusCode()).as(response.body()).isEqualTo(409);assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("DELOAD_ACTIVE_PERIOD");assertThat(originals()).isEqualTo(before);
    }
    @Test void normalStartAndDeloadStartSerializeOnOwnerWithoutBothSucceeding()throws Exception {
        weight(2,1,1);UUID id=planRoutine();var p=request(preview(rest()));var token=browser.csrf();var gate=new CountDownLatch(1);
        var body=JSON.writeValueAsString(Map.of("id",UUID.randomUUID(),"dataGeneration","0","routineId",id,"editorDeviceId",UUID.randomUUID(),"startedAt","2026-11-08T03:00:00Z","workoutDate","2026-11-08","startedTimeZone","Asia/Seoul"));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var normal=pool.submit(()->{gate.await();return browser.send("POST","/api/v1/workout-sessions",body,token);});var period=pool.submit(()->{gate.await();try{service().start(owner,p);return true;}catch(DeloadPeriodFailure failure){assertThat(failure.code).isIn("DELOAD_NOT_ELIGIBLE","DELOAD_PREVIEW_STALE");return false;}});gate.countDown();
            var n=normal.get(15,TimeUnit.SECONDS);boolean created=period.get(15,TimeUnit.SECONDS);assertThat(n.statusCode()).as(n.body()).isIn(201,409);assertThat(n.statusCode()==201).isNotEqualTo(created);
        }
    }
    @Test void scheduleWriteAndPeriodStartCannotCommitInconsistentSources()throws Exception {
        weight(2,1,1);schedule(planRoutine(),1);var p=request(preview(rest()));String token=browser.csrf();var gate=new CountDownLatch(1);
        var body=JSON.writeValueAsString(Map.of("dataGeneration","0","expectedStateVersion","0","expectedPresetVersion","1","timeZone","Asia/Seoul","assignments",List.of()));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var change=pool.submit(()->{gate.await();return browser.send("PUT",schedulePath(),body,token);});var period=pool.submit(()->{gate.await();try{service().start(owner,p);return true;}catch(DeloadPeriodFailure failure){assertThat(failure.code).isEqualTo("DELOAD_PREVIEW_STALE");return false;}});gate.countDown();
            var c=change.get(15,TimeUnit.SECONDS);boolean created=period.get(15,TimeUnit.SECONDS);assertThat(c.statusCode()).as(c.body()).isIn(200,409);assertThat(c.statusCode()==200).isNotEqualTo(created);
        }
    }
    @Test void lastConfirmedPrefixSurvivesPauseAndOffOnDoesNotCloseThePeriod()throws Exception {
        var repository=app.getBean(DeloadAnalysisRepository.class);jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?",owner);jdbc.update("UPDATE users SET created_at='2026-01-01T00:00:00Z' WHERE id=?",owner);
        var beginning=from.minus(Duration.ofDays(7));app.getBean(DeloadAnalysisService.class).adoptExisting(owner,0,beginning);var state=repository.current(owner,0);repository.append(owner,0,state.change(true,"Asia/Seoul",beginning));
        weight(-7,1,1);weight(-6,1,1);assertThat(app.getBean(DeloadWeeklyFinalization.class).finalizeWeek(owner,0,0,monday.minusWeeks(1)).confirmed()).isEqualTo(1);
        weight(2,1,1);start(rest());clock("2026-11-16T03:00:00Z");app.getBean(DeloadWeeklyFinalization.class).runBatch();
        var response=ok(browser.get("/api/v1/deload-analysis"));assertThat(response.get("calculationStatus").asString()).isEqualTo("PAUSED");assertThat(response.get("confirmedWeeks").get("numerator").asString()).isEqualTo("1");assertThat(response.get("recommendationReady").asBoolean()).isFalse();
        var current=repository.current(owner,0);repository.append(owner,0,current.change(false,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant()));current=repository.current(owner,0);repository.append(owner,0,current.change(true,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant()));
        assertThat(service().current(owner).period().status()).isEqualTo("ACTIVE");assertThat(ok(browser.get("/api/v1/deload-analysis")).get("calculationStatus").asString()).isEqualTo("PAUSED");
    }
    private DeloadPeriodLifecycle lifecycle() {
        return app.getBean(DeloadPeriodLifecycle.class);
    }
    private DeloadPeriodRequests.End endRequest(DeloadPeriodRepository.Stored period) {
        return new DeloadPeriodRequests.End(0,Long.parseLong(period.version()),UUID.randomUUID());
    }
    private String endBody(DeloadPeriodRequests.End request) {
        return JSON.writeValueAsString(Map.of("dataGeneration",Long.toString(request.generation()),
            "expectedVersion",Long.toString(request.expectedVersion()),"requestId",request.requestId()));
    }
    private HttpResponse<String> normalStart(UUID routine, String startedAt, String date) throws Exception {
        return normalStart(routine,startedAt,date,"Asia/Seoul");
    }
    private HttpResponse<String> normalStart(UUID routine, String startedAt, String date, String zone) throws Exception {
        var body=Map.of("id",UUID.randomUUID(),"dataGeneration","0","routineId",routine,"editorDeviceId",UUID.randomUUID(),
            "startedAt",startedAt,"workoutDate",date,"startedTimeZone",zone);
        return browser.send("POST","/api/v1/workout-sessions",JSON.writeValueAsString(body),browser.csrf());
    }
    private DeloadAnalysisRepository analysis() {
        return app.getBean(DeloadAnalysisRepository.class);
    }
    private DeloadWeeklyFinalization finalization() {
        return app.getBean(DeloadWeeklyFinalization.class);
    }
    private void seedFourAndThreeQuarters() {
        jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?",owner);
        jdbc.update("UPDATE users SET created_at='2026-01-01T00:00:00Z' WHERE id=?",owner);
        var beginning=from.minus(Duration.ofDays(35));
        app.getBean(DeloadAnalysisService.class).adoptExisting(owner,0,beginning);
        analysis().append(owner,0,analysis().current(owner,0).change(true,"Asia/Seoul",beginning));
        for(int day=-35;day<=-14;day+=7) {
            weight(day,1,1);
            weight(day+1,1,1);
        }
        for(int day=-7;day<=-5;day++)weight(day,1,1);
        weight(-4,2,1);
        for(int week=5;week>=1;week--) {
            assertThat(finalization().finalizeWeek(owner,0,0,monday.minusWeeks(week)).confirmed()).isEqualTo(1);
        }
    }
    private void assertTotal(String numerator,String denominator) throws Exception {
        var weeks=ok(browser.get("/api/v1/deload-analysis")).get("confirmedWeeks");
        assertThat(weeks.get("numerator").asString()).isEqualTo(numerator);
        assertThat(weeks.get("denominator").asString()).isEqualTo(denominator);
    }

    @Test void completeRestImmediatelyResetsAnalysisAndPreservesOriginalsThroughLocalMidnight() throws Exception {
        seedFourAndThreeQuarters();
        weight(2,1,1);
        var routine=planRoutine();
        var period=start(rest()).period();
        var before=originals();
        assertTotal("19","4");
        var request=endRequest(period);
        var path=PATH+"/"+period.id()+"/complete";
        var first=ok(browser.send("POST",path,endBody(request),browser.csrf()));
        var completed=first.get("period");
        assertThat(completed.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("endReason").asString()).isEqualTo("MANUAL_COMPLETION");
        assertThat(completed.get("closedDate").asString()).isEqualTo("2026-11-08");
        assertThat(completed.get("closedAt").asString()).isEqualTo("2026-11-08T03:00:00Z");
        assertThat(completed.get("processedAt")).isEqualTo(completed.get("closedAt"));
        assertThat(completed.get("plans").size()).isZero();
        assertThat(ok(browser.send("POST",path,endBody(request),browser.csrf()))).isEqualTo(first);
        conflict(()->lifecycle().end(owner,period.id(),request,true),"DELOAD_REQUEST_CONFLICT");
        assertThat(analysis().current(owner,0).reason()).isEqualTo("DELOAD_COMPLETED");
        assertThat(analysis().current(owner,0).epoch()).isNotZero();
        var after=ok(browser.get("/api/v1/deload-analysis"));
        assertThat(after.get("epochInitialWeeks").get("numerator").asString()).isEqualTo("0");
        assertThat(after.get("confirmedWeeks").isNull()).isTrue();
        assertThat(after.get("calculationStatus").asString()).isEqualTo("INITIAL");
        assertThat(after.get("analysisResumesOn").asString()).isEqualTo("2026-11-09");
        assertThat(ok(browser.get(PATH+"/history")).get("periods").get(0).get("endReason").asString()).isEqualTo("MANUAL_COMPLETION");
        assertThat(ok(browser.get(PATH+"/"+period.id()))).isEqualTo(first);
        assertThat(ok(browser.get(PATH+"/current"))).isEqualTo(first);
        assertThat(normalStart(routine,"2026-11-08T03:00:00Z","2026-11-08").statusCode()).isEqualTo(409);
        var delete=JSON.writeValueAsString(Map.of("dataGeneration","0","expectedVersion","0"));
        assertThat(browser.send("DELETE","/api/v1/routines/"+routine,delete,browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(originals()).isEqualTo(before);
        clock("2026-11-08T15:00:00Z");
        assertThat(service().current(owner).period()).isNull();
        assertThat(normalStart(routine,"2026-11-08T14:59:59Z","2026-11-08").statusCode()).isEqualTo(409);
        var next=normalStart(routine,"2026-11-08T15:00:00Z","2026-11-08","America/Los_Angeles");
        assertThat(next.statusCode()).as(next.body()).isEqualTo(201);
        assertThat(JSON.readTree(next.body()).get("workoutDate").asString()).isEqualTo("2026-11-08");
        assertThat(analysis().epochHistory(owner,0,0)).isNotEmpty();
    }

    @Test void cancelRestAfterSeveralDaysKeepsFourAndThreeQuartersAndExcludesOnlyProtectedReset() throws Exception {
        seedFourAndThreeQuarters();
        weight(2,1,1);
        var routine=planRoutine();
        var period=start(rest()).period();
        long settingsVersion=analysis().current(owner,0).version();
        clock("2026-11-11T03:00:00Z");
        var request=endRequest(period);
        var cancelled=lifecycle().end(owner,period.id(),request,true);
        assertThat(cancelled.period().status()).isEqualTo("CANCELLED");
        assertThat(cancelled.period().endReason()).isEqualTo("USER_CANCELLED");
        assertThat(lifecycle().end(owner,period.id(),request,true)).isEqualTo(cancelled);
        assertThat(service().current(owner).period()).isNull();
        assertThat(analysis().current(owner,0).version()).isEqualTo(settingsVersion);
        assertThat(normalStart(routine,"2026-11-11T02:59:59Z","2026-11-11").statusCode()).isEqualTo(409);
        assertThat(finalization().finalizeWeek(owner,0,0,monday).confirmed()).isEqualTo(1);
        assertTotal("19","4");
        clock("2026-11-15T19:00:00Z");
        assertThat(finalization().finalizeWeek(owner,0,0,monday.plusWeeks(1)).confirmed()).isEqualTo(1);
        var rows=app.getBean(DeloadWeeklyRepository.class).rows(owner,0,0);
        assertThat(rows.stream().filter(row->!row.week().isBefore(monday))).allSatisfy(row->{
            assertThat(row.status()).isEqualTo("EXCLUDED");
            assertThat(row.operation()).isNull();
        });
        assertTotal("19","4");
        clock("2026-11-22T19:00:00Z");
        assertThat(finalization().finalizeWeek(owner,0,0,monday.plusWeeks(2)).confirmed()).isEqualTo(1);
        assertTotal("0","1");
    }

    @Test void newEpochConfirmsOnlyRemainingDatesInCompletionWeekAfterMondayFour() throws Exception {
        weight(2,1,1);
        var routine=planRoutine();
        schedule(routine,3,4);
        var period=start(rest()).period();
        clock("2026-11-10T03:00:00Z");
        lifecycle().end(owner,period.id(),endRequest(period),false);
        var current=analysis().current(owner,0);
        assertThat(current.resumeDate()).isEqualTo(LocalDate.of(2026,11,11));
        weight(9,1,1);
        weight(10,1,1);
        clock("2026-11-15T18:59:59Z");
        assertThat(finalization().finalizeWeek(owner,0,current.epoch(),monday.plusWeeks(1)).status().name()).isEqualTo("NOT_DUE");
        assertThat(ok(browser.get("/api/v1/deload-analysis")).get("confirmedWeeks").isNull()).isTrue();
        clock("2026-11-15T19:00:00Z");
        var review=app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class);
        review.reviewBatch();
        assertThat(finalization().finalizeWeek(owner,0,current.epoch(),monday.plusWeeks(1)).confirmed()).isEqualTo(1);
        var row=app.getBean(DeloadWeeklyRepository.class).rows(owner,0,current.epoch()).getFirst();
        assertThat(row.e().numerator()).hasToString("2");
        assertThat(row.n()).isEqualTo(2);
        assertThat(row.operation()).isEqualTo("ADD");
        assertTotal("1","1");
        review.reviewBatch();
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND workout_date BETWEEN '2026-11-08' AND '2026-11-10'
              AND first_missed_at IS NOT NULL
            """,Integer.class,owner)).isZero();
    }

    @Test void cancelledDatesNeverCreateRetroactiveMissAndRealWorkAfterCancelCanAdd() throws Exception {
        weight(2,1,1);
        schedule(planRoutine(),2,3,4);
        var period=start(rest()).period();
        long epoch=analysis().current(owner,0).epoch();
        clock("2026-11-11T03:00:00Z");
        lifecycle().end(owner,period.id(),endRequest(period),true);
        weight(9,1,1);
        weight(10,1,1);
        clock("2026-11-15T19:00:00Z");
        var review=app.getBean(com.overload.overload_server.statistics.DailyTrainingReviewService.class);
        review.reviewBatch();
        assertThat(finalization().finalizeWeek(owner,0,epoch,monday).confirmed()).isEqualTo(1);
        assertThat(finalization().finalizeWeek(owner,0,epoch,monday.plusWeeks(1)).confirmed()).isEqualTo(1);
        review.reviewBatch();
        var rows=app.getBean(DeloadWeeklyRepository.class).rows(owner,0,epoch);
        assertThat(rows.getFirst().status()).isEqualTo("EXCLUDED");
        assertThat(rows.getLast().operation()).isEqualTo("ADD");
        assertThat(rows.getLast().n()).isEqualTo(2);
        assertThat(rows.getLast().e().numerator()).hasToString("2");
        assertTotal("1","1");
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM daily_training_assessments WHERE user_id=? AND workout_date BETWEEN '2026-11-08' AND '2026-11-11'
              AND first_missed_at IS NOT NULL
            """,Integer.class,owner)).isZero();
    }

    @Test void automaticDeadlineDoesNotEndOnDaysSevenThroughTenAndAllowsDayEleven() throws Exception {
        weight(2,1,1);
        var routine=planRoutine();
        var period=start(rest()).period();
        for(var time:List.of("2026-11-14T14:59:59Z","2026-11-14T15:00:00Z","2026-11-15T15:00:00Z",
                "2026-11-16T15:00:00Z","2026-11-17T14:59:59.999999Z")) {
            clock(time);
            lifecycle().completeDuePeriods();
            assertThat(service().current(owner).period().status()).isEqualTo("ACTIVE");
        }
        clock("2026-11-17T15:00:00Z");
        conflict(()->lifecycle().end(owner,period.id(),endRequest(period),true),"DELOAD_AUTO_COMPLETION_DUE");
        assertThat(normalStart(routine,"2026-11-17T15:00:00Z","2026-11-18").statusCode()).isEqualTo(409);
        lifecycle().completeDuePeriods();
        var ended=service().detail(owner,period.id()).period();
        assertThat(ended.endReason()).isEqualTo("AUTOMATIC_COMPLETION");
        assertThat(ended.closedDate()).isEqualTo(LocalDate.of(2026,11,17));
        assertThat(ended.closedAt()).isEqualTo(Instant.parse("2026-11-17T14:59:59.999999Z"));
        assertThat(ended.processedAt()).isEqualTo(Instant.parse("2026-11-17T15:00:00Z"));
        assertThat(service().current(owner).period()).isNull();
        assertThat(normalStart(routine,"2026-11-17T15:00:00Z","2026-11-18").statusCode()).isEqualTo(201);
    }

    @Test void onlyOneWorkerOrManualRequestClosesPeriodAndAppendsEpoch() throws Exception {
        weight(2,1,1);
        var period=start(rest()).period();
        var request=endRequest(period);
        clock("2026-11-18T03:00:00Z");
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(3)) {
            var first=pool.submit(()->{gate.await();return lifecycle().completeDuePeriods();});
            var second=pool.submit(()->{gate.await();return lifecycle().completeDuePeriods();});
            var manual=pool.submit(()->{gate.await();return lifecycle().end(owner,period.id(),request,false);});
            gate.countDown();
            first.get(15,TimeUnit.SECONDS);
            second.get(15,TimeUnit.SECONDS);
            assertThat(manual.get(15,TimeUnit.SECONDS).period().endReason()).isEqualTo("AUTOMATIC_COMPLETION");
        }
        assertThat(service().detail(owner,period.id()).period().version()).isEqualTo("1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions WHERE completed_period_id=?",Integer.class,period.id())).isOne();
    }

    @Test void analysisOffCompletionAndCancellationPreserveOffUntilUserReenables() {
        weight(2,1,1);
        analysis().append(owner,0,analysis().current(owner,0).change(false,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant()));
        var disabled=analysis().current(owner,0);
        var cancelled=start(rest()).period();
        lifecycle().end(owner,cancelled.id(),endRequest(cancelled),true);
        assertThat(analysis().current(owner,0)).isEqualTo(disabled);
        var completed=start(rest()).period();
        lifecycle().end(owner,completed.id(),endRequest(completed),false);
        assertThat(analysis().current(owner,0)).isEqualTo(disabled);
        var enabled=disabled.change(true,"Asia/Seoul",EmailOtpFixtures.CLOCK.instant());
        analysis().append(owner,0,enabled);
        assertThat(analysis().current(owner,0).reason()).isEqualTo("ENABLED");
        assertThat(analysis().current(owner,0).resumeDate()).isNull();
    }

    @Test void failedAutomaticEpochAppendRollsBackAndRestartRetriesSameEffectiveEnd() {
        weight(2,1,1);
        var period=start(rest()).period();
        var initial=analysis().current(owner,0);
        clock("2026-11-15T19:00:00Z");
        assertThat(finalization().finalizeWeek(owner,0,initial.epoch(),monday).status().name()).isEqualTo("PENDING");
        clock("2026-11-19T03:00:00Z");
        jdbc.execute("""
            CREATE FUNCTION fail_g53_epoch_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.completed_period_id='$PERIOD$' THEN RAISE EXCEPTION 'fixture rollback'; END IF; RETURN NEW; END $$;
            """.replace("$PERIOD$",period.id().toString()));
        jdbc.execute("""
            CREATE TRIGGER fail_g53_epoch_fixture BEFORE INSERT ON deload_analysis_versions
                FOR EACH ROW EXECUTE FUNCTION fail_g53_epoch_fixture()
            """);
        try {
            lifecycle().completeDuePeriods();
            assertThat(service().detail(owner,period.id()).period().status()).isEqualTo("ACTIVE");
            assertThat(analysis().current(owner,0)).isEqualTo(initial);
        } finally {
            jdbc.execute("DROP TRIGGER fail_g53_epoch_fixture ON deload_analysis_versions");
            jdbc.execute("DROP FUNCTION fail_g53_epoch_fixture()");
        }
        app.close();
        boot();
        assertThat(service().detail(owner,period.id()).period().status()).isEqualTo("ACTIVE");
        lifecycle().completeDuePeriods();
        var ended=service().detail(owner,period.id()).period();
        assertThat(ended.endReason()).isEqualTo("AUTOMATIC_COMPLETION");
        assertThat(ended.closedDate()).isEqualTo(LocalDate.of(2026,11,17));
        assertThat(ended.processedAt()).isEqualTo(Instant.parse("2026-11-19T03:00:00Z"));
        assertThat(analysis().current(owner,0).resumeDate()).isEqualTo(LocalDate.of(2026,11,18));
        finalization().runBatch();
        var previous=app.getBean(DeloadWeeklyRepository.class).rows(owner,0,initial.epoch());
        assertThat(previous.getFirst().status()).isEqualTo("EXCLUDED");
    }

    @Test void lifecycleCommandsAndHistoryEnforceCsrfOwnershipGenerationAndShape() throws Exception {
        weight(2,1,1);
        var period=start(rest()).period();
        var path=PATH+"/"+period.id()+"/complete";
        var request=endRequest(period);
        var body=endBody(request);
        assertThat(browser.send("POST",path,body,null).statusCode()).isEqualTo(403);
        assertThat(browser.send("POST",path,body.replace("\"dataGeneration\":\"0\"","\"dataGeneration\":\"1\""),browser.csrf()).statusCode()).isEqualTo(409);
        assertThat(browser.send("POST",path,body.replace("{","{\"userId\":\""+owner+"\","),browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.get(PATH+"/history?offset=0&userId="+owner).statusCode()).isEqualTo(400);
        conflict(()->lifecycle().end(owner,period.id(),new DeloadPeriodRequests.End(0,1,UUID.randomUUID()),false),"DELOAD_PERIOD_VERSION_CONFLICT");
        try(var other=new Browser()) {
            assertThat(other.get(PATH+"/history").statusCode()).isEqualTo(401);
            other.login();
            assertThat(other.get(PATH+"/"+period.id()).statusCode()).isEqualTo(404);
            assertThat(other.send("POST",path,body,other.csrf()).statusCode()).isEqualTo(404);
            assertThat(ok(other.get(PATH+"/history?offset=0")).get("periods").size()).isZero();
        }
        assertThat(service().current(owner).period().status()).isEqualTo("ACTIVE");
    }

    static class Browser implements AutoCloseable {
        final HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String email;
        void login()throws Exception {
            login(UUID.randomUUID()+"@example.test");
        }
        void login(String address)throws Exception {
            email=address;
            String token=csrf();
            var issued=send("POST","/api/v1/auth/email-otp/request",JSON.writeValueAsString(Map.of(
                    "email",email,"signupDocuments",Map.of("termsVersion","1.0","privacyNoticeVersion","1.0"))),token);
            assertThat(issued.statusCode()).isEqualTo(202);
            var message=app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
            assertThat(send("POST","/api/v1/auth/email-otp/verify",JSON.writeValueAsString(Map.of("email",email,"challengeId",message.issuanceId(),"code",message.code(), "deviceId", java.util.UUID.randomUUID())),token).statusCode()).isEqualTo(204);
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
