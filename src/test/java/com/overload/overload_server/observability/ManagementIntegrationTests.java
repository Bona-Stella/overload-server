package com.overload.overload_server.observability;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.testfixture.SecurityFixtures;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
@Testcontainers
@SpringBootTest(classes = OverloadServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.profiles.active=integration", "server.address=127.0.0.1",
                "management.server.port=0",
                "spring.datasource.hikari.maximum-pool-size=3", "spring.datasource.hikari.minimum-idle=0",
                "spring.datasource.hikari.connection-timeout=4000", "GOOGLE_OIDC_ENABLED=false",
                "GOOGLE_REAUTH_ENABLED=false", "OTP_EMAIL_ENABLED=false",
                "overload.workout.expiry.enabled=false", "overload.workout.review.enabled=false",
                // Leaves the readiness check as the only background reader, so waiting connections count its checks alone.
                "overload.recovery.settlement-delay-ms=3600000",
                "spring.session.jdbc.cleanup-cron=-", "overload.diagnostics.enabled=true",
                "overload.diagnostics.origins=http://fixture.invalid"
        })
@Import({ManagementIntegrationTests.Fixture.class, SecurityFixtures.class, SecurityFixtures.Login.class})
class ManagementIntegrationTests {
    private static final String KEY = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_management_isolated_test")
            .withUsername("overload_test").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("overload.observability.management-key", () -> KEY);
    }

    @Autowired WebServerApplicationContext application;
    @Autowired JdbcTemplate jdbc;
    @Autowired HikariDataSource pool;
    @Value("${local.management.port}") int managementPort;

    @Test
    void onlyAuthorizedManagementListenerExposesBoundedStandardAndProductMeters() throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            int product = application.getWebServer().getPort();
            assertThat(managementPort).isPositive().isNotEqualTo(product);
            String session = login(http, product);
            int sessions = sessionCount();
            var publicHealth = send(http, product, "GET", "/api/v1/health", null, false);
            assertThat(publicHealth.body()).isEqualTo("{\"status\":\"UP\"}");
            assertThat(publicHealth.headers().firstValue("X-Request-ID")).isPresent();
            for (String path : new String[]{"/actuator", "/actuator/", "/actuator/health", "/%61ctuator/health", "/_ops", "/_ops/metrics"}) {
                assertDenied(send(http, product, "GET", path, KEY, true), 404);
                assertDenied(send(http, product, "POST", path, null, false), 404);
            }
            assertDenied(authenticated(http, managementPort, "/actuator/health", session), 404);
            assertDenied(send(http, managementPort, "GET", "/actuator/health", "invalid", false), 404);
            assertDenied(send(http, managementPort, "GET", "/actuator/health", KEY, true), 404);
            assertDenied(send(http, managementPort, "POST", "/actuator/health", KEY, false), 405);
            for (String path : new String[]{"/actuator", "/actuator/env", "/actuator/configprops", "/actuator/heapdump",
                    "/actuator/threaddump", "/actuator/logfile", "/actuator/loggers", "/actuator/shutdown",
                    "/actuator/mappings", "/actuator/prometheus", "/actuator/health/db", "/actuator/health/liveness/",
                    "/actuator/health/liveness/db", "/actuator/health/liveness?view=brief", "/api/v1/health"}) {
                assertDenied(send(http, managementPort, "GET", path, KEY, false), 404);
            }
            assertThat(waitReadiness(http, 200)).isLessThan(Duration.ofSeconds(15));
            assertThat(ops(http, "/health/liveness").body()).isEqualTo("{\"status\":\"UP\"}");
            assertThat(jdbc.queryForObject("SELECT max(installed_rank) FROM flyway_schema_history WHERE success", Integer.class))
                    .isEqualTo(87);

            for (int i = 0; i < 12; i++) {
                var response = authenticated(http, product, "/api/v1/health/fixture/" + UUID.randomUUID(), session);
                assertThat(response.statusCode()).isEqualTo(200);
            }
            for (int i = 0; i < 3; i++) {
                var response = authenticated(http, product, "/api/v1/health/fixture/error", session);
                assertThat(response.statusCode()).isEqualTo(409);
            }
            var intake = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + product + ClientDiagnostics.PATH))
                    .header("Origin", "http://fixture.invalid").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
            assertThat(http.send(intake, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
            // The pause timer is registered after the first observed GC notification.
            System.gc();
            var names = ops(http, "/metrics");
            for (int attempt = 0; attempt < 20 && !names.body().contains("jvm.gc.pause"); attempt++) {
                Thread.sleep(50);
                names = ops(http, "/metrics");
            }
            assertThat(names.statusCode()).isEqualTo(200);
            assertThat(names.body()).contains("jvm.memory.used", "jvm.gc.pause", "jvm.threads.live", "jvm.classes.loaded",
                    "process.cpu.usage", "process.uptime", "system.cpu.usage", "hikaricp.connections.active",
                    "hikaricp.connections.idle", "hikaricp.connections.pending", "hikaricp.connections.max",
                    "hikaricp.connections.acquire", "hikaricp.connections.usage", "hikaricp.connections.creation",
                    "hikaricp.connections.timeout", "http.server.requests", "overload.client.diagnostic.requests",
                    "overload.job.execution", "overload.logs.format.discarded");
            var requests = ops(http, "/metrics/http.server.requests");
            assertThat(requests.body()).contains("/api/v1/health/fixture/{id}");
            var intakeMeter = ops(http, "/metrics/overload.client.diagnostic.requests?tag=outcome%3Arejected");
            assertThat(JSON.readTree(intakeMeter.body()).path("measurements").get(0).path("value").asDouble()).isEqualTo(1);
            var samples = ops(http, "/metrics/http.server.requests?tag=uri%3A%2Fapi%2Fv1%2Fhealth%2Ffixture%2F%7Bid%7D");
            assertThat(JSON.readTree(samples.body()).path("measurements").get(0).path("value").asLong()).isEqualTo(15);
            assertThat(samples.body()).contains("200", "409", "SUCCESS", "CLIENT_ERROR");
            assertThat(sessionCount()).isEqualTo(sessions);
        }
    }

    @Test
    void realDatabaseAndPoolFailureKeepManagementResponsiveAndReadinessRecovers() throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            waitReadiness(http, 200);
            try (var first = pool.getConnection(); var second = pool.getConnection(); var third = pool.getConnection()) {
                assertThat(first.isValid(1) && second.isValid(1) && third.isValid(1)).isTrue();
                var synchronous = CompletableFuture.supplyAsync(() -> new DataSourceHealthIndicator(pool).health());
                try {
                    Thread.sleep(350);
                    assertThat(synchronous.isDone()).isFalse();
                    assertThat(ops(http, "/health/liveness").statusCode()).isEqualTo(200);
                    waitReadiness(http, 503);
                } finally {
                    assertThat(synchronous.get(6, TimeUnit.SECONDS).getStatus().getCode()).isEqualTo("DOWN");
                }
                assertThat(pool.getHikariPoolMXBean().getThreadsAwaitingConnection()).isLessThanOrEqualTo(1);
            }
            waitReadiness(http, 200);

            var docker = DockerClientFactory.instance().client();
            String container = POSTGRES.getContainerId();
            docker.pauseContainerCmd(container).exec();
            try {
                waitReadiness(http, 503);
                assertThat(ops(http, "/health/liveness").body()).isEqualTo("{\"status\":\"UP\"}");
                var publicHealth = send(http, application.getWebServer().getPort(), "GET", "/api/v1/health", null, false);
                assertThat(publicHealth.body()).isEqualTo("{\"status\":\"UP\"}");
                assertThat(ops(http, "/health/readiness").statusCode()).isEqualTo(503);
            } finally {
                docker.unpauseContainerCmd(container).exec();
            }
            waitReadiness(http, 200);

            // Remove only temporary fixture visibility of Flyway in this isolated database.
            jdbc.execute("ALTER TABLE flyway_schema_history RENAME TO isolated_flyway_history");
            try {
                waitReadiness(http, 503);
            } finally {
                jdbc.execute("ALTER TABLE isolated_flyway_history RENAME TO flyway_schema_history");
            }
            waitReadiness(http, 200);
        }
    }

    private int sessionCount() {
        return jdbc.queryForObject("SELECT count(*) FROM spring_session", Integer.class);
    }

    private String login(HttpClient http, int port) throws Exception {
        com.overload.testfixture.EmailOtpFixtures.insertMember(application, SecurityFixtures.USER_ID);
        var csrf = send(http, port, "GET", "/api/v1/auth/csrf", null, false);
        var anonymous = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/__test__/login"))
                .header("Cookie", anonymous).header("X-CSRF-TOKEN", JSON.readTree(csrf.body()).path("token").asString())
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        var login = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(204);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static HttpResponse<String> authenticated(HttpClient http, int port, String path, String session) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", session).timeout(Duration.ofSeconds(3)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private Duration waitReadiness(HttpClient http, int status) throws Exception {
        long started = System.nanoTime();
        for (int attempt = 0; attempt < 75; attempt++) {
            var response = ops(http, "/health/readiness");
            if (response.statusCode() == status) {
                assertThat(JSON.readTree(response.body()).path("status").asString()).isEqualTo(status == 200 ? "UP" : "DOWN");
                return Duration.ofNanos(System.nanoTime() - started);
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Readiness did not reach " + status);
    }

    private HttpResponse<String> ops(HttpClient http, String path) throws Exception {
        long started = System.nanoTime();
        var result = send(http, managementPort, "GET", "/actuator" + path, KEY, false);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(result.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(result.headers().firstValue("Set-Cookie")).isEmpty();
        return result;
    }

    private static void assertDenied(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).isEmpty();
        assertThat(response.headers().firstValue("Content-Type")).isEmpty();
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    private static HttpResponse<String> send(HttpClient http, int port, String method, String path, String key, boolean cookie) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(3));
        if (key != null) builder.header("X-Overload-Management-Key", key);
        if (cookie) builder.header("Cookie", "SESSION=synthetic");
        return http.send(builder.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    @RestController
    static class Fixture {
        @GetMapping("/api/v1/health/fixture/{id}")
        org.springframework.http.ResponseEntity<Void> sample(@PathVariable String id) {
            return org.springframework.http.ResponseEntity.status("error".equals(id) ? 409 : 200).build();
        }
    }
}
