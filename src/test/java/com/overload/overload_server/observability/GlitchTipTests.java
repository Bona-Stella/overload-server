package com.overload.overload_server.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import com.overload.overload_server.http.RequestIdConfiguration;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Sends to a local receiver. The HTTP cases use the real logback-spring.xml, Tomcat and RequestIdFilter without a DB. */
@ExtendWith(OutputCaptureExtension.class)
class GlitchTipTests {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "0123456789abcdef0123456789abcdef";
    private static final String[] PRIVATE = {"member@example.test", "secret-token", "203.0.113.7", "SESSION=", "nickname"};
    private record Received(String path, String headers, String body) {
        JsonNode event() { return JSON.readTree(body.split("\n")[2]); }
    }

    @TempDir static Path secrets;
    private final LinkedBlockingQueue<Received> received = new LinkedBlockingQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile int answer = 200;
    private HttpServer receiver;
    private ConfigurableApplicationContext app;

    @BeforeEach
    void startReceiver() throws Exception {
        receiver = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        receiver.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        receiver.createContext("/", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestURI().toString(), exchange.getRequestHeaders().entrySet().toString(), body));
            try {
                if (answer == 0) release.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(answer == 0 ? 200 : answer, -1);
            exchange.close();
        });
        receiver.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (app != null) app.close();
        receiver.stop(0);
    }

    /** Another test may have left an open context, and then the first start here would keep its logging without a DSN. */
    @BeforeAll
    static void releaseLogging() throws Exception { start("").close(); }

    @AfterAll
    static void restoreLoggingWithoutDsn() throws Exception { start("").close(); }

    @Test
    void startsWithoutOrWithAMalformedDsnAndNeverPrintsIt(CapturedOutput output) throws Exception {
        app = start("");
        assertThat(post("/fail").statusCode()).isEqualTo(500);
        app.close();
        assertThat(output.getAll()).doesNotContain("glitchtip.configuration.invalid");
        for (String malformed : new String[]{"not a dsn " + KEY, "https://" + KEY + "@glitchtip.test/", "ftp://" + KEY + "@glitchtip.test/1",
                "https://glitchtip.test/1?" + KEY}) {
            int before = output.getAll().split("glitchtip.configuration.invalid", -1).length;
            app = start(malformed);
            assertThat(post("/fail").statusCode()).isEqualTo(500);
            app.close();
            assertThat(output.getAll().split("glitchtip.configuration.invalid", -1)).hasSize(before + 1);
        }
        assertThat(output.getAll()).doesNotContain(KEY);
        assertThat(received).isEmpty();
    }

    @Test
    void unhandledFailureArrivesOnceWithTheIntendedShapeAndNoPrivateValue(CapturedOutput output) throws Exception {
        app = start(dsn());
        var response = post("/fail");
        assertThat(response.statusCode()).isEqualTo(500);
        var sent = received.poll(5, TimeUnit.SECONDS);
        assertThat(received.poll(700, TimeUnit.MILLISECONDS)).isNull(); // Tomcat's repeat and the 500 access record.

        assertThat(sent.path()).isEqualTo("/api/7/envelope/");
        assertThat(sent.headers()).contains("sentry_key=" + KEY);
        assertThat(sent.path() + sent.headers() + sent.body()).doesNotContain(PRIVATE)
                .doesNotContain(InetAddress.getLocalHost().getHostName(), "test-instance", "exception text");
        var event = sent.event();
        assertThat(event.propertyNames()).containsExactlyInAnyOrder("event_id", "timestamp", "platform", "level", "environment",
                "release", "transaction", "fingerprint", "tags", "exception", "extra");
        assertThat(event.path("level").asString()).isEqualTo("error");
        assertThat(event.path("environment").asString()).isEqualTo("glitchtip-test");
        assertThat(event.path("release").asString()).isEqualTo("test-release");
        assertThat(event.path("transaction").asString()).isEqualTo(FailingService.class.getName() + ".load");
        var exception = event.path("exception").path("values").path(0);
        assertThat(exception.path("type").asString()).isEqualTo("http.request.unhandled · UNHANDLED");
        assertThat(exception.path("value").asString()).isEqualTo("IllegalStateException");
        assertThat(event.path("tags").path("component").asString()).isEqualTo("http");
        assertThat(event.path("tags").path("errorCode").asString()).isEqualTo("UNHANDLED");
        assertThat(event.path("extra").path("requestId").asString())
                .isEqualTo(response.headers().firstValue("X-Request-ID").orElseThrow());
        assertThat(output.getAll()).doesNotContain(KEY);
    }

    @Test
    void everyServerFailureIsSentOnceAndOtherRecordsAreNot() throws Exception {
        app = start(dsn());
        assertThat(post("/ok").statusCode()).isEqualTo(200);
        assertThat(post("/conflict").statusCode()).isEqualTo(409);
        OperationalLog.event(Level.WARN, "auth", "auth-demo", "auth.demo.availability_changed", "CHANGED").log("not a failure");
        OperationalLog.event(LoggerFactory.getLogger("overload.diagnostics"), Level.ERROR, "client", "workout", "client.failed", "FAILED").log("app");
        assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();

        // Spring answers this 500 itself, so only the access record exists.
        assertThat(post("/unwritable").statusCode()).isEqualTo(500);
        var unwritable = received.poll(5, TimeUnit.SECONDS).event();
        assertThat(title(unwritable)).isEqualTo("http.request.terminated · 500");
        assertThat(unwritable.path("transaction").asString()).isEqualTo("/unwritable");

        // The provider failure and the notice that failed because of it belong to one request.
        assertThat(post("/mail").statusCode()).isEqualTo(503);
        var mail = received.poll(5, TimeUnit.SECONDS).event();
        assertThat(title(mail)).isEqualTo("auth.email.delivery_failed · PROVIDER_UNAVAILABLE");
        assertThat(mail.path("level").asString()).isEqualTo("warning");

        LoggerFactory.getLogger("org.example.Pool").error("member@example.test", new IllegalArgumentException("secret-token"));
        var framework = received.poll(5, TimeUnit.SECONDS);
        assertThat(title(framework.event())).isEqualTo("framework.warning · Pool");
        assertThat(framework.body()).doesNotContain(PRIVATE);

        // The scheduler logs a job failure again after the job has recorded it.
        var failure = new IllegalStateException("job");
        OperationalLog.failure("workout-expiry", "job.execution.failed", null, failure, Level.WARN);
        LoggerFactory.getLogger("org.springframework.scheduling.support.TaskUtils$LoggingErrorHandler").error("again", failure);
        assertThat(title(received.poll(5, TimeUnit.SECONDS).event())).isEqualTo("job.execution.failed · workout-expiry");
        assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void aSilentOrRefusingReceiverNeverDelaysRequestsOrShutdown(CapturedOutput output) throws Exception {
        for (int status : new int[]{0, 403, 500}) {
            answer = status;
            app = start(dsn());
            for (int index = 0; index < 20; index++) {
                long started = System.nanoTime();
                assertThat(post("/fail").statusCode()).isEqualTo(500);
                if (index > 0) assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            }
            assertThat(received.poll(5, TimeUnit.SECONDS)).isNotNull();
            app.close();
            received.clear();
        }
        assertThat(output.getAll()).doesNotContain("\"component\":\"glitchtip\"");

        answer = 0;
        var appender = appender(dsn());
        for (int index = 0; index < 5; index++) appender.log().error("synthetic");
        assertThat(received.poll(5, TimeUnit.SECONDS)).isNotNull();
        long started = System.nanoTime();
        appender.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_500));

        var unreachable = appender("http://" + KEY + "@127.0.0.1:1/7");
        long failed = GlitchTipAppender.FAILED.sum();
        unreachable.log().error("synthetic");
        for (int wait = 0; wait < 50 && GlitchTipAppender.FAILED.sum() == failed; wait++) Thread.sleep(100);
        assertThat(GlitchTipAppender.FAILED.sum()).isEqualTo(failed + 1);
        unreachable.stop();
    }

    @Test
    void repeatedFailuresAreLimitedPerCauseAndInTotal() throws Exception {
        var appender = appender(dsn());
        for (int index = 0; index < 200; index++) appender.log().error("same cause");
        appender.stop();
        // A minute may turn during the loop, which allows a second share.
        assertThat(received.size()).isBetween(GlitchTipAppender.PER_CAUSE, 2 * GlitchTipAppender.PER_CAUSE);

        received.clear();
        answer = 0; // Keeps the queue full, so that neither limit can depend on the receiver's speed.
        long dropped = GlitchTipAppender.DROPPED.sum();
        var many = appender(dsn());
        for (int index = 0; index < 500; index++) many.log().atError().addKeyValue("event", "synthetic.failure")
                .addKeyValue("component", "synthetic").addKeyValue("errorCode", "CODE_" + index).log();
        assertThat(GlitchTipAppender.DROPPED.sum() - dropped).isGreaterThanOrEqualTo(500 - 2 * GlitchTipAppender.PER_MINUTE);
        many.stop();
    }

    @Test
    void testErrorCommandTellsItsThreeResultsApart(@TempDir Path directory) throws Exception {
        var secret = directory.resolve("dsn");
        assertThat(command(secret, 2)).startsWith("NOT CONFIGURED");
        Files.writeString(secret, "malformed " + KEY);
        assertThat(command(secret, 2)).startsWith("NOT CONFIGURED").contains("malformed");

        Files.writeString(secret, dsn() + "\n");
        String sent = command(secret, 0);
        var event = received.poll(1, TimeUnit.SECONDS).event();
        assertThat(sent).startsWith("SENT").contains(event.path("event_id").asString());
        assertThat(title(event)).isEqualTo("glitchtip.test_error · TEST_ONLY");
        assertThat(event.path("exception").path("values").path(0).path("stacktrace").path("frames").path(0).path("function").asString())
                .isEqualTo("run");

        answer = 403;
        assertThat(command(secret, 1)).startsWith("FAILED").contains("403");
        Files.writeString(secret, "http://" + KEY + "@127.0.0.1:1/7");
        assertThat(command(secret, 1)).startsWith("FAILED").contains("ConnectException");
    }

    private static String command(Path secret, int expected) throws Exception {
        var out = new ByteArrayOutputStream();
        assertThat(GlitchTipTestError.run(Map.of(), secret, new PrintStream(out, true, StandardCharsets.UTF_8))).isEqualTo(expected);
        return assertThat(out.toString(StandardCharsets.UTF_8)).doesNotContain(KEY).actual();
    }

    private String dsn() { return "http://" + KEY + "@127.0.0.1:" + receiver.getAddress().getPort() + "/7"; }

    private static String title(JsonNode event) { return event.path("exception").path("values").path(0).path("type").asString(); }

    private record Attached(Logger log, GlitchTipAppender appender) {
        void stop() { log.detachAppender(appender); appender.stop(); }
    }

    private static Attached appender(String dsn) {
        var log = (Logger) LoggerFactory.getLogger("synthetic.GlitchTip");
        log.setAdditive(false);
        var appender = new GlitchTipAppender();
        appender.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
        appender.setDsn(dsn);
        appender.start();
        log.addAppender(appender);
        return new Attached(log, appender);
    }

    /** The DSN arrives as in production: a file in the imported secret directory. */
    private static ConfigurableApplicationContext start(String dsn) throws Exception {
        var secret = secrets.resolve(GlitchTipTestError.DSN);
        if (dsn.isEmpty()) Files.deleteIfExists(secret); else Files.writeString(secret, dsn + "\n");
        return new SpringApplication(ProbeApplication.class).run("--spring.profiles.active=glitchtip-test",
                "--server.port=0", "--server.address=127.0.0.1", "--management.endpoint.health.validate-group-membership=false", "--spring.config.import=configtree:" + secrets.toString().replace('\\', '/') + "/",
                "--overload.observability.environment=glitchtip-test", "--overload.observability.release-id=test-release",
                "--overload.observability.instance-id=test-instance");
    }

    private HttpResponse<String> post(String path) throws Exception {
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path + "?email=member@example.test"))
                    .header("Cookie", "SESSION=secret-token").header("Authorization", "Bearer secret-token")
                    .header("X-Forwarded-For", "203.0.113.7")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"nickname\":\"member@example.test\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration"})
    @Import({RequestIdConfiguration.class, GlitchTipConfiguration.class, Probe.class})
    static class ProbeApplication { }

    @RestController
    static class Probe {
        @PostMapping("/ok") Map<String, String> ok() { return Map.of(); }

        @PostMapping("/fail") void fail(HttpServletRequest request) {
            FailingService.load("exception text " + request.getQueryString() + " token=secret-token from 203.0.113.7");
        }

        @PostMapping("/unwritable") void unwritable() { throw new HttpMessageNotWritableException("member@example.test"); }

        /** Hibernate reports the constraint although the request is answered with 409. */
        @PostMapping("/conflict") ResponseEntity<Void> conflict() {
            LoggerFactory.getLogger("org.hibernate.orm.jdbc.error").error("duplicate key member@example.test");
            return ResponseEntity.status(409).build();
        }

        @PostMapping("/mail") ResponseEntity<Void> mail() {
            OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_UNAVAILABLE", null, Level.WARN);
            OperationalLog.failure("auth-email", "auth.email.contact_change_notice_failed", "NOTICE_UNAVAILABLE", null, Level.WARN);
            return ResponseEntity.status(503).build();
        }
    }
}

/** Top level, because a nested class name contains a $ and is not admitted as a code location. */
final class FailingService {
    private FailingService() { }

    static void load(String message) { throw new IllegalStateException(message); }
}
