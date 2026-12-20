package com.overload.overload_server.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLHandshakeException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ObservabilityTests {
    private static final String ORIGIN = "http://127.0.0.1:4175";
    private static final String REQUEST = """
            {"events":[{"schemaVersion":1,"diagnosticId":"18b7cd82-fbce-475d-8f72-8a2c9b545300",
              "occurredAt":"2026-12-13T00:00:00.000Z","buildVersion":"0.9.1","execution":"browser",
              "event":"client.response.invalid","component":"workout","errorCode":"DTO","status":200}]}
            """;

    @Test
    void intakeIsBoundedRejectsOtherOriginsAndFieldsAndDeduplicates() throws Exception {
        var registry = new SimpleMeterRegistry();
        var receiver = new ClientDiagnostics(true, Set.of(ORIGIN),
                Clock.fixed(Instant.parse("2026-12-13T00:00:01Z"), ZoneOffset.UTC), registry);
        var logs = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger("overload.diagnostics");
        logs.start(); logger.addAppender(logs);
        try {
            assertThat(send(receiver, ORIGIN, REQUEST, null).getStatus()).isEqualTo(204);
            assertThat(send(receiver, ORIGIN, REQUEST, null).getStatus()).isEqualTo(204);
            assertThat(send(receiver, "http://untrusted.invalid", REQUEST, null).getStatus()).isEqualTo(403);
            assertThat(send(receiver, ORIGIN, REQUEST.replace("\"status\":200", "\"message\":\"fake-secret\\nforgery\""), null).getStatus()).isEqualTo(400);
            assertThat(send(receiver, ORIGIN, REQUEST.replace("\"status\":200", "\"status\":200,\"status\":201"), null).getStatus()).isEqualTo(400);
            assertThat(send(receiver, ORIGIN, REQUEST, "synthetic").getStatus()).isEqualTo(403);
            assertThat(send(receiver, ORIGIN, "x".repeat(8193), null).getStatus()).isEqualTo(413);
            for (int index = 0; index < 26; index++) send(receiver, ORIGIN, REQUEST, null);
            assertThat(send(receiver, ORIGIN, REQUEST, null).getStatus()).isEqualTo(429);
            assertThat(logs.list).hasSize(1);
            assertThat(registry.get("overload.client.diagnostic.events").tag("outcome", "accepted").counter().count()).isEqualTo(1);
            assertThat(registry.get("overload.client.diagnostic.events").tag("outcome", "duplicate").counter().count()).isPositive();
            assertThat(registry.get("overload.client.diagnostic.requests").tag("outcome", "rate_limited").counter().count()).isPositive();
            String line = new OperationalJson().format(logs.list.getFirst());
            var row = new ObjectMapper().readTree(line);
            assertThat(row.path("event").asString()).isEqualTo("client.response.invalid");
            assertThat(row.path("level").asString()).isEqualTo("INFO");
            assertThat(row.path("clientStatus").asInt()).isEqualTo(200);
            assertThat(row.path("timestamp").asString()).endsWith("Z");
            assertThat(line).doesNotContain("fake-secret", ORIGIN, "Cookie");
        } finally { logger.detachAppender(logs); }
    }

    @Test
    void nestedFailureRetainsClassificationAndNeverSerializesMessages() {
        var logs = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger("overload.operations");
        logs.start(); logger.addAppender(logs);
        try {
            var error = new IllegalStateException("synthetic@email.test\npassword=test", new SQLException("SELECT secret", "40P01"));
            OperationalLog.failure("workout", "workout.snapshot.failed", "WRITE_FAILED", error);
            String line = new OperationalJson().format(logs.list.getFirst());
            assertThat(line).contains("\"sqlState\":\"40P01\"", "DB_DEADLOCK", "IllegalStateException", "SQLException");
            assertThat(line).doesNotContain("synthetic@email.test", "password=test", "SELECT secret");
        } finally { logger.detachAppender(logs); }
    }

    @Test
    void tlsHandshakeFailureRetainsTheRequestIdWithoutExceptionText() {
        var logger = (Logger) LoggerFactory.getLogger("overload.operations");
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        String requestId = "18b7cd82-fbce-475d-8f72-8a2c9b545300";
        try (var request = MDC.putCloseable("requestId", requestId)) {
            var failure = new java.io.IOException(new SSLHandshakeException("synthetic-certificate-detail"));
            OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_IO", failure);
            String line = new OperationalJson().format(logs.list.getFirst());
            assertThat(line).contains(requestId, "TLS_HANDSHAKE", "SSLHandshakeException")
                    .doesNotContain("synthetic-certificate-detail");
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void frameworkLogAdmitsTheRequestIdAndFiltersSensitiveFields() {
        var logger = (Logger) LoggerFactory.getLogger("overload.operations");
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        String requestId = "18b7cd82-fbce-475d-8f72-8a2c9b545300";
        try (var request = MDC.putCloseable("requestId", requestId);
             var unauthorized = MDC.putCloseable("token", "synthetic-oauth-token")) {
            logger.atWarn().addKeyValue("unknown", "synthetic-forbidden-key")
                    .setCause(new IllegalStateException("synthetic-exception-message"))
                    .log("synthetic@email.invalid otp=123456 SESSION=synthetic query=synthetic body=synthetic");
            var body = new OperationalJson().format(logs.list.getFirst());
            assertThat(body).contains(requestId, "framework.warning", "IllegalStateException")
                    .doesNotContain("synthetic", "123456", "SESSION", "unknown");
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void failingJobRecordsOneSafeCauseAndLaterRecoveryWithoutLoggingIdleRuns() {
        var registry = new SimpleMeterRegistry();
        var jobs = new JobObservability(registry);
        String job = "training-review";
        var logs = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger("overload.operations");
        logs.start(); logger.addAppender(logs);
        try {
            for (int index = 0; index < 2; index++) {
                jobs.run(job, () -> {
                    JobObservability.rollback(job, new IllegalStateException("synthetic-password"));
                    return 0;
                });
            }
            jobs.run(job, () -> 0);
            jobs.run(job, () -> 0);
            assertThat(registry.get("overload.job.execution").tags("job", job, "outcome", "failure").timer().count()).isEqualTo(2);
            assertThat(registry.get("overload.job.execution").tags("job", job, "outcome", "success").timer().count()).isEqualTo(2);
            assertThat(registry.get("overload.job.rollbacks").tag("job", job).counter().count()).isEqualTo(2);
            assertThat(registry.get("overload.job.recoveries").tag("job", job).counter().count()).isEqualTo(1);
            assertThat(registry.get("overload.job.consecutive.failures").tag("job", job).gauge().value()).isZero();
            assertThat(logs.list).hasSize(2);
            var formatter = new OperationalJson();
            assertThat(formatter.format(logs.list.getFirst())).contains("job.execution.failed", "\"rollback\":1")
                    .doesNotContain("synthetic-password");
            assertThat(formatter.format(logs.list.getLast())).contains("job.execution.recovered", "\"consecutiveFailures\":2");
        } finally { logger.detachAppender(logs); }
    }

    private static MockHttpServletResponse send(ClientDiagnostics receiver, String origin, String body, String cookie) throws Exception {
        var request = new MockHttpServletRequest("POST", ClientDiagnostics.PATH);
        var response = new MockHttpServletResponse();
        request.setContentType("application/json");
        request.addHeader("Origin", origin);
        request.addHeader("Sec-Fetch-Site", "same-origin");
        if (cookie != null) request.addHeader("Cookie", cookie);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        receiver.receive(request, response);
        assertThat(request.getSession(false)).isNull();
        assertThat(response.getHeader("Set-Cookie")).isNull();
        return response;
    }
}
