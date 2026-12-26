package com.overload.overload_server.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.overload.overload_server.observability.OperationalLog;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SupportInquiries {
    static final Duration INTERVAL = Duration.ofMinutes(1);
    static final int DAILY_LIMIT = 5;
    static final int OPEN_LIMIT = 3;
    static final int BODY_LIMIT = 2000;
    static final Duration RETENTION = Duration.ofDays(30);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;

    SupportInquiries(JdbcTemplate jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** The request ID becomes the inquiry ID, so repeating an unanswered request never sends it twice. */
    record Submission(UUID requestId, UUID expectedUserId, String kind, String body, String appVersion, String execution,
                      ErrorDetail error) {}

    /** The fields the app shows in its error details. Anything else in the request is dropped. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ErrorDetail(String title, String errorCode, String event, Instant occurredAt, String feature, Integer status,
                       String releaseId, String requestId, String proxyRequestId, String diagnosticId) {}

    record Receipt(UUID id, Instant createdAt) {}

    @Transactional
    public Receipt submit(UUID owner, Submission input) {
        String body = validate(input);
        String error = input.error() == null ? null : json.writeValueAsString(input.error());
        // Serializes one member's submissions, so parallel requests cannot pass the limits together.
        if (jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, owner).isEmpty()) {
            throw new InquiryFailure(401, "AUTHENTICATION_REQUIRED");
        }
        var previous = jdbc.query("""
                SELECT created_at, user_id = ? AND kind = ? AND body = ? AND app_version IS NOT DISTINCT FROM ?
                    AND execution IS NOT DISTINCT FROM ? AND error_detail IS NOT DISTINCT FROM CAST(? AS jsonb) AS same
                FROM support_inquiries WHERE id = ?
                """, (row, index) -> row.getBoolean("same") ? new Receipt(input.requestId(), row.getTimestamp("created_at").toInstant()) : null,
                owner, input.kind(), body, input.appVersion(), input.execution(), error, input.requestId());
        if (!previous.isEmpty()) {
            if (previous.getFirst() == null) throw new InquiryFailure(409, "REQUEST_CONFLICT");
            return previous.getFirst();
        }
        // Read the clock after the lock so a waiting request is measured against the one before it.
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        requireAllowed(owner, now);
        try {
            jdbc.update("""
                    INSERT INTO support_inquiries (id, user_id, kind, body, app_version, execution, error_detail, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                    """, input.requestId(), owner, input.kind(), body, input.appVersion(), input.execution(), error, Timestamp.from(now));
        } catch (DuplicateKeyException anotherMember) {
            throw new InquiryFailure(409, "REQUEST_CONFLICT");
        }
        return new Receipt(input.requestId(), now);
    }

    private void requireAllowed(UUID owner, Instant now) {
        var today = now.atZone(SEOUL).toLocalDate();
        jdbc.query("""
                SELECT max(created_at) AS latest, count(*) FILTER (WHERE created_at >= ?) AS today,
                    count(*) FILTER (WHERE status <> 'DONE') AS open
                FROM support_inquiries WHERE user_id = ?
                """, row -> {
            if (row.getInt("open") >= OPEN_LIMIT) throw new InquiryFailure(429, "INQUIRY_OPEN_LIMIT");
            if (row.getInt("today") >= DAILY_LIMIT) {
                throw new InquiryFailure(429, "INQUIRY_DAILY_LIMIT", seconds(now, today.plusDays(1).atStartOfDay(SEOUL).toInstant()));
            }
            var latest = row.getTimestamp("latest");
            if (latest != null && now.isBefore(latest.toInstant().plus(INTERVAL))) {
                throw new InquiryFailure(429, "INQUIRY_TOO_SOON", seconds(now, latest.toInstant().plus(INTERVAL)));
            }
        }, Timestamp.from(today.atStartOfDay(SEOUL).toInstant()), owner);
    }

    private static long seconds(Instant from, Instant until) {
        return Math.ceilDiv(Duration.between(from, until).toMillis(), 1000L);
    }

    @Transactional
    public long deleteExpired() {
        return jdbc.update("DELETE FROM support_inquiries WHERE status = 'DONE' AND completed_at <= ?",
                Timestamp.from(clock.instant().minus(RETENTION)));
    }

    private static String validate(Submission input) {
        require(input.requestId() != null && input.body() != null);
        require(input.kind() != null && Set.of("BUG", "FEATURE", "GENERAL").contains(input.kind()));
        String body = input.body().replace("\r\n", "\n").strip();
        require(!body.isEmpty() && body.length() <= BODY_LIMIT && printable(body));
        require(input.appVersion() == null || input.appVersion().matches("[0-9]{1,10}([.][0-9]{1,10}){2}") && input.appVersion().length() <= 32);
        require(input.execution() == null || Set.of("browser", "standalone").contains(input.execution()));
        var error = input.error();
        if (error == null) return body;
        require("BUG".equals(input.kind()) && error.occurredAt() != null);
        require(error.title() != null && !error.title().isBlank() && error.title().length() <= 200 && printable(error.title()));
        require(error.feature() == null || error.feature().length() <= 40 && printable(error.feature()));
        require(error.errorCode() == null || OperationalLog.token(error.errorCode()));
        require(error.event() == null || OperationalLog.token(error.event()));
        require(error.status() == null || error.status() >= 100 && error.status() <= 599);
        require(error.releaseId() == null || error.releaseId().matches("[a-f0-9]{24}"));
        for (String id : new String[]{error.requestId(), error.proxyRequestId(), error.diagnosticId()}) {
            require(id == null || OperationalLog.id(id));
        }
        return body;
    }

    /** PostgreSQL text cannot hold NUL or unpaired surrogates. */
    private static boolean printable(String value) {
        return value.codePoints().allMatch(point -> point == '\n' || point == '\t'
                || !Character.isISOControl(point) && Character.getType(point) != Character.SURROGATE);
    }

    private static void require(boolean valid) {
        if (!valid) throw new InquiryFailure(400, "INVALID_REQUEST");
    }
}
