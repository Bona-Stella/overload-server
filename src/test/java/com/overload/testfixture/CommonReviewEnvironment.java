package com.overload.testfixture;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.auth.email.DeveloperReviewLoginFixture;
import com.overload.overload_server.auth.email.EmailOtpService;
import com.overload.overload_server.workoutsession.BaselineDeveloperReview;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.flywaydb.core.Flyway;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Started only by the review launcher on the test classpath. */
public final class CommonReviewEnvironment {
    static final String PROFILE = "common-review";
    static final String DATABASE = "overload_common_review";
    static final String USER = "overload_review";
    static final String EMAIL = "overload-review@example.invalid";
    private static final String HOST = "127.0.0.1";
    private static final String EXERCISE_DEMO_SCHEMA = "55";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static void main(String[] args) throws Exception {
        require(args.length == 1, "Review state directory required");
        var overlay = CommonReviewEnvironment.class.getClassLoader().getResource("application-local.yaml");
        require(overlay != null && overlay.toString().contains("/build/resources/test/"), "Test resource overlay required");
        require(System.getenv().keySet().stream().noneMatch(key ->
                key.matches("(?i)^(SPRING_|OTP_|RESEND_|GOOGLE_|AUTH_|OVERLOAD_|ROUTINE_SHARE_).*")), "Clean test environment required");
        try (var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var config = JSON.readTree(Objects.requireNonNull(input.readLine(), "Review launcher input required"));
            var run = UUID.fromString(config.get("runId").asString());
            var instance = UUID.fromString(config.path("backendInstanceId").asText(UUID.randomUUID().toString()));
            var pid = ProcessHandle.current().pid();
            var date = LocalDate.parse(config.get("date").asString());
            var scenarios = CommonReviewScenarios.select(config.get("scenarios").asString());
            var exerciseDemo = exerciseDemoProperties(config.path("exerciseDemo"));
            var developerOtp = config.path("developerOtp");
            var developerBaseline = !developerOtp.isMissingNode();
            var email = developerBaseline ? InternalTestAccount.EMAIL : EMAIL;
            var liveEmail = config.path("liveEmail");
            var liveEmailEnabled = !liveEmail.isMissingNode();
            var resendKey = liveEmail.path("apiKey").asText();
            require(!liveEmailEnabled || developerBaseline && config.path("initialized").asBoolean(false)
                    && resendKey.matches("re_[A-Za-z0-9_-]+"), "Dedicated common review email configuration required");
            require(!developerBaseline || developerOtp.asString().matches("[0-9]{6}")
                    && scenarios.isEmpty() && exerciseDemo.isEmpty(), "Invalid dedicated developer review configuration");
            var directory = Path.of(args[0]);
            var pending = CommonReviewScenarios.pending(directory, scenarios);
            int port = config.get("databasePort").asInt();
            int managementPort = config.path("managementPort").asInt(-1);
            String password = config.get("password").asString();
            String cluster = config.get("cluster").asString();
            String controlKey = config.get("key").asString();
            String routineShareHmacKey = config.path("routineShareHmacKey").asString();
            require(routineShareHmacKey.matches("[A-Za-z0-9+/]{43}="), "Dedicated review routine-file signing key required");
            require(port > 1024 && port <= 65535 && port != 5432 && port != 5433
                    && password.matches("[0-9a-f]{64}") && controlKey.matches("[0-9a-f]{64}") && cluster.matches("[0-9]+"),
                    "Dedicated review database configuration required");
            require(managementPort > 1024 && managementPort <= 65535 && managementPort != port
                    && config.path("managementKey").asText().matches("[0-9a-f]{64}"), "Private management listener required");
            require(!date.isAfter(LocalDate.now(CommonReviewScenarios.ZONE)), "Review date cannot be in the future");
            String url = "jdbc:postgresql://" + HOST + ":" + port + "/" + DATABASE + "?connectTimeout=3&sslmode=disable"
                    + "&options=-c%20log_min_error_statement=panic%20-c%20log_error_verbosity=terse%20-c%20log_parameter_max_length_on_error=0";
            var direct = new JdbcTemplate(new DriverManagerDataSource(url, USER, password));
            verifyDatabase(direct, cluster); // Before Spring/Flyway can write anything.
            if (!exerciseDemo.isEmpty()) {
                var version = direct.queryForObject("""
                        SELECT version FROM flyway_schema_history
                        WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1
                        """, String.class);
                require(EXERCISE_DEMO_SCHEMA.equals(version), "Exercise demo requires the existing V55 review schema");
            }
            byte[] otpKey = new byte[32];
            new SecureRandom().nextBytes(otpKey);
            var clock = new HomeReviewEnvironment.ReviewClock();
            if (!pending.isEmpty()) clock.at(date.minusDays(15), 9);
            var application = liveEmailEnabled ? new SpringApplicationBuilder(OverloadServerApplication.class)
                    : new SpringApplicationBuilder(OverloadServerApplication.class, BrowserOtpFixture.class);
            try (var app = application
                    .initializers(context -> {
                if (liveEmailEnabled) {
                    context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("commonReviewLiveEmail", Map.of(
                            "OTP_EMAIL_ENABLED", "true",
                            "OVERLOAD_RESEND_API_KEY", resendKey,
                            "OVERLOAD_RESEND_FROM_EMAIL", "auth@notify.comma.my")));
                }
                if (!exerciseDemo.isEmpty()) {
                    context.getEnvironment().getPropertySources()
                            .addFirst(new MapPropertySource("commonReviewExerciseDemo", exerciseDemo));
                }
                if (developerBaseline) {
                    DeveloperReviewLoginFixture.register((GenericApplicationContext) context, developerOtp.asString());
                    if (config.path("initialized").asBoolean()) {
                        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("commonReviewCalendar",
                                Map.of("overload.workout.review.enabled", "true")));
                    }
                }
                ((GenericApplicationContext) context).registerBean(HomeReviewEnvironment.ReviewClock.class,
                        () -> clock, definition -> definition.setPrimary(true));
                var identity = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                    var incoming = (HttpServletRequest) request;
                    var outgoing = (HttpServletResponse) response;
                    if (!"POST".equals(incoming.getMethod()) || incoming.getHeader("Origin") != null) {
                        outgoing.setStatus(403);
                        return;
                    }
                    identity(run, instance, pid, "http://" + HOST + ":" + request.getLocalPort()).forEach(outgoing::setHeader);
                    outgoing.setStatus(204);
                });
                identity.addUrlPatterns("/__v22_identity");
                identity.setOrder(Integer.MIN_VALUE);
                context.getBeanFactory().registerSingleton("commonReviewIdentity", identity);
            }).web(WebApplicationType.SERVLET).run(
                    "--spring.profiles.active=local,integration," + PROFILE,
                    "--spring.config.location=classpath:/application.yaml",
                    "--spring.datasource.url=" + url, "--spring.datasource.username=" + USER,
                    "--spring.datasource.password=" + password, "--server.address=" + HOST, "--server.port=0",
                    "--OVERLOAD_NOTICES_PREVIEW=true",
                    "--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(otpKey),
                    "--EMAIL_AES_KEY=" + config.path("emailAesKey").asString(),
                    "--EMAIL_SEARCH_HMAC_KEY=" + config.path("emailSearchKey").asString(),
                    "--OVERLOAD_APP_LATEST_VERSION=" + config.path("appLatestVersion").asText("0.1.0"),
                    "--OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION=" + config.path("appMinimumSupportedVersion").asText("0.1.0"),
                    "--overload.observability.environment=review",
                    "--overload.observability.instance-id=" + instance,
                    "--overload.observability.build-id=" + config.path("backendBuildId").asText(""),
                    "--overload.observability.build-version=" + config.path("backendBuildVersion").asText(""),
                    "--overload.observability.release-id=" + config.path("releaseId").asText(""),
                    "--overload.observability.log-directory=" + config.path("operationsDirectory").asText("logs/observability"),
                    "--overload.observability.proxy-key=" + config.path("observabilityProxyKey").asText(""),
                    "--overload.observability.management-key=" + config.path("managementKey").asText(""),
                    "--management.server.port=" + managementPort,
                    "--overload.diagnostics.enabled=" + config.path("diagnosticsEnabled").asBoolean(false),
                    "--overload.diagnostics.origins=" + config.path("diagnosticsOrigins").asText(""),
                    "--GOOGLE_OIDC_ENABLED=false", "--GOOGLE_REAUTH_ENABLED=false", "--spring.session.jdbc.cleanup-cron=-",
                    "--logging.level.root=WARN", "--spring.main.banner-mode=off", "--spring.main.log-startup-info=false")) {
                var jdbc = app.getBean(JdbcTemplate.class);
                require(app.getEnvironment().matchesProfiles(PROFILE), "Development review profile required");
                verifyDatabase(jdbc, cluster);
                var flyway = app.getBean(Flyway.class);
                flyway.validate();
                require(flyway.info().pending().length == 0 && flyway.info().current() != null, "Latest Flyway migrations required");
                var sender = liveEmailEnabled ? new EmailOtpFixtures.FakeSender() : app.getBean(EmailOtpFixtures.FakeSender.class);
                require(!liveEmailEnabled || app.getBean(com.overload.overload_server.auth.email.OtpEmailSender.class).ready(),
                        "Common review email sender is not ready");
                var origin = "http://" + HOST + ":" + ((WebServerApplicationContext) app).getWebServer().getPort();
                try {
                    if (developerBaseline) {
                        BaselineDeveloperReview.initialize(app, date, config.path("initialized").asBoolean(), clock::at);
                    } else {
                        CommonReviewScenarios.apply(jdbc, clock, app.getBean(EmailOtpService.class), sender,
                                (WebApplicationContext) app, directory, date, pending);
                    }
                } finally {
                    clock.live();
                    sender.messages.clear();
                }
                try (var control = new V22BrowserControl(sender, jdbc, identity(run, instance, pid, origin), email, controlKey)) {
                    System.out.println("COMMON_REVIEW_READY " + JSON.writeValueAsString(Map.of(
                            "runId", run, "instanceId", instance, "backendPid", pid, "backendOrigin", origin,
                            "managementOrigin", "http://" + HOST + ":" + managementPort,
                            "browserControlOrigin", control.origin(), "reviewEmail", email,
                            "migrations", flyway.info().applied().length, "schema", flyway.info().current().getVersion().getVersion())));
                    input.readLine(); // The owning launcher closes stdin to stop this process.
                }
            }
        }
    }

    private static Map<String, Object> exerciseDemoProperties(JsonNode config) {
        if (config.isMissingNode()) return Map.of();
        var key = config.path("rapidApiKey");
        require(key.isString() && key.asString().matches("[A-Za-z0-9_-]+"),
                "Invalid common review exercise demo configuration");
        return Map.of("overload.exercise-demo.enabled", true,
                "overload.exercise-demo.confirmed-free-plan", true,
                "overload.exercise-demo.rapidapi-key", key.asString(),
                "spring.flyway.target", EXERCISE_DEMO_SCHEMA);
    }

    private static Map<String, String> identity(UUID run, UUID instance, long pid, String origin) {
        return Map.of("X-V22-Run", run.toString(), "X-V22-Instance", instance.toString(),
                "X-V22-Pid", Long.toString(pid), "X-V22-Backend", origin, "Cache-Control", "no-store");
    }

    static void verifyDatabase(JdbcTemplate jdbc, String cluster) {
        require(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT current_database() = ? AND current_user = ?
                       AND (SELECT system_identifier::text FROM pg_control_system()) = ?
                """, Boolean.class, DATABASE, USER, cluster)),
                "Refused database: dedicated local review cluster required");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
