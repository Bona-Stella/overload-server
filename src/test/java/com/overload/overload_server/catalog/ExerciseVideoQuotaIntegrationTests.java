package com.overload.overload_server.catalog;

import com.overload.overload_server.account.AccountTiers;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("postgres")
@Testcontainers
class ExerciseVideoQuotaIntegrationTests {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_video_quota_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    private static JdbcTemplate jdbc;
    private UUID user;

    @BeforeAll
    static void applySchema() {
        var source = source();
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).load().migrate();
    }

    @BeforeEach
    void createUser() {
        user = member();
    }

    @Test
    void dailyAndMonthlyLimitsShareStorageAcrossInstancesAndIsolateAccounts() {
        var clock = new QuotaClock("2026-11-30T15:00:00Z");
        var first = quota(clock);
        for (int day = 1; day <= 10; day++) {
            for (int count = 0; count < 20; count++) assertThat(first.reserve(user)).isZero();
            assertThat(first.reserve(user)).isEqualTo((day < 10 ? 1 : 22) * 86400);
            clock.now = clock.now.plusSeconds(86400);
        }
        var restarted = quota(clock);
        assertThat(restarted.reserve(user)).isEqualTo(21 * 86400);
        assertThat(counts(user)).containsExactly(20, 200);
        var other = member();
        assertThat(restarted.reserve(other)).isZero();
        assertThat(counts(other)).containsExactly(1, 1);
        clock.now = Instant.parse("2026-12-31T15:00:00Z");
        assertThat(restarted.reserve(user)).isZero();
        assertThat(counts(user)).containsExactly(1, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-01T14:59:59Z", "2026-12-31T14:59:59Z", "2028-02-29T14:59:59Z"})
    void rolloverUsesKoreanMidnightIncludingMonthYearAndLeapDay(String endOfDay) {
        var clock = new QuotaClock(endOfDay);
        var first = quota(clock);
        for (int count = 0; count < 20; count++) assertThat(first.reserve(user)).isZero();
        assertThat(first.reserve(user)).isEqualTo(1);
        clock.now = clock.now.plusSeconds(1);
        assertThat(quota(clock).reserve(user)).isZero();
        int monthly = endOfDay.startsWith("2026-12-01") ? 21 : 1;
        assertThat(counts(user)).containsExactly(1, monthly);
    }

    @Test
    void concurrentServersAllowOnlyOneAtEitherBoundary() throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-12-12T14:00:00Z"), ZoneOffset.UTC);
        var first = quota(clock);
        var second = quota(clock);
        for (int count = 0; count < 19; count++) assertThat(first.reserve(user)).isZero();
        race(first, second);
        assertThat(counts(user)).containsExactly(20, 20);
        jdbc.update("UPDATE exercise_video_usage SET daily_attempts = 8, monthly_attempts = 199 WHERE user_id = ?", user);
        race(first, second);
        assertThat(counts(user)).containsExactly(9, 200);
    }

    @Test
    @SuppressWarnings("unchecked")
    void attemptsAreCommittedBeforeTheProviderAndRemainAfterFailedOrLostResponses() throws Exception {
        var quota = quota(Clock.fixed(Instant.parse("2026-12-12T14:00:00Z"), ZoneOffset.UTC));
        var http = mock(HttpClient.class);
        var service = new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "test-key", "exr_Test", http);
        assertThatThrownBy(() -> service.videoUrl(user)).isInstanceOfSatisfying(
                ExerciseDemoVideoService.VideoFailure.class, failure -> assertThat(failure.status).isEqualTo(403));
        assertThat(counts(user)).isEmpty();
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", user);
        assertThat(new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, false, "test-key", "exr_Test", http).videoUrl(user)).isNull();
        assertThat(counts(user)).isEmpty();
        verifyNoInteractions(http);
        when(http.send(any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(counts(user)).containsExactly(1, 1);
            throw new HttpTimeoutException("test timeout");
        });
        assertThatThrownBy(() -> service.videoUrl(user)).isInstanceOf(ExerciseDemoVideoService.VideoFailure.class);
        var response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(429);
        doReturn(response).when(http).send(any(), any());
        assertThatThrownBy(() -> service.videoUrl(user)).isInstanceOf(ExerciseDemoVideoService.VideoFailure.class);
        assertThat(counts(user)).containsExactly(2, 2);
        jdbc.update("DELETE FROM exercise_video_access WHERE user_id = ?", user);
        assertThat(jdbc.update("WITH identity AS (DELETE FROM auth_identities WHERE user_id = ?) DELETE FROM users WHERE id = ?", user, user)).isOne();
        assertThat(counts(user)).isEmpty();
    }

    @Test
    void databaseEnforcesNonnegativeCountersAndOneRowPerAccount() {
        jdbc.update("INSERT INTO exercise_video_usage(user_id) VALUES (?)", user);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO exercise_video_usage(user_id) VALUES (?)", user))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE exercise_video_usage SET daily_attempts = -1 WHERE user_id = ?", user))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE exercise_video_usage SET monthly_attempts = -1 WHERE user_id = ?", user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static UUID member() {
        return jdbc.queryForObject("""
                WITH member AS (INSERT INTO users(id) VALUES (gen_random_uuid()) RETURNING id)
                INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
                SELECT gen_random_uuid(),id,'email','overload:email',repeat(md5(id::text),2),decode('00','hex') FROM member
                RETURNING user_id
                """, UUID.class);
    }

    private void race(ExerciseVideoQuota first, ExerciseVideoQuota second) throws Exception {
        var go = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(8)) {
            var attempts = new ArrayList<Future<Long>>();
            for (int index = 0; index < 8; index++) {
                var server = index % 2 == 0 ? first : second;
                attempts.add(workers.submit(() -> { go.await(); return server.reserve(user); }));
            }
            go.countDown();
            var results = new ArrayList<Long>();
            for (var attempt : attempts) results.add(attempt.get(15, TimeUnit.SECONDS));
            assertThat(results.stream().filter(delay -> delay == 0)).hasSize(1);
            assertThat(results.stream().filter(delay -> delay > 0)).hasSize(7);
        }
    }

    private List<Integer> counts(UUID id) {
        return new JdbcTemplate(source()).query("SELECT daily_attempts, monthly_attempts FROM exercise_video_usage WHERE user_id = ?",
                (row, index) -> List.of(row.getInt(1), row.getInt(2)), id).stream().findFirst().orElse(List.of());
    }

    private static ExerciseVideoQuota quota(Clock clock) {
        var source = source();
        return new ExerciseVideoQuota(new JdbcTemplate(source), new JdbcTransactionManager(source), clock, 20, 200);
    }

    private static DriverManagerDataSource source() {
        return new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static final class QuotaClock extends Clock {
        Instant now;
        QuotaClock(String now) { this.now = Instant.parse(now); }
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
