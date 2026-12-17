package com.overload.overload_server.workoutsession;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.*;
import com.overload.overload_server.routine.*;
import com.overload.testfixture.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

@Tag("postgres") @Testcontainers
class WorkoutAssessmentHistoryIntegrationTests {
    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_assessment_history_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    static ConfigurableApplicationContext app;
    final Instant at=Instant.parse("2026-10-31T16:00:00Z");
    final UUID device=UUID.randomUUID();
    UUID owner,routine;
    JdbcTemplate jdbc;
    WorkoutSessionService sessions;
    WorkoutSnapshotService snapshots;
    WorkoutRecordService records;

    @BeforeAll static void startApp() {
        assertThat(POSTGRES.getMappedPort(5432)).isNotIn(5432,5433);
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,WorkoutReadFixtures.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                        "--spring.datasource.url="+POSTGRES.getJdbcUrl(),"--spring.datasource.username="+POSTGRES.getUsername(),
                        "--spring.datasource.password="+POSTGRES.getPassword(),"--server.address=127.0.0.1","--server.port=0",
                        "--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),"--OTP_EMAIL_ENABLED=false",
                        "--GOOGLE_OIDC_ENABLED=false","--GOOGLE_REAUTH_ENABLED=false","--spring.session.jdbc.cleanup-cron=-",
                        "--logging.level.root=WARN","--spring.main.banner-mode=off");
    }
    @BeforeEach void prepare() {
        WorkoutReadFixtures.observer=null;EmailOtpFixtures.CLOCK.reset();
        jdbc=app.getBean(JdbcTemplate.class);sessions=app.getBean(WorkoutSessionService.class);
        snapshots=app.getBean(WorkoutSnapshotService.class);records=app.getBean(WorkoutRecordService.class);
        owner=app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(UUID.randomUUID()+"@example.test"),null).id();
        routine=UUID.randomUUID();
        app.getBean(RoutineService.class).create(owner,new RoutineRequests.Create(routine,0,"history test",List.of(
                new RoutineRequests.Weight(RoutineRequests.Mode.NEW,UUID.randomUUID(),CatalogFixtures.reviewedExercise(jdbc),null,null,3,6,10,new BigDecimal("60"))),List.of()));
    }
    @AfterEach void clearObserver() { WorkoutReadFixtures.observer=null; }
    @AfterAll static void stopApp() { if(app!=null)app.close(); }

    @Test void resolvesTheSealedWinnerThroughSourceSetsAndErasesDependentEvidence() {
        var older=start(at);
        var olderState=state(older,true);
        var olderAck=finish(older,olderState);
        var newer=start(at.plusSeconds(600));
        var newerState=state(newer,true);
        var newerAck=finish(newer,newerState);
        assertThat(newerAck.completionAssessment().exercises().getFirst().benchmarkEvidence().sessionId()).isEqualTo(older.id());

        var set=newerState.performedSets().getFirst();
        records.edit(owner,newer.id(),new WorkoutRecordData.Edit(new WorkoutRecordData.Scope(0,1),
                List.of(new WorkoutRecordData.SetCorrection(set.id(),"60",1)),List.of(),List.of(),List.of()));
        var current=start(at.plusSeconds(1200));
        var select=new ArrayList<String>();
        WorkoutReadFixtures.observer=event->{if(event.before()&&event.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("select"))select.add(event.sql().toLowerCase(Locale.ROOT));};
        WorkoutBenchmarks.View view;
        try { view=records.benchmarks(owner,current.id()); }
        finally { WorkoutReadFixtures.observer=null; }
        var winner=view.items().getFirst().benchmark();
        assertThat(winner.sessionId()).isEqualTo(newer.id());
        assertThat(winner.sessionVersion()).isEqualTo(newerAck.version());
        assertThat(winner.reps()).containsExactly(8,8,8);
        assertThat(winner.performedSetIds()).contains(set.id());
        assertThat(select.stream().filter(sql->sql.contains("workout_assessment_benchmarks"))).hasSize(1);

        records.delete(owner,newer.id(),new WorkoutRecordData.Scope(0,2));
        var alternative=records.benchmarks(owner,current.id()).items().getFirst().benchmark();
        assertThat(alternative.sessionId()).isEqualTo(older.id());
        assertThat(alternative.sessionVersion()).isEqualTo(olderAck.version());
        var currentAck=finish(current,state(current,true));
        assertThat(currentAck.completionAssessment().exercises().getFirst().benchmarkEvidence().sessionId()).isEqualTo(older.id());
        var erased=olderState.performedSets().getFirst().id();
        records.edit(owner,older.id(),new WorkoutRecordData.Edit(new WorkoutRecordData.Scope(0,1),
                List.of(),List.of(),List.of(erased),List.of()));
        var evidence=sessions.detail(owner,current.id()).completionAssessment().get("exercises").get(0);
        assertThat(evidence.get("benchmarkEvidence").isNull()).isTrue();
        assertThat(evidence.get("evaluatedReps").valueStream().map(n->n.asInt()).toList()).containsExactly(8,8,8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM performed_sets WHERE session_id=? AND deleted_at IS NULL",
                Integer.class,older.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT approved_weight FROM routine_weight_placements WHERE routine_id=?",
                BigDecimal.class,routine)).isEqualByComparingTo("60");
        assertThat(jdbc.queryForObject("""
                SELECT NOT jsonb_path_exists(completion_assessment_snapshot,'$.**.evaluatedReps')
                   AND NOT jsonb_path_exists(completion_assessment_snapshot,'$.**.reps')
                   AND NOT jsonb_path_exists(completion_weight_review_snapshot,'$.**.reps')
                FROM workout_sessions WHERE id=?
                """,Boolean.class,current.id())).isTrue();
        records.delete(owner,older.id(),new WorkoutRecordData.Scope(0,2));
        assertThat(jdbc.queryForObject("""
                SELECT workout_timeline IS NULL AND weight_timing_snapshot IS NULL AND completion_weight_review_snapshot IS NULL
                   AND completion_assessment_snapshot->'exercises'='[]'
                FROM workout_sessions WHERE id=?
                """,Boolean.class,older.id())).isTrue();
    }

    @Test void futureAndOtherPlacementAreExcludedAndEqualTimestampUsesUuidAscending() {
        var first=start(at);
        finish(first,state(first,true));
        var second=start(at);
        finish(second,state(second,true));
        var future=start(at.plusSeconds(3600));
        finish(future,state(future,true));
        var current=start(at.plusSeconds(600));
        var winner=records.benchmarks(owner,current.id()).items().getFirst().benchmark();
        assertThat(winner.sessionId()).isEqualTo(List.of(first.id(),second.id()).stream().min(Comparator.comparing(UUID::toString)).orElseThrow());
        var key=records.benchmarks(owner,current.id()).items().getFirst().context();
        var missing=new WorkoutAssessment.Context(key.routineId(),UUID.randomUUID(),key.standardExerciseId(),
                key.manufacturerId(),key.loadType(),key.plannedSetCount(),key.minReps(),key.maxReps(),key.approvedWeightKg(),key.unit());
        var tx=new TransactionTemplate(app.getBean("workoutTransactionManager",PlatformTransactionManager.class));
        tx.executeWithoutResult(status->{
            var entity=app.getBean(WorkoutSessionRepository.class).find(owner,0,current.id(),false).orElseThrow();
            assertThat(app.getBean(WorkoutBenchmarks.class).find(entity,List.of(missing))).isEmpty();
        });
    }

    @Test void finishRetryKeepsTheOriginalSealAndDoesNotRepublish() {
        var session=start(at);var state=state(session,true);
        var save=new Save(0,device,0,1,state);
        snapshots.save(owner,session.id(),save);
        var request=new Finish(save,at.plusSeconds(600));
        var first=snapshots.finish(owner,session.id(),request);
        var retry=snapshots.finish(owner,session.id(),request);
        assertThat(first.version()).isEqualTo("2");
        assertThat(retry.duplicate()).isTrue();
        assertThat(retry.completionAssessment()).isEqualTo(first.completionAssessment());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_assessment_benchmarks WHERE session_id=?",Integer.class,session.id())).isEqualTo(1);
    }

    @Test void equipmentChangeStaysExcludedWhenTheOriginalPlanIsRestored() {
        var current=start(at);
        var original=state(current,true);
        var p=original.appliedPlan().weightExercises().getFirst();
        var changed=new Plan(2,List.of(new WeightPlan(p.sessionExerciseId(),p.setCount(),p.minReps(),p.maxReps(),null,"PLATE")),List.of());
        snapshots.save(owner,current.id(),new Save(0,device,0,1,
                new State(original.sessionExercises(),changed,List.of(),List.of(),List.of(),List.of(),List.of())));
        assertThat(records.benchmarks(owner,current.id()).items().getFirst().reasonCode()).isEqualTo("SESSION_COMBINATION_CHANGED");
        var ack=snapshots.finish(owner,current.id(),new Finish(new Save(0,device,0,2,original),at.plusSeconds(600)));
        assertThat(ack.completionAssessment().overallWeightPlanComplete()).isTrue();
        assertThat(ack.completionAssessment().exercises()).allMatch(e->e.reasonCodes().contains("SESSION_COMBINATION_CHANGED"));
        assertThat(app.getBean(WorkoutReviewService.class).get(owner,current.id()).frozen().exercises())
                .allMatch(item->item.recommendedWeightKg()==null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_assessment_benchmarks WHERE session_id=?",Integer.class,current.id())).isZero();
    }

    @Test void addedExerciseKeepsOfficialEligibilityButReplacementExcludesTheOriginalPlan() {
        var addition=start(at);
        var original=state(addition,true);
        var extra=UUID.randomUUID();
        var identities=new ArrayList<>(original.sessionExercises());
        identities.add(new Exercise(extra,"WEIGHT",CatalogFixtures.reviewedExercise(jdbc)));
        var plans=new ArrayList<>(original.appliedPlan().weightExercises());
        plans.add(new WeightPlan(extra,1,6,10,null,null));
        var withAddition=new State(identities,new Plan(2,plans,List.of()),original.performedSets(),
                List.of(),List.of(),List.of(),List.of());
        assertThat(finish(addition,withAddition).completionAssessment().exercises().getFirst().eligible()).isTrue();

        var replacement=start(at.plusSeconds(1200));
        var base=state(replacement,true);
        var added=new Exercise(UUID.randomUUID(),"WEIGHT",identities.getLast().standardExerciseId());
        var changed=new State(List.of(base.sessionExercises().getFirst(),added),
                new Plan(2,List.of(new WeightPlan(added.id(),3,6,10,null,null)),List.of()),
                List.of(),List.of(),List.of(),List.of(),List.of());
        var assessment=finish(replacement,changed).completionAssessment();
        assertThat(assessment.exercises().getFirst().reasonCodes()).contains("SESSION_COMBINATION_CHANGED");
    }

    @Test void partialWeightReviewDoesNotPublishABenchmark() {
        var current=start(at);
        var full=state(current,true);
        var partial=new State(full.sessionExercises(),full.appliedPlan(),full.performedSets().subList(0,2),
                full.cardioResults(),full.deletedPerformedSetIds(),full.deletedCardioResultIds(),full.approvalRequests());
        var ack=finish(current,partial);
        var review=app.getBean(WorkoutReviewService.class).get(owner,current.id()).frozen().exercises().getFirst().guidance();
        assertThat(review.advice()).isEqualTo("DECREASE");
        assertThat(review.incomplete()).isTrue();
        assertThat(ack.completionAssessment().exercises().getFirst().eligible()).isFalse();
        var later=start(at.plusSeconds(3600));
        assertThat(records.benchmarks(owner,later.id()).items().getFirst().benchmark()).isNull();
    }

    WorkoutSessionResponses.Detail start(Instant started) {
        return sessions.start(owner,new WorkoutSessionRequests.Start(UUID.randomUUID(),0,routine,device,started,
                LocalDate.ofInstant(started,ZoneId.of("Asia/Seoul")),"Asia/Seoul")).session();
    }
    State state(WorkoutSessionResponses.Detail session,boolean eligible) {
        var base=session.snapshot().state();var exercise=base.sessionExercises().getFirst().id();var sets=new ArrayList<SetValue>();
        for(int n=1;n<=3;n++)sets.add(new SetValue(UUID.randomUUID(),exercise,n,"60",8,session.startedAt().plusSeconds(n*60),
                new Context(eligible?"INITIAL_APPROVED":"TODAY_ONLY",null),null,null));
        return new State(base.sessionExercises(),base.appliedPlan(),sets,List.of(),List.of(),List.of(),List.of());
    }
    WorkoutSnapshotData.FinishAck finish(WorkoutSessionResponses.Detail session,State state) {
        return snapshots.finish(owner,session.id(),new Finish(new Save(0,device,0,1,state),session.startedAt().plusSeconds(600)));
    }
}
