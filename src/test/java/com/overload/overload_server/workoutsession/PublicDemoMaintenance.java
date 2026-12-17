package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.OverloadServerApplication;
import com.overload.testfixture.EmailOtpFixtures;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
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
import java.util.Set;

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
        return restore(app, source, plan, url, null);
    }

    static void production(BaselineTrainingPlan source, Map<String, String> options, boolean manual) throws InterruptedException {
        var database = options.get("--db");
        require(options.keySet().equals(manual ? Set.of("--db", "--owner", "--account-id", "--expect-generation")
                        : Set.of("--db", "--owner", "--account-id"))
                && database != null && database.matches("[a-z][a-z0-9_]{0,62}") && !database.equals(BaselineCatalogDevApply.DATABASE)
                && PublicDemoAccount.EMAIL.equals(options.get("--owner")) && PublicDemoAccount.ID.toString().equals(options.get("--account-id")),
                "Production replay requires an explicit database and the reserved demo identity");
        Long generation = manual ? Long.valueOf(options.get("--expect-generation")) : null;
        require(!manual || generation >= 0, "Expected a nonnegative generation");
        while (!Thread.currentThread().isInterrupted()) {
            var date = LocalDate.now(KST);
            var plan = source.generate(date);
            BaselineTrainingReplay.clock(plan.days().getFirst().date().atStartOfDay(KST).toInstant());
            Instant deadline;
            try (var app = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.profiles.active=production", "--spring.profiles.include=", "--spring.flyway.enabled=false",
                         "--overload.workout.review.enabled=false", "--overload.workout.expiry.enabled=false",
                         "--OTP_EMAIL_ENABLED=false", "--GOOGLE_OIDC_ENABLED=false", "--GOOGLE_REAUTH_ENABLED=false")) {
                var jdbc = app.getBean(JdbcTemplate.class);
                require(database.equals(app.getEnvironment().getProperty("OVERLOAD_PUBLIC_DEMO_DATABASE"))
                        && database.equals(jdbc.queryForObject("SELECT current_database()", String.class)), "Production demo database mismatch");
                require(date.equals(LocalDate.now(KST)), "Retry with today's KST baseline");
                var result = restore(app, source, plan, null, generation);
                System.out.println("event=public_demo.baseline outcome=" + result.get("result") + " date=" + date
                        + " generation=" + result.get("generation"));
                if (manual) return;
                deadline = date.plusDays(1).atStartOfDay(KST).toInstant();
            } catch (Exception failure) {
                if (manual) throw failure;
                System.err.println("event=public_demo.baseline outcome=FAILED date=" + date + " reason=" + failure.getClass().getSimpleName());
                deadline = Instant.now().plus(RETRY);
            }
            for (long remaining; (remaining = Duration.between(Instant.now(), deadline).toMillis()) > 0;) {
                Thread.sleep(Math.min(remaining, RETRY.toMillis()));
            }
        }
    }

    static Map<String, Object> restore(ConfigurableApplicationContext app, BaselineTrainingPlan source,
                                                BaselineTrainingPlan.Plan plan, String localUrl, Long forceGeneration) {
        var manager = app.getBean("workoutTransactionManager", PlatformTransactionManager.class);
        return new TransactionTemplate(manager).execute(status -> {
            var jdbc = app.getBean(JdbcTemplate.class);
            require(localUrl == null || BaselineCatalogDevApply.DATABASE.equals(jdbc.queryForObject("SELECT current_database()", String.class)),
                    "Expected the dedicated demo database");
            require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT recovery_service_open(?)", Boolean.class, localUrl == null)),
                    "Recovery gate is closed");
            // Serialize initialization while the reserved user row may not yet exist.
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.queryForList("SELECT pg_advisory_xact_lock(181840018)");
            var demo = BaselineAccountFixture.lockPublicDemo(app, 0);
            require(forceGeneration == null || forceGeneration == demo.dataGeneration(), "Demo generation changed since operator confirmation");
            var finished = jdbc.query("SELECT baseline_date, seeded_generation FROM public_demo_baseline WHERE user_id=?",
                    (row, index) -> new Applied(row.getObject(1, LocalDate.class), row.getLong(2)), demo.id())
                    .stream().findFirst();
            if (finished.isPresent()) {
                var previous = finished.get();
                require(!previous.date().isAfter(plan.today()), "Demo baseline is dated after the current KST day");
                if (forceGeneration == null && previous.date().equals(plan.today()) && previous.generation() == demo.dataGeneration()) {
                    return Map.of("result", "UNCHANGED", "generation", demo.dataGeneration());
                }
            }
            return BaselineCatalogDevApply.replace(app, source, plan, localUrl, demo, localUrl == null ? List.of("83") : List.of("78", "81", "82", "83"));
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

