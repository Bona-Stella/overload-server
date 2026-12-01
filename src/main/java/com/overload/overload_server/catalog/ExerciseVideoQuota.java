package com.overload.overload_server.catalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExerciseVideoQuota {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate writes;
    private final Clock clock;
    private final int dailyLimit;
    private final int monthlyLimit;

    ExerciseVideoQuota(JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock,
                       @Value("${overload.exercise-demo.daily-limit}") int dailyLimit,
                       @Value("${overload.exercise-demo.monthly-limit}") int monthlyLimit) {
        if (dailyLimit < 1 || monthlyLimit < 1) throw new IllegalArgumentException("Exercise video limits must be positive");
        this.jdbc = jdbc;
        this.clock = clock;
        this.dailyLimit = dailyLimit;
        this.monthlyLimit = monthlyLimit;
        writes = new TransactionTemplate(manager);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Returns zero after committing an attempt, or the seconds until both limits allow a request. */
    long reserve(UUID userId) {
        return Objects.requireNonNull(writes.execute(status -> {
            jdbc.update("INSERT INTO exercise_video_usage(user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING", userId);
            var usage = Objects.requireNonNull(jdbc.queryForObject("""
                    SELECT usage_date, daily_attempts, monthly_attempts
                    FROM exercise_video_usage WHERE user_id = ? FOR UPDATE
                    """, (row, index) -> new Usage(row.getObject(1, LocalDate.class), row.getInt(2), row.getInt(3)), userId));
            // Sample the clock after acquiring the row lock so a waiter uses the new period after midnight.
            var now = clock.instant();
            var today = now.atZone(SEOUL).toLocalDate();
            // Preserve usage if a server's clock is behind the most recent reservation.
            var date = today.isBefore(usage.date()) ? usage.date() : today;
            var month = date.withDayOfMonth(1);
            int daily = date.equals(usage.date()) ? usage.daily() : 0;
            int monthly = month.equals(usage.date().withDayOfMonth(1)) ? usage.monthly() : 0;
            if (daily >= dailyLimit || monthly >= monthlyLimit) {
                var next = monthly >= monthlyLimit ? month.plusMonths(1) : date.plusDays(1);
                var wait = Duration.between(now, next.atStartOfDay(SEOUL).toInstant());
                return wait.toSeconds() + (wait.getNano() == 0 ? 0 : 1);
            }
            jdbc.update("""
                    UPDATE exercise_video_usage SET usage_date = ?, daily_attempts = ?, monthly_attempts = ? WHERE user_id = ?
                    """, date, daily + 1, monthly + 1, userId);
            return 0L;
        }));
    }

    private record Usage(LocalDate date, int daily, int monthly) { }
}
