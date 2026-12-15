package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static com.overload.overload_server.workoutsession.BaselineTrainingPlan.require;

/** Runs the existing replay in a separate, non-web JVM with its own historical clock. */
final class PublicDemoMaintenance {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final Duration RETRY = Duration.ofMinutes(1);

    private PublicDemoMaintenance() { }

    static void run(BaselineTrainingPlan source, Map<String, String> options) throws InterruptedException {
        require(BaselineCatalogDevApply.DATABASE.equals(options.get("--db"))
                && PublicDemoAccount.EMAIL.equals(options.get("--owner"))
                && PublicDemoAccount.ID.toString().equals(options.get("--account-id")),
                "Daily replay requires the dedicated database and reserved demo identity");
        Clock now = Clock.system(KST);
        while (!Thread.currentThread().isInterrupted()) {
            LocalDate date = LocalDate.now(now);
            Instant deadline;
            try {
                var plan = source.generate(date);
                var result = BaselineCatalogDevApply.withDedicatedDatabase(source, plan,
                        (app, url) -> date.equals(LocalDate.now(now))
                                ? restoreIfDue(app, source, plan, url)
                                : Map.of("result", "ROLLOVER", "generation", "-"));
                System.out.println("event=public_demo.baseline outcome=" + result.get("result") + " date=" + date
                        + " generation=" + result.get("generation"));
                deadline = date.plusDays(1).atStartOfDay(KST).toInstant();
            } catch (Exception failure) {
                System.err.println("event=public_demo.baseline outcome=FAILED date=" + date + " reason="
                        + failure.getClass().getSimpleName());
                deadline = now.instant().plus(RETRY);
            }
            for (long remaining; (remaining = Duration.between(now.instant(), deadline).toMillis()) > 0;) {
                Thread.sleep(Math.min(remaining, RETRY.toMillis()));
            }
        }
    }

    static Map<String, Object> restoreIfDue(ConfigurableApplicationContext app, BaselineTrainingPlan source,
                                             BaselineTrainingPlan.Plan plan, String url) {
        var manager = app.getBean("workoutTransactionManager", PlatformTransactionManager.class);
        return new TransactionTemplate(manager).execute(status -> {
            var jdbc = app.getBean(JdbcTemplate.class);
            require(BaselineCatalogDevApply.DATABASE.equals(jdbc.queryForObject("SELECT current_database()", String.class)),
                    "Expected the dedicated demo database");
            require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT recovery_service_open(false)", Boolean.class)),
                    "Recovery gate is closed");
            // Serialize initialization while the reserved user row may not yet exist.
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.queryForList("SELECT pg_advisory_xact_lock(181840018)");
            var demo = BaselineAccountFixture.lockPublicDemo(app, 0);
            var finished = jdbc.query("SELECT baseline_date, seeded_generation FROM public_demo_baseline WHERE user_id=?",
                    (row, index) -> new Applied(row.getObject(1, LocalDate.class), row.getLong(2)), demo.id())
                    .stream().findFirst();
            if (finished.isPresent()) {
                var previous = finished.get();
                require(!previous.date().isAfter(plan.today()), "Demo baseline is dated after the current KST day");
                if (previous.date().equals(plan.today()) && previous.generation() == demo.dataGeneration()) {
                    return Map.of("result", "UNCHANGED", "generation", demo.dataGeneration());
                }
            }
            return BaselineCatalogDevApply.replace(app, source, plan, url, demo, List.of("78"));
        });
    }

    static void markApplied(JdbcTemplate jdbc, Account account, LocalDate day) {
        if (!PublicDemoAccount.is(account.id())) return;
        jdbc.update("""
                INSERT INTO public_demo_baseline (user_id, baseline_date, seeded_generation) VALUES (?,?,?)
                ON CONFLICT (user_id) DO UPDATE SET baseline_date=excluded.baseline_date,
                    seeded_generation=excluded.seeded_generation
                """, account.id(), day, account.dataGeneration());
    }

    private record Applied(LocalDate date, long generation) { }
}

