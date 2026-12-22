package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.catalog.BaselineCatalogFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class BaselineTrainingPlanTests {
    private static BaselineTrainingPlan source;

    @BeforeAll static void read() throws IOException {
        source = new BaselineTrainingPlan(BaselineTrainingPlan.SOURCE);
    }

    @Test @Tag("postgres")
    void publicRestoreReplaysBaselineAndRemovesDeloadStateInThePriorGeneration() throws IOException {
        var plan = source.generate(source.reference);
        try (var postgres = new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName("overload_catalog_dev")
                .withUsername("overload_fixture").withPassword(UUID.randomUUID().toString())) {
            postgres.start();
            int port = postgres.getMappedPort(5432);
            assertThat(port).isNotIn(5432, 5433, 16484);
            var url = "jdbc:postgresql://127.0.0.1:" + port + "/" + postgres.getDatabaseName();
            BaselineTrainingReplay.clock(plan.days().getFirst().date().atStartOfDay(source.zone).toInstant());
            try (var app = BaselineTrainingCommand.start(url, postgres.getUsername(), postgres.getPassword(), true)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
                var writes = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
                BaselineCatalogFixture.load(jdbc);
                var publicId = writes.execute(tx -> BaselineAccountFixture.lockPublicDemo(app, 0)).id();
                assertThat(publicId).isEqualTo(PublicDemoAccount.ID);
                UUID period = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,
                            started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at,
                            current_method,current_split,completion_notice_request_id)
                        VALUES (?,?,0,?,repeat('a',64),repeat('b',64),TIMESTAMPTZ '2026-11-30 12:00+09',
                            DATE '2026-11-30','Asia/Seoul','ACTIVE',0,'KEEP','ORIGINAL','{}',
                            TIMESTAMPTZ '2026-11-30 12:00+09','KEEP','ORIGINAL',?)
                        """, period, publicId, UUID.randomUUID(), UUID.randomUUID());
                jdbc.update("""
                        INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan,current_plan)
                        VALUES (?,?,0,?,0,DATE '2026-11-30','{}','{}')
                        """, UUID.randomUUID(), publicId, period);
                jdbc.update("INSERT INTO deload_policies VALUES (?,0,1,12,95,75,50)", publicId);
                var schemas = List.of("87");
                var unrelated = app.getBean(com.overload.overload_server.account.AccountProvisioningService.class)
                        .provision(com.overload.overload_server.account.VerifiedIdentity.email("untouched@fixture.invalid"), null);
                var unrelatedBefore = jdbc.queryForObject("SELECT to_jsonb(u)::text FROM users u WHERE id=?", String.class, unrelated.id());
                var result = writes.execute(tx -> BaselineCatalogDevApply.apply(app, source, plan, url, 0, publicId, true, schemas));
                assertThat(result).containsEntry("result", "APPLIED").containsEntry("generation", 1L);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=? AND data_generation=1", Integer.class, publicId)).isEqualTo(85);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_periods WHERE user_id=?", Integer.class, publicId)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_temporary_plans WHERE user_id=?", Integer.class, publicId)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions WHERE user_id=? AND data_generation=0", Integer.class, publicId)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_policies WHERE user_id=?", Integer.class, publicId)).isZero();
                var retry = writes.execute(tx -> BaselineCatalogDevApply.apply(app, source, plan, url, 0, publicId, true, schemas));
                assertThat(retry).containsEntry("result", "UNCHANGED");
                assertThat(PublicDemoMaintenance.restoreIfDue(app, source, plan, url))
                        .containsEntry("result", "UNCHANGED").containsEntry("generation", 1L);

                var next = source.generate(plan.today().plusDays(1));
                jdbc.execute("""
                        ALTER TABLE public_demo_baseline ADD CONSTRAINT simulated_failure CHECK (seeded_generation < 2)
                        """);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> PublicDemoMaintenance.restoreIfDue(app, source, next, url))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                assertThat(jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, publicId)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=? AND data_generation=1", Integer.class, publicId))
                        .isEqualTo(85);
                jdbc.execute("ALTER TABLE public_demo_baseline DROP CONSTRAINT simulated_failure");
                assertThat(PublicDemoMaintenance.restoreIfDue(app, source, next, url))
                        .containsEntry("result", "APPLIED").containsEntry("generation", 2L);
                assertThat(PublicDemoMaintenance.restoreIfDue(app, source, next, url))
                        .containsEntry("result", "UNCHANGED").containsEntry("generation", 2L);
                assertThat(jdbc.queryForObject("SELECT baseline_date::text FROM public_demo_baseline WHERE user_id=?", String.class, publicId))
                        .isEqualTo(next.today().toString());
                assertThat(PublicDemoMaintenance.restore(app, source, next, url, 2L))
                        .containsEntry("result", "APPLIED").containsEntry("generation", 3L);
                org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                        .isThrownBy(() -> PublicDemoMaintenance.restore(app, source, next, url, 2L));
                assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=? AND data_generation=2",
                        Integer.class, publicId)).isZero();
                assertThat(jdbc.queryForObject("SELECT to_jsonb(u)::text FROM users u WHERE id=?", String.class, unrelated.id()))
                        .isEqualTo(unrelatedBefore);
            }
        }
    }

    @Test void referenceHasNinetyOnePastDaysAndAllTwelveRoutines() {
        var plan = source.generate(source.reference);
        var days = plan.days();
        assertThat(days).hasSize(91);
        assertThat(days.getFirst().date()).isEqualTo(plan.today().minusDays(91));
        assertThat(days.getLast().date()).isEqualTo(plan.today().minusDays(1));
        assertThat(days.stream().filter(d -> d.scheduled() != null)).hasSize(78);
        assertThat(days.stream().filter(d -> d.date().getDayOfWeek() == DayOfWeek.SUNDAY))
                .hasSize(13).allMatch(d -> d.scheduled() == null && d.sessions().isEmpty());
        var sessions = days.stream().flatMap(d -> d.sessions().stream()).toList();
        assertThat(sessions.stream().map(BaselineTrainingPlan.Session::routine).distinct()).hasSize(12);
        var last = latest(plan);
        for (var r : source.routines.values()) {
            assertThat(last.get(r.name()).stream().map(BaselineTrainingPlan.Placement::after).map(BaselineTrainingPlan::kg))
                    .containsExactlyElementsOf(r.weights().stream().map(BaselineTrainingPlan.Weight::goal).map(BaselineTrainingPlan::kg).toList());
        }
    }

    @Test void eachDailyRollLeavesNinetyDaysAndCarriesTheEntireOldestPattern() {
        boolean rest = false, multiple = false, assistance = false;
        for (int elapsed = 0; elapsed < 27; elapsed++) {
            var before = source.generate(source.reference.plusDays(elapsed));
            var after = source.generate(before.today().plusDays(1));
            assertThat(after.days().subList(0, 90)).isEqualTo(before.days().subList(1, 91));
            var old = before.days().getFirst();
            var added = after.days().getLast();
            rest |= old.date().getDayOfWeek() == DayOfWeek.SUNDAY;
            multiple |= old.sessions().size() > 1;
            assertThat(added.date().getDayOfWeek()).isEqualTo(old.date().getDayOfWeek());
            assertThat(added.scheduled()).isEqualTo(old.scheduled());
            assertThat(added.sessions()).hasSameSizeAs(old.sessions());
            var latest = latest(before);
            for (int i = 0; i < old.sessions().size(); i++) {
                var oldSession = old.sessions().get(i);
                var newSession = added.sessions().get(i);
                assertThat(newSession.routine()).isEqualTo(oldSession.routine());
                assertThat(List.of(newSession.hour(), newSession.minute(), newSession.cardioCount()))
                        .isEqualTo(List.of(oldSession.hour(), oldSession.minute(), oldSession.cardioCount()));
                for (int j = 0; j < oldSession.weights().size(); j++) {
                    assistance |= source.routines.get(newSession.routine()).weights().get(j).assistance();
                    var original = oldSession.weights().get(j);
                    var changed = newSession.weights().get(j);
                    var approved = latest.get(newSession.routine()).get(j).after();
                    assertThat(changed.before()).isEqualByComparingTo(approved);
                    assertThat(changed.after()).isEqualByComparingTo(approved);
                    assertThat(changed.sets()).hasSameSizeAs(original.sets());
                    for (int k = 0; k < original.sets().size(); k++) {
                        var set = original.sets().get(k);
                        var next = changed.sets().get(k);
                        assertThat(next.weight()).isEqualByComparingTo(approved.add(set.weight().subtract(original.before()))
                                .max(BigDecimal.ZERO).min(new BigDecimal("1000")));
                        assertThat(List.of(next.reps(), next.seconds(), next.restSeconds()))
                                .isEqualTo(List.of(set.reps(), set.seconds(), set.restSeconds()));
                    }
                }
            }
        }
        assertThat(rest && multiple && assistance).isTrue();
    }

    @Test void rebasesAtTwentyEightAndReconstructsSkippedAndDistantDates() {
        var base = source.generate(source.reference);
        var rebased = source.generate(source.reference.plusDays(28));
        assertThat(rebased.rebasedAt()).isEqualTo(source.reference.plusDays(28));
        assertThat(rebased.days()).hasSize(91);
        for (int i = 0; i < 91; i++) {
            var a = base.days().get(i);
            var b = rebased.days().get(i);
            assertThat(b.date()).isEqualTo(a.date().plusDays(28));
            assertThat(b.sessions()).isEqualTo(a.sessions());
        }
        var gap = source.generate(source.reference.plusDays(35));
        assertThat(gap.rebasedAt()).isEqualTo(rebased.rebasedAt());
        assertThat(gap.days().subList(0, 84)).isEqualTo(rebased.days().subList(7, 91));
        for (LocalDate date : List.of(source.reference.plusDays(35), source.reference.plusYears(25), source.reference.minusYears(3))) {
            var plan = source.generate(date);
            assertThat(plan).isEqualTo(source.generate(date));
            assertThat(plan.days().getLast().date()).isEqualTo(date.minusDays(1));
            assertThat(plan.days().stream().flatMap(d -> d.sessions().stream()).flatMap(s -> s.weights().stream())
                    .flatMap(p -> p.sets().stream())).allMatch(s -> s.weight().compareTo(BigDecimal.ZERO) >= 0
                            && s.weight().compareTo(new BigDecimal("1000")) <= 0 && s.weight().scale() <= 6);
        }
    }

    private static Map<String, List<BaselineTrainingPlan.Placement>> latest(BaselineTrainingPlan.Plan plan) {
        var latest = new HashMap<String, List<BaselineTrainingPlan.Placement>>();
        plan.days().forEach(d -> d.sessions().forEach(s -> latest.put(s.routine(), s.weights())));
        return latest;
    }
}
