package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.BaselineAccountFixture;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.catalog.BaselineCatalogFixture;
import com.overload.overload_server.statistics.BaselineStatisticsFixture;
import com.overload.overload_server.statistics.DailyTrainingReviewService;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;

import static com.overload.overload_server.workoutsession.BaselineTrainingPlan.require;

final class BaselineCatalogDevApply {
    static final String DATABASE = "overload_catalog_dev";

    private BaselineCatalogDevApply() { }

    static Map<String, Object> run(BaselineTrainingPlan source, BaselineTrainingPlan.Plan plan,
                                   Map<String, String> options, boolean demo) throws IOException {
        var id = demo ? PublicDemoAccount.ID : InternalTestAccount.ID;
        var email = demo ? PublicDemoAccount.EMAIL : InternalTestAccount.EMAIL;
        require(DATABASE.equals(options.get("--db")) && email.equals(options.get("--owner"))
                && id.toString().equals(options.get("--account-id")), "Apply requires the designated catalog-dev DB, email and account UUID");
        require(options.getOrDefault("--expect-generation", "").matches("0|[1-9][0-9]{0,18}"),
                "Apply requires an explicit --expect-generation");
        var expected = Long.parseLong(options.get("--expect-generation"));
        require(expected < Long.MAX_VALUE, "Cannot advance the expected generation");
        require(plan.today().equals(LocalDate.now(source.zone)), "Apply requires today's date in Asia/Seoul");

        return withDedicatedDatabase(source, plan, (app, url) -> {
            var transaction = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
            return Objects.requireNonNull(transaction.execute(tx ->
                    apply(app, source, plan, url, expected, id, demo, List.of("81", "82", "83", "84", "85", "86"))));
        });
    }

    static <T> T withDedicatedDatabase(BaselineTrainingPlan source, BaselineTrainingPlan.Plan plan,
                                        java.util.function.BiFunction<ConfigurableApplicationContext, String, T> action) throws IOException {
        var config = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".env.catalog-dev"))) {
            config.load(reader);
        }
        require(DATABASE.equals(config.getProperty("POSTGRES_DB")) && "16484".equals(config.getProperty("POSTGRES_PORT")),
                "Expected dedicated local PostgreSQL at 127.0.0.1:16484");
        String user = config.getProperty("POSTGRES_USER", "");
        String password = config.getProperty("POSTGRES_PASSWORD", "");
        require(!user.isBlank() && !password.isBlank(), "Missing dedicated DB credentials");
        String url = "jdbc:postgresql://127.0.0.1:16484/" + DATABASE;
        BaselineTrainingReplay.clock(plan.days().getFirst().date().atStartOfDay(source.zone).toInstant());
        try (var app = BaselineTrainingCommand.start(url, user, password, false,
                config.getProperty("EMAIL_AES_KEY"), config.getProperty("EMAIL_SEARCH_HMAC_KEY"))) {
            return action.apply(app, url);
        }
    }

    static Map<String, Object> apply(ConfigurableApplicationContext app, BaselineTrainingPlan source,
                                     BaselineTrainingPlan.Plan plan, String url, long expected, UUID id, boolean demo,
                                     List<String> supportedSchemas) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var locked = demo ? BaselineAccountFixture.lockPublicDemo(app, expected) : BaselineAccountFixture.lock(app, InternalTestAccount.EMAIL, id);
        if (locked.dataGeneration() == expected + 1) {
            var ids = jdbc.query("SELECT id FROM workout_sessions WHERE user_id=? AND data_generation=?",
                    (row, index) -> row.getObject("id", UUID.class), id, locked.dataGeneration());
            require(new HashSet<>(ids).containsAll(new BaselineTrainingReplay(app, source, locked).sessionIds(plan)),
                    "The newer generation does not contain this dataset");
            return Map.of("result", "UNCHANGED", "database", DATABASE, "accountId", id,
                    "generation", locked.dataGeneration());
        }
        require(locked.dataGeneration() == expected, "Expected workout generation no longer matches");

        return replace(app, source, plan, url, locked, supportedSchemas);
    }

    static Map<String, Object> replace(ConfigurableApplicationContext app, BaselineTrainingPlan source,
                                       BaselineTrainingPlan.Plan plan, String url, Account locked,
                                       List<String> supportedSchemas) {
        var jdbc = app.getBean(JdbcTemplate.class);
        try {
            if (url != null) BaselineCatalogFixture.requireCatalogDev(jdbc, url, supportedSchemas);
            else {
                require(PublicDemoAccount.is(locked.id()), "Expected the reserved public demo owner");
                BaselineCatalogFixture.requirePublicDemoCatalog(jdbc, supportedSchemas);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var id = locked.id();
        var expected = locked.dataGeneration();
        var protectedBefore = BaselineAccountFixture.protectedRows(jdbc, id);
        var oldRoutines = count(jdbc, "routines", id, expected);
        var oldSessions = count(jdbc, "workout_sessions", id, expected);
        var owner = BaselineAccountFixture.reset(app, locked);
        var replay = new BaselineTrainingReplay(app, source, owner);
        var results = replay.apply(plan).orElseThrow();
        BaselineStatisticsFixture.review(app.getBean(DailyTrainingReviewService.class), id, owner.dataGeneration(), Instant.now());
        var verified = new LinkedHashMap<>(BaselineTrainingCommand.verify(app, source, plan, owner, results));
        require(count(jdbc, "routines", id, expected) == 0 && count(jdbc, "workout_sessions", id, expected) == 0
                && count(jdbc, "routines", id, owner.dataGeneration()) == source.routines.size()
                && count(jdbc, "workout_sessions", id, owner.dataGeneration()) == replay.sessionIds(plan).size(),
                "Unexpected routine/session counts after generation replacement");
        require(protectedBefore.equals(BaselineAccountFixture.protectedRows(jdbc, id)), "Authentication or video grant changed");
        PublicDemoMaintenance.markApplied(jdbc, owner, plan.today());
        verified.putAll(Map.of("result", "APPLIED", "database", jdbc.queryForObject("SELECT current_database()", String.class), "accountId", id,
                "previousGeneration", expected, "generation", owner.dataGeneration(), "removedRoutines", oldRoutines,
                "removedSessions", oldSessions, "routines", source.routines.size()));
        return verified;
    }

    private static int count(JdbcTemplate jdbc, String table, UUID owner, long generation) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=? AND data_generation=?",
                Integer.class, owner, generation);
    }
}
