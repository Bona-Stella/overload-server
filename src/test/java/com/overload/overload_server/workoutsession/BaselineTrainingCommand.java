package com.overload.overload_server.workoutsession;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.catalog.BaselineCatalogFixture;
import com.overload.overload_server.deload.DeloadWeeklyFinalization;
import com.overload.overload_server.statistics.BaselineStatisticsFixture;
import com.overload.overload_server.statistics.DailyTrainingReviewService;
import com.overload.overload_server.statistics.GrowthService;
import com.overload.overload_server.statistics.StatisticsService;
import com.overload.testfixture.EmailOtpFixtures;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;

import static com.overload.overload_server.workoutsession.BaselineTrainingPlan.*;

public final class BaselineTrainingCommand {
    private static final String DATABASE = "overload_baseline_fixture";
    private static final String OWNER = "baseline@fixture.invalid";

    private BaselineTrainingCommand() { }

    public static void main(String[] args) throws Exception {
        require(args.length >= 1, "Use validate, plan, apply-isolated, apply-catalog-dev, restore-public-demo, maintain-public-demo, maintain-production-demo or reset-production-demo");
        var options = new HashMap<String, String>();
        var mode = args[0];
        require(Set.of("validate", "plan", "apply-isolated", "apply-catalog-dev", "restore-public-demo", "maintain-public-demo",
                "maintain-production-demo", "reset-production-demo").contains(mode), "Unknown command");
        boolean demo = mode.equals("restore-public-demo");
        boolean maintenance = mode.equals("maintain-public-demo");
        boolean production = mode.endsWith("-production-demo");
        boolean catalogDev = mode.equals("apply-catalog-dev") || demo || maintenance || production;
        for (int i = 1; i < args.length; i++) {
            var pair = args[i].split("=", 2);
            require(pair.length == 2 && !pair[1].isBlank()
                    && Set.of("--date", "--output", "--db", "--owner", "--account-id", "--expect-generation").contains(pair[0])
                    && options.putIfAbsent(pair[0], pair[1]) == null, "Expected a unique --key=value option");
        }
        require(mode.equals("plan") || !options.containsKey("--output"), "Output requires plan");
        require(!mode.equals("apply-isolated") || DATABASE.equals(options.get("--db")) && OWNER.equals(options.get("--owner")),
                "Apply requires the explicit disposable database and fixture-only owner");
        require(mode.equals("apply-isolated") || catalogDev || !options.containsKey("--db") && !options.containsKey("--owner"),
                "Database options require an apply mode");
        require(catalogDev || !options.containsKey("--account-id") && !options.containsKey("--expect-generation"),
                "The account UUID and expected generation require apply-catalog-dev");
        var source = new BaselineTrainingPlan(SOURCE);
        if (production) {
            PublicDemoMaintenance.production(source, options, mode.equals("reset-production-demo"));
            return;
        }
        if (maintenance) {
            require(options.keySet().equals(Set.of("--db", "--owner", "--account-id")), "Daily replay uses the current KST date and locked generation");
            PublicDemoMaintenance.run(source, options);
            return;
        }
        var date = options.containsKey("--date") ? LocalDate.parse(options.get("--date")) : LocalDate.now(source.zone);
        require(date.getYear() >= 2000 && date.getYear() <= 9998, "Date outside fixture range");
        var plan = source.generate(date);
        var summary = new LinkedHashMap<>(summary(plan));
        if (mode.equals("plan") && options.containsKey("--output")) {
            var output = Path.of(options.get("--output")).toAbsolutePath().normalize();
            require(Files.isDirectory(output.getParent()), "Output directory must exist");
            Files.writeString(output, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(plan) + "\n",
                    java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE);
        }
        if (mode.equals("apply-isolated")) summary.putAll(apply(source, plan));
        if (catalogDev) summary.putAll(BaselineCatalogDevApply.run(source, plan, options, demo));
        System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(summary));
    }

    private static Map<String, Object> summary(Plan plan) {
        return Map.of("datasetVersion", plan.version(), "date", plan.today(), "rebasedAt", plan.rebasedAt(),
                "from", plan.days().getFirst().date(), "through", plan.days().getLast().date(), "days", plan.days().size(),
                "planned", plan.days().stream().filter(d -> d.scheduled() != null).count(),
                "sessions", plan.days().stream().mapToInt(d -> d.sessions().size()).sum());
    }

    static Map<String, Object> apply(BaselineTrainingPlan source, Plan plan) throws Exception {
        // This process owns the container and accepts neither a data source URL nor a real account.
        try (var postgres = new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName(DATABASE)
                .withUsername("overload_fixture").withPassword(UUID.randomUUID().toString())) {
            postgres.start();
            BaselineTrainingReplay.clock(plan.days().getFirst().date().atStartOfDay(source.zone).toInstant());
            try (var app = start(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword(), true)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                require(DATABASE.equals(jdbc.queryForObject("SELECT current_database()", String.class)), "Wrong fixture database");
                require("87".equals(jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1",
                        String.class)), "Wrong schema version");
                var accountCreated = plan.days().getFirst().date().atStartOfDay(source.zone).toInstant();
                jdbc.execute("""
                        ALTER TABLE users
                            ALTER COLUMN created_at SET DEFAULT TIMESTAMPTZ '%s',
                            ALTER COLUMN updated_at SET DEFAULT TIMESTAMPTZ '%s'
                        """.formatted(accountCreated, accountCreated));
                var owner = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(OWNER), "기준 운동 검증");
                var unrelated = app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email("untouched@fixture.invalid"), "보존 검증");
                var transaction = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
                var replay = new BaselineTrainingReplay(app, source, owner);
                var results = Objects.requireNonNull(transaction.execute(tx -> {
                    try { BaselineCatalogFixture.load(jdbc); }
                    catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                    return replay.apply(plan).orElseThrow();
                }));
                require(Boolean.TRUE.equals(transaction.execute(tx -> replay.apply(plan).isEmpty())), "Replay duplicated an applied window");
                var review = app.getBean(DailyTrainingReviewService.class);
                for (int i = 0; i < 3; i++) review.reviewBatch();
                require(jdbc.queryForObject("SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, unrelated.id()) == 0
                        && jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id=?", Integer.class, unrelated.id()) == 0,
                        "Another account was modified");
                var verified = new LinkedHashMap<>(verify(app, source, plan, owner, results));
                var weekly = app.getBean(DeloadWeeklyFinalization.class);
                for (int i = 0; i < 4; i++) weekly.runBatch();
                verified.put("deloadAccumulation", weekly.accumulated(owner.id(), owner.dataGeneration()));
                verified.put("deloadWeeks", jdbc.queryForList("""
                        SELECT week_start::text AS week_start, status, e_numerator, e_denominator, n, operation,
                               contribution_numerator, contribution_denominator
                        FROM deload_weekly_assessments WHERE user_id=? AND data_generation=? AND epoch=0
                        ORDER BY week_start
                        """, owner.id(), owner.dataGeneration()));
                verified.put("isolatedDatabase", DATABASE);
                verified.put("identicalRetry", "UNCHANGED");
                return verified;
            }
        }
    }

    static ConfigurableApplicationContext start(String url, String user, String password, boolean migrate) {
        return start(url, user, password, migrate, null, null);
    }

    static ConfigurableApplicationContext start(String url, String user, String password, boolean migrate,
                                                 String emailAesKey, String emailSearchKey) {
        var extra = new ArrayList<String>();
        if (emailAesKey != null || emailSearchKey != null) {
            require(emailAesKey != null && emailSearchKey != null, "Both dedicated email protection keys are required");
            extra.add("--EMAIL_AES_KEY=" + emailAesKey);
            extra.add("--EMAIL_SEARCH_HMAC_KEY=" + emailSearchKey);
        }
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        extra.addAll(List.of(

                "--spring.config.location=classpath:/application.yaml",
                        "--spring.profiles.active=integration", "--spring.profiles.include=",
                        "--spring.datasource.url=" + url, "--spring.datasource.username=" + user,
                        "--spring.datasource.password=" + password, "--spring.flyway.enabled=" + migrate,
                        "--spring.flyway.url=" + url, "--spring.flyway.user=" + user,
                        "--spring.flyway.password=" + password, "--spring.flyway.clean-disabled=true",
                        "--server.address=127.0.0.1", "--server.port=0", "--overload.exercise-demo.enabled=false",
                        "--overload.workout.review.enabled=false", "--overload.workout.expiry.enabled=false", "--overload.auth.cleanup.cron=-",
                        "--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(key), "--OTP_EMAIL_ENABLED=false",
                        "--GOOGLE_OIDC_ENABLED=false", "--GOOGLE_REAUTH_ENABLED=false", "--spring.session.jdbc.cleanup-cron=-",
                        "--logging.level.root=WARN", "--spring.main.banner-mode=off"));
        return new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class)
                .web(migrate ? WebApplicationType.SERVLET : WebApplicationType.NONE)
                .run(extra.toArray(String[]::new));
    }

    static Map<String, Object> verify(ConfigurableApplicationContext app, BaselineTrainingPlan source, Plan plan,
                                      Account owner, BaselineTrainingReplay.Results results) {
        var stats = BaselineStatisticsFixture.overview(app.getBean(StatisticsService.class), owner.id(), plan.days().getFirst().date(), plan.today());
        var observed = stats.statistics();
        require(observed.summary().completedSets().equals(Integer.toString(results.sets()))
                && observed.summary().volumeLoadKg().equals(results.volumeKg())
                && observed.cardioActiveMs().equals(Long.toString(results.cardioMs()))
                && observed.officialWorkoutMs().equals(Long.toString(results.timeMs()))
                && Objects.equals(observed.plannedWorkoutDays(), 78) && stats.unknownPlanDays() == 0,
                "Official overview differs from replay totals");
        require(stats.plannedDays().stream().filter(d -> d.status().equals("REST")).count() == 13
                && stats.plannedDays().stream().anyMatch(d -> "MISSED".equals(d.reviewStatus())), "Schedule/review mismatch");
        require(app.getBean(JdbcTemplate.class).queryForObject("""
                SELECT count(*) FROM workout_sessions WHERE user_id=? AND data_generation=? AND (workout_date>=? OR status<>'FINISHED')
                """, Integer.class, owner.id(), owner.dataGeneration(), plan.today()) == 0, "Found current/future or active fixture session");
        var growth = app.getBean(GrowthService.class);
        var resistance = source.routines.get(source.week.get(1)).weights().getFirst().exercise();
        var assist = source.routines.values().stream().flatMap(r -> r.weights().stream()).filter(Weight::assistance).findFirst().orElseThrow().exercise();
        var ordinary = JSON.valueToTree(BaselineStatisticsFixture.growth(growth, owner.id(), resistance));
        var assisted = JSON.valueToTree(BaselineStatisticsFixture.growth(growth, owner.id(), assist));
        verifyGrowth(ordinary, false);
        verifyGrowth(assisted, true);
        return Map.of("replay", results, "plannedDays", observed.plannedWorkoutDays(), "restDays", 13,
                "ordinaryGrowthKg", growthWeights(ordinary), "assistedGrowthKg", growthWeights(assisted));
    }

    private static void verifyGrowth(tools.jackson.databind.JsonNode history, boolean assistance) {
        var points = history.path("points");
        require(points.isArray() && growthWeights(history).size() >= 4, "Missing official approval milestones");
        boolean improving = false, regression = false;
        for (var point : points) {
            if (point.path("source").asString().equals("FIRST_WORKOUT")) continue;
            var next = new BigDecimal(point.path("approvedWeightKg").asString());
            var previous = new BigDecimal(point.path("previousWeightKg").asString());
            int change = next.compareTo(previous);
            improving |= assistance ? change < 0 : change > 0;
            regression |= assistance ? change > 0 : change < 0;
        }
        require(improving && regression, "Missing variation in official approval milestones");
    }

    private static List<String> growthWeights(tools.jackson.databind.JsonNode growth) {
        var points = growth.path("points").values().stream()
                .filter(point -> !point.path("source").asString().equals("FIRST_WORKOUT")).toList();
        var result = new ArrayList<String>();
        result.add(points.getLast().path("previousWeightKg").asString());
        for (var p : points.reversed()) result.add(p.path("approvedWeightKg").asString());
        return result;
    }
}
