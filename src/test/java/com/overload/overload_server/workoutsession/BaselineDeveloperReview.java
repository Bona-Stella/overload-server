package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.BaselineAccountFixture;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.function.Consumer;

/** One-time fixture for the separately selected common-review volume. */
public final class BaselineDeveloperReview {
    private BaselineDeveloperReview() { }

    public static void initialize(ConfigurableApplicationContext app, LocalDate date, boolean initialized,
                                  Consumer<Instant> setTime) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var lookup = app.getBean(com.overload.overload_server.auth.email.EmailProtection.class).lookup(InternalTestAccount.EMAIL);
        var transaction = new TransactionTemplate(app.getBean("workoutTransactionManager", PlatformTransactionManager.class));
        transaction.executeWithoutResult(status -> {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM auth_identities
                      WHERE user_id=? AND provider='email' AND issuer='overload:email' AND subject=?)
                    """, Boolean.class, InternalTestAccount.ID, lookup))) {
                return;
            }
            if (initialized || Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users)", Boolean.class))) {
                throw new IllegalStateException("Developer baseline requires an empty review database or the reserved developer identity");
            }
            BaselineTrainingPlan source;
            try {
                source = new BaselineTrainingPlan(BaselineTrainingPlan.SOURCE);
                BaselineCatalogFixture.load(jdbc);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            var plan = source.generate(date);
            var firstDay = plan.days().getFirst().date().atStartOfDay(source.zone).toInstant();
            setTime.accept(firstDay);
            var owner = BaselineAccountFixture.provisionInternal(app);
            jdbc.update("UPDATE users SET created_at=?, updated_at=? WHERE id=?",
                    Timestamp.from(firstDay), Timestamp.from(firstDay), owner.id());
            var results = new BaselineTrainingReplay(app, source, owner, setTime).apply(plan).orElseThrow();
            BaselineStatisticsFixture.review(app.getBean(DailyTrainingReviewService.class), owner.id(), owner.dataGeneration(),
                    plan.today().atStartOfDay(source.zone).plusHours(12).toInstant());
            BaselineTrainingCommand.verify(app, source, plan, owner, results);
        });
    }
}
