
package com.overload.overload_server.guide;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.*;
import com.overload.overload_server.security.SessionReauthentication.SessionChanged;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.SecurityFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

@Tag("postgres")
@Testcontainers
class GuideStateIntegrationTests {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_guide_test").withPassword(UUID.randomUUID().toString())
            .withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements");

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String PATH = "/api/v1/guide-states";
    static final String TYPE = "application/json";
    static final String RESET = "/api/v1/account/workout-reset";
    static final List<String> GUIDES = List.of("home", "routine", "workout", "records");
    static final List<String> STATES = List.of("UNSEEN", "SKIPPED", "COMPLETED");
    static ConfigurableApplicationContext app;
    static JdbcTemplate jdbc;
    static String base;
    final List<Browser> clients = new ArrayList<>();

    @BeforeAll
    static void start() {
        assertThat(POSTGRES.getDatabaseName()).isEqualTo("overload_guide_test");
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        app = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class, SecurityFixtures.Login.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(), "--server.address=127.0.0.1", "--server.port=0",
                        "--OTP_HMAC_KEY=" + Base64.getEncoder().encodeToString(key), "--OTP_EMAIL_ENABLED=false",
                        "--GOOGLE_OIDC_ENABLED=false", "--GOOGLE_REAUTH_ENABLED=false", "--overload.workout.review.enabled=false",
                        "--overload.workout.expiry.enabled=false", "--spring.session.jdbc.cleanup-cron=-",
                        "--logging.level.root=WARN", "--spring.main.banner-mode=off");
        jdbc = app.getBean(JdbcTemplate.class);
        base = "http://127.0.0.1:" + ((WebServerApplicationContext) app).getWebServer().getPort();
        Flyway flyway = app.getBean(Flyway.class);
        flyway.validate();
        assertThat(flyway.info().applied()).hasSize(88);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        jdbc.execute("CREATE EXTENSION pg_stat_statements");
        log("empty", Map.of("migrations", 88, "validate", true, "repeat", 0));
    }

    @AfterAll
    static void stop() {
        if (app != null) app.close();
    }

    @BeforeEach
    void resetClock() {
        EmailOtpFixtures.CLOCK.reset();
        app.getBean(EmailOtpFixtures.FakeSender.class).reset();
        jdbc.update("DELETE FROM email_otp_rate_limits");
    }

    @AfterEach
    void close() {
        clients.forEach(b -> b.client.close());
        EmailOtpFixtures.CLOCK.reset();
    }

    static void log(String topic, Object data) {
        System.out.println("GUIDE_HTTP " + JSON.writeValueAsString(Map.of("topic", topic, "data", data)));
    }

    static String email() {
        return UUID.randomUUID() + "@example.test";
    }

    static UUID member() {
        return app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email()), null).id();
    }

    Browser browser() {
        Browser b = new Browser();
        clients.add(b);
        return b;
    }

    Browser device(UUID id) throws Exception {
        Browser b = browser();
        b.login(id);
        return b;
    }

    record Command(String guide, String state, String source) {
        String json(UUID owner) {
            return JSON.writeValueAsString(Map.of("guide", guide, "state", state, "source", source, "expectedUserId", owner));
        }
    }

    static final Command SKIP = new Command("home", "SKIPPED", "AUTO");
    static final Command FINISH = new Command("home", "COMPLETED", "AUTO");
    static final Command RECORD = new Command("records", "COMPLETED", "AUTO");
    static final Command MANUAL = new Command("home", "COMPLETED", "MANUAL");

    record Snapshot(Map<String, String> states, boolean claimed, String xmin) {}
    record Reply(int status, JsonNode body, String cache, long started, long elapsed) {}

    static Snapshot snapshot(UUID owner) {
        var rows = jdbc.query("SELECT *, xmin::text AS revision FROM user_guide_states WHERE user_id=?", (row, n) ->
                new Snapshot(Map.of("home", row.getString("home_state"), "routine", row.getString("routine_state"),
                        "workout", row.getString("workout_state"), "records", row.getString("records_state")),
                        row.getBoolean("replay_hint_claimed"), row.getString("revision")), owner);
        assertThat(rows.size()).isLessThanOrEqualTo(1);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static final class Browser {
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        private String csrf;
        private UUID owner;

        HttpRequest request(String method, String path, String body, String type, String token) {
            var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20));
            if (type != null) builder.header("Content-Type", type);
            if (token != null) builder.header("X-CSRF-TOKEN", token);
            return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body)).build();
        }

        Reply send(String method, String path, String body, String type, String token) throws Exception {
            var req = request(method, path, body, type, token);
            long start = System.nanoTime();
            var response = client.send(req, HttpResponse.BodyHandlers.ofString());
            long elapsed = System.nanoTime() - start;
            var cache = response.headers().firstValue("Cache-Control").orElse("");
            if (path.startsWith(PATH)) assertThat(cache).contains("no-store");
            return new Reply(response.statusCode(), response.body().isEmpty() ? null : JSON.readTree(response.body()),
                    cache, start, elapsed);
        }

        String token() throws Exception {
            return send("GET", "/api/v1/auth/csrf", null, null, null).body.get("token").asString();
        }

        void login(UUID id) throws Exception {
            assertThat(send("POST", "/__test__/login?userId=" + id, null, null, token()).status).isEqualTo(204);
            owner = id;
            csrf = token();
        }

        void otp(String email) throws Exception {
            String token = token();
            var issue = send("POST", "/api/v1/auth/email-otp/request",
                    JSON.writeValueAsString(EmailOtpFixtures.signupRequest(email)), TYPE, token);
            assertThat(issue.status).isEqualTo(202);
            UUID challenge = UUID.fromString(issue.body.get("challengeId").asString());
            var message = app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(challenge);
            String verify = JSON.writeValueAsString(Map.of("email", email, "challengeId", challenge,
                    "code", message.code(), "deviceId", UUID.randomUUID()));
            assertThat(send("POST", "/api/v1/auth/email-otp/verify", verify, TYPE, token).status).isEqualTo(204);
            csrf = token();
            owner = UUID.fromString(send("GET", "/api/v1/auth/session", null, null, null).body.get("userId").asString());
        }

        Reply get() throws Exception { return send("GET", PATH, null, null, null); }
        Reply patch(Command command) throws Exception { return send("PATCH", PATH, command.json(owner), TYPE, csrf); }
        Reply reset() throws Exception { return send("POST", RESET, "{\"expectedDataGeneration\":\"0\"}", TYPE, csrf); }
        Reply withdraw() throws Exception {
            String generation = jdbc.queryForObject("SELECT data_generation::text FROM users WHERE id=?", String.class, owner);
            String body = JSON.writeValueAsString(Map.of("expectedUserId", owner, "expectedDataGeneration", generation));
            return send("DELETE", "/api/v1/account", body, TYPE, csrf);
        }
    }

    static void success(Reply response, UUID user, Map<String, String> states, Boolean hint) {
        assertThat(response.status).isEqualTo(200);
        var expected = new HashMap<String, Object>();
        expected.put("userId", user);
        expected.put("states", states);
        if (hint != null) expected.put("showReplayHint", hint);
        assertThat(response.body).isEqualTo(JSON.valueToTree(expected));
    }

    static void denied(String scenario, Reply response, int status, String code) {
        assertThat(response.status).as(scenario).isEqualTo(status);
        assertThat(response.body).as(scenario).isEqualTo(JSON.valueToTree(Map.of("code", code)));
        log("rejected", Map.of("case", scenario, "reply", response));
    }

    static Map<String, String> initial() {
        return Map.of("home", "UNSEEN", "routine", "UNSEEN", "workout", "UNSEEN", "records", "UNSEEN");
    }

    @Test
    void allFortyEightTransitionsWithOtherGuidesPreserved() throws Exception {
        var user = member();
        var client = device(user);
        int cases = 0;
        for (String guide : GUIDES) {
            for (String from : STATES) {
                for (String request : List.of("SKIPPED", "COMPLETED")) {
                    for (String source : List.of("AUTO", "MANUAL")) {
                        var before = new HashMap<>(Map.of("home", "COMPLETED", "routine", "SKIPPED",
                                "workout", "COMPLETED", "records", "SKIPPED"));
                        before.put(guide, from);
                        jdbc.update("DELETE FROM user_guide_states WHERE user_id=?", user);
                        jdbc.update("INSERT INTO user_guide_states VALUES (?,?,?,?,?,false)", user, before.get("home"),
                                before.get("routine"), before.get("workout"), before.get("records"));
                        Snapshot start = snapshot(user);
                        var command = new Command(guide, request, source);
                        var reply = client.patch(command);
                        boolean auto = source.equals("AUTO");
                        var expected = new HashMap<>(before);
                        expected.put(guide, from.equals("COMPLETED") ? from : request);
                        success(reply, user, expected, auto);
                        Snapshot end = snapshot(user);
                        assertThat(end.states).isEqualTo(expected);
                        assertThat(end.claimed).isEqualTo(auto);
                        assertThat(start.xmin.equals(end.xmin)).isEqualTo(before.equals(expected) && !auto);
                        success(client.patch(command), user, expected, false);
                        assertThat(snapshot(user)).isEqualTo(end);
                        log("matrix", Map.of("start", start, "request", command, "reply", reply, "end", end));
                        cases++;
                    }
                }
            }
        }
        assertThat(cases).isEqualTo(48);
    }

    @Test
    void strictContractDoesNotCreateOrMutateRows() throws Exception {
        UUID user = member();
        Browser b = device(user);
        String valid = FINISH.json(user);
        for (boolean existing : List.of(false, true)) {
            if (existing) success(b.patch(MANUAL), user, snapshot(user).states, false);
            var start = snapshot(user);
            var invalid = new LinkedHashMap<String, String>();
            for (String field : List.of("expectedUserId", "guide", "state", "source")) {
                var node = JSON.readTree(valid).deepCopy();
                ((tools.jackson.databind.node.ObjectNode) node).remove(field);
                invalid.put("missing " + field, node.toString());
                String prefix = "{\"" + field + "\":";
                invalid.put("duplicate " + field, prefix + JSON.readTree(valid).get(field) + "," + valid.substring(1));
                for (String value : List.of("null", "\"\"", "0", "false", "{}", "[]", "\"unknown\"")) {
                    invalid.put(field + "=" + value, valid.replace("\"" + field + "\":" + JSON.readTree(valid).get(field),
                            "\"" + field + "\":" + value));
                }
            }
            invalid.put("extra", "{\"extra\":0," + valid.substring(1));
            invalid.put("upper", valid.replace("home", "HOME"));
            invalid.put("lower", valid.replace("AUTO", "auto"));
            invalid.put("state case", valid.replace("COMPLETED", "Completed"));
            invalid.put("reset", valid.replace("COMPLETED", "UNSEEN"));
            invalid.put("short UUID", valid.replace(user.toString(), "0-0-0-0-0"));
            invalid.put("wrong key", valid.replace("expectedUserId", "userId"));
            invalid.put("escaped duplicate", "{\"gu\\u0069de\":\"home\"," + valid.substring(1));
            for (String raw : List.of("", "{", "null", "[]", "0", "[" + valid + "]", valid + valid, valid + " ?")) {
                invalid.put("malformed " + invalid.size(), raw);
            }
            for (var entry : invalid.entrySet()) {
                denied(entry.getKey(), b.send("PATCH", PATH, entry.getValue(), TYPE, b.csrf), 400, "INVALID_REQUEST");
                assertThat(snapshot(user)).isEqualTo(start);
            }
            for (String type : Arrays.asList("text/plain", "application/problem+json", null)) {
                denied("type " + type, b.send("PATCH", PATH, valid, type, b.csrf), 415, "UNSUPPORTED_MEDIA_TYPE");
            }
            denied("GET body", b.send("GET", PATH, valid, TYPE, null), 400, "INVALID_REQUEST");
            denied("GET query", b.send("GET", PATH + "?userId=" + user, null, null, null), 400, "INVALID_REQUEST");
            denied("PATCH query", b.send("PATCH", PATH + "?x=1", valid, TYPE, b.csrf), 400, "INVALID_REQUEST");
            denied("no csrf", b.send("PATCH", PATH, valid, TYPE, null), 403, "CSRF_INVALID");
            denied("other csrf", b.send("PATCH", PATH, valid, TYPE, browser().token()), 403, "CSRF_INVALID");
            assertThat(snapshot(user)).isEqualTo(start);
            log("unchanged", Map.of("existing", existing, "invalidBodies", invalid.size(), "matched", true));
        }
    }

    @Test
    void authenticatedOwnerAndDeviceBoundaries() throws Exception {
        var a = member();
        var b = member();
        var guest = browser();
        denied("anonymous GET", guest.get(), 401, "AUTHENTICATION_REQUIRED");
        denied("anonymous PATCH", guest.send("PATCH", PATH, FINISH.json(a), TYPE, null), 401, "AUTHENTICATION_REQUIRED");
        for (UUID id : List.of(InternalTestAccount.ID, PublicDemoAccount.ID)) EmailOtpFixtures.insertMember(app, id);
        var demo = device(PublicDemoAccount.ID);
        denied("demo GET", demo.get(), 403, "ACCESS_DENIED");
        denied("demo PATCH", demo.patch(SKIP), 403, "ACCESS_DENIED");
        assertThat(snapshot(PublicDemoAccount.ID)).isNull();
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", b);
        for (var pair : Map.of("FREE", a, "PLUS", b, "developer", InternalTestAccount.ID).entrySet()) {
            var id = pair.getValue();
            var client = device(id);
            var tier = app.getBean(AccountTiers.class).forUser(id);
            assertThat(tier.name()).isEqualTo(id.equals(InternalTestAccount.ID) ? "TEST" : pair.getKey());
            var get = client.get();
            success(get, id, initial(), null);
            assertThat(snapshot(id)).isNull();
            var command = id.equals(b) ? RECORD : FINISH;
            var patch = client.patch(command);
            success(patch, id, snapshot(id).states, true);
            log("allowed", Map.of("tier", pair.getKey(), "get", get, "request", command, "patch", patch));
        }
        var client = device(a);
        var first = snapshot(a);
        var second = snapshot(b);
        success(client.get(), a, first.states, null);
        client.login(b);
        success(client.get(), b, second.states, null);
        denied("A to B", client.send("PATCH", PATH, FINISH.json(a), TYPE, client.csrf), 409, "GUIDE_OWNER_MISMATCH");
        assertThat(client.send("POST", "/api/v1/auth/logout", null, null, client.csrf).status).isEqualTo(204);
        denied("logout GET", client.get(), 401, "AUTHENTICATION_REQUIRED");
        denied("logout PATCH", client.patch(FINISH), 401, "AUTHENTICATION_REQUIRED");
        client.login(b);
        EmailOtpFixtures.CLOCK.advance(Duration.ofDays(91));
        denied("expired PATCH", client.patch(FINISH), 401, "AUTHENTICATION_REQUIRED");
        denied("expired GET", client.get(), 401, "AUTHENTICATION_REQUIRED");
        assertThat(snapshot(a)).isEqualTo(first);
        assertThat(snapshot(b)).isEqualTo(second);
        var service = app.getBean(GuideStateService.class);
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(SessionChanged.class);
        assertThatThrownBy(() -> service.patch(b, "revoked", GuideStateService.Guide.HOME,
                GuideStateService.State.COMPLETED, GuideStateService.Source.AUTO)).isInstanceOf(SessionChanged.class);
        assertThat(snapshot(b)).isEqualTo(second);
    }

    @Test
    void signupLoginLogoutResetWithdrawalAndFreshSignup() throws Exception {
        var email = email();
        var client = browser();
        client.otp(email);
        UUID original = client.owner;
        assertThat(snapshot(original)).isNull();
        success(client.get(), original, initial(), null);
        assertThat(snapshot(original)).isNull();
        var before = client.patch(MANUAL);
        success(before, original, snapshot(original).states, false);
        assertThat(snapshot(original).claimed).isFalse();
        var auto = client.patch(SKIP);
        Snapshot saved = snapshot(original);
        success(auto, original, saved.states, true);
        assertThat(saved.states.get("home")).isEqualTo("COMPLETED");
        assertThat(saved.claimed).isTrue();
        var other = device(original);
        success(other.get(), original, saved.states, null);
        assertThat(other.send("POST", "/api/v1/auth/logout", null, null, other.csrf).status).isEqualTo(204);
        other.login(original);
        success(other.get(), original, saved.states, null);
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", original);
        success(client.get(), original, saved.states, null);
        jdbc.update("DELETE FROM exercise_video_access WHERE user_id=?", original);
        var reset = client.reset();
        assertThat(reset.status).isEqualTo(200);
        assertThat(reset.body.get("dataGeneration").asString()).isEqualTo("1");
        assertThat(snapshot(original)).isEqualTo(saved);
        success(other.patch(SKIP), original, saved.states, false);
        assertThat(client.withdraw().status).isEqualTo(204);
        assertThat(snapshot(original)).isNull();
        denied("withdrawn GET", other.get(), 401, "AUTHENTICATION_REQUIRED");
        denied("withdrawn PATCH", other.patch(RECORD), 401, "AUTHENTICATION_REQUIRED");
        EmailOtpFixtures.CLOCK.advance(Duration.ofSeconds(61));
        client.otp(email);
        assertThat(client.owner).isNotEqualTo(original);
        success(client.get(), client.owner, initial(), null);
        assertThat(snapshot(client.owner)).isNull();
        log("lifecycle", Map.of("registrationRows", 0, "afterGetRows", 0, "manual", before, "auto", auto,
                "saved", saved, "reset", reset, "withdrawnRows", 0, "newOwner", client.get()));
    }

    // Hold inserts at PostgreSQL, after eligibility and session validation. Distinct waiting PIDs
    // prove that the HTTP requests are in independent transactions before releasing the gate.
    static List<Map<String, Object>> waitForBlocked(String sql, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            var rows = jdbc.queryForList("""
                    SELECT pid, wait_event, backend_xid::text AS xid, pg_blocking_pids(pid)::text AS blocked_by,
                           round(extract(epoch FROM (clock_timestamp()-query_start))*1000, 2) AS query_ms
                    FROM pg_stat_activity WHERE datname=current_database() AND state='active'
                    AND wait_event_type='Lock' AND query ILIKE ? AND cardinality(pg_blocking_pids(pid))>0
                    """, "%" + sql + "%");
            if (rows.size() == count) return rows;
            Thread.sleep(10);
        }
        throw new AssertionError("Missing concurrent PostgreSQL wait: " + sql + " x " + count);
    }

    static java.sql.Connection gate(String table) throws Exception {
        var connection = jdbc.getDataSource().getConnection();
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            statement.execute("LOCK TABLE " + table + " IN SHARE MODE");
            return connection;
        } catch (Exception failure) {
            connection.close();
            throw failure;
        }
    }

    record Action(Browser device, Command command) {}
    record Call(UUID user, Command request, Reply response) {}

    @Test
    void concurrentFirstInsertsSameAndDifferentGuidesAndUsers() throws Exception {
        UUID a = member(), b = member();
        var devices = List.of(device(a), device(a), device(a), device(a));
        Browser other = device(b);
        var cases = new LinkedHashMap<String, List<Command>>();
        cases.put("A", List.of(SKIP, SKIP));
        cases.put("B", List.of(FINISH, SKIP));
        cases.put("C", List.of(SKIP, FINISH));
        cases.put("D", List.of(FINISH, new Command("records", "SKIPPED", "MANUAL")));
        cases.put("E", List.of(SKIP, RECORD, new Command("routine", "SKIPPED", "AUTO"),
                new Command("workout", "COMPLETED", "MANUAL")));
        cases.put("F", List.of(SKIP, RECORD));
        cases.put("G", List.of(MANUAL, SKIP));
        cases.put("H", List.of(FINISH, FINISH, SKIP, SKIP));
        cases.put("M", List.of(SKIP, RECORD));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int round = 1; round <= 5; round++) {
                for (var entry : cases.entrySet()) {
                    String id = entry.getKey();
                    jdbc.update("DELETE FROM user_guide_states WHERE user_id IN (?,?)", a, b);
                    if (id.equals("C")) {
                        jdbc.update("INSERT INTO user_guide_states(user_id,home_state) VALUES (?,'SKIPPED')", a);
                    }
                    var actions = new ArrayList<Action>();
                    for (var c : entry.getValue()) {
                        int i = actions.size();
                        actions.add(new Action(id.equals("M") && i == 1 ? other : devices.get(i), c));
                    }
                    if (round % 2 == 0) Collections.reverse(actions);
                    var users = actions.stream().map(x -> x.device.owner).distinct().toList();
                    var start = users.stream().map(GuideStateIntegrationTests::snapshot).toList();
                    List<Future<Call>> futures = new ArrayList<>();
                    List<Map<String, Object>> waits;
                    try (var lock = gate("user_guide_states")) {
                        for (var action : actions) {
                            futures.add(pool.submit(() -> new Call(action.device.owner, action.command,
                                    action.device.patch(action.command))));
                        }
                        waits = waitForBlocked("INSERT INTO user_guide_states", actions.size());
                        lock.commit();
                    }
                    List<Call> calls = new ArrayList<>();
                    for (var result : futures) calls.add(result.get(20, TimeUnit.SECONDS));
                    var end = users.stream().map(GuideStateIntegrationTests::snapshot).toList();
                    for (int index = 0; index < users.size(); index++) {
                        var user = users.get(index);
                        var work = calls.stream().filter(c -> c.user.equals(user)).toList();
                        var before = start.get(index);
                        assertThat(serializable(work, before == null ? initial() : before.states, false, end.get(index)))
                                .as("Each response must match a possible locked order for %s", id).isTrue();
                        assertThat(work.stream().filter(c -> c.response.body.get("showReplayHint").asBoolean()).count()).isOne();
                    }
                    log("race", Map.of("id", id, "round", round, "users", users, "start", start, "calls", calls,
                            "waits", waits, "end", end, "unique", true, "serial", true));
                }
            }
        }
    }

    // Independent oracle: require a single ordering that explains all four fields, every hint and the final row.
    static boolean serializable(List<Call> work, Map<String, String> current, boolean claimed, Snapshot end) {
        if (work.isEmpty()) return current.equals(end.states) && claimed == end.claimed;
        for (int i = 0; i < work.size(); i++) {
            var remaining = new ArrayList<>(work);
            var call = remaining.remove(i);
            var c = call.request;
            var next = new HashMap<>(current);
            next.compute(c.guide, (k, old) -> old.equals("COMPLETED") ? old : c.state);
            boolean hint = !claimed && c.source.equals("AUTO");
            var expected = JSON.valueToTree(Map.of("userId", call.user, "states", next, "showReplayHint", hint));
            if (call.response.status == 200 && expected.equals(call.response.body)
                    && serializable(remaining, next, claimed || hint, end)) return true;
        }
        return false;
    }

    @Test
    void withdrawalAndResetInBothOrders() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String id : List.of("J", "K", "L")) {
                for (boolean patchFirst : List.of(false, true)) {
                    for (int round = 1; round <= 2; round++) {
                        jdbc.update("DELETE FROM email_otp_rate_limits");
                        var admin = browser();
                        admin.otp(email());
                        UUID owner = admin.owner;
                        var writer = device(owner);
                        if (!id.equals("J")) assertThat(writer.patch(MANUAL).status).isEqualTo(200);
                        var start = snapshot(owner);
                        boolean reset = id.equals("L");
                        Callable<Reply> lifecycle = reset ? admin::reset : admin::withdraw;
                        Callable<Reply> patch = () -> writer.patch(RECORD);
                        Future<Reply> first, second;
                        List<Map<String, Object>> observed = new ArrayList<>();
                        try (var lock = gate(patchFirst ? "user_guide_states" : "user_workout_settings")) {
                            first = pool.submit(patchFirst ? patch : lifecycle);
                            observed.addAll(waitForBlocked(patchFirst ? "INSERT INTO user_guide_states" : "delete_owner_workout", 1));
                            second = pool.submit(patchFirst ? lifecycle : patch);
                            observed.addAll(waitForBlocked(patchFirst ? "SELECT data_generation FROM users" : "FOR KEY SHARE", 1));
                            lock.commit();
                        }
                        var result = (patchFirst ? first : second).get(20, TimeUnit.SECONDS);
                        var change = (patchFirst ? second : first).get(20, TimeUnit.SECONDS);
                        var end = snapshot(owner);
                        if (reset || patchFirst) {
                            var expected = new HashMap<>(start == null ? initial() : start.states);
                            expected.put("records", "COMPLETED");
                            success(result, owner, expected, true);
                        } else {
                            denied(id + " withdrawn", result, 401, "AUTHENTICATION_REQUIRED");
                        }
                        if (reset) {
                            assertThat(change.status).isEqualTo(200);
                            assertThat(change.body.get("dataGeneration").asString()).isEqualTo("1");
                            assertThat(end.claimed).isTrue();
                            success(writer.get(), owner, end.states, null);
                            success(result, owner, end.states, true);
                        } else {
                            assertThat(change.status).isEqualTo(204);
                            assertThat(end).isNull();
                            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Integer.class, owner)).isZero();
                        }
                        log("lifecycleRace", new Lifecycle(id, round, patchFirst, start, RECORD, result, change, observed, end));
                    }
                }
            }
        }
    }

    record Lifecycle(String id, int round, boolean patchFirst, Snapshot start, Command request, Reply patch,
                     Reply lifecycle, List<Map<String, Object>> waits, Snapshot end) {}

    @Test
    void rollbackAndLostResponse() throws Exception {
        var user = member();
        var b = device(user);
        for (boolean existing : List.of(false, true)) {
            jdbc.update("DELETE FROM user_guide_states WHERE user_id=?", user);
            if (existing) b.patch(MANUAL);
            var start = snapshot(user);
            jdbc.execute("""
                    CREATE FUNCTION reject_guide() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RAISE EXCEPTION 'synthetic rollback'; END $$;
                    CREATE CONSTRAINT TRIGGER reject_guide AFTER UPDATE ON user_guide_states
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_guide()
                    """);
            Reply failure;
            try {
                failure = b.patch(RECORD);
                denied("I commit", failure, 500, "INTERNAL_ERROR");
                assertThat(snapshot(user)).isEqualTo(start);
            } finally {
                jdbc.execute("DROP TRIGGER reject_guide ON user_guide_states; DROP FUNCTION reject_guide()");
            }
            var retry = b.patch(RECORD);
            var end = snapshot(user);
            success(retry, user, end.states, true);
            log("rollback", new Rollback(start, RECORD, failure, retry, end));

            jdbc.update("DELETE FROM user_guide_states WHERE user_id=?", user);
            if (existing) b.patch(MANUAL);
            var before = snapshot(user);
            var request = b.request("PATCH", PATH, RECORD.json(user), TYPE, b.csrf);
            // Fail in the HTTP client after the server has committed, before consuming any response body.
            var accepted = new CompletableFuture<Integer>();
            assertThatThrownBy(() -> b.client.send(request, info -> {
                accepted.complete(info.statusCode());
                throw new IllegalStateException("synthetic response loss");
            })).isInstanceOfAny(IOException.class, IllegalStateException.class);
            assertThat(accepted.get(5, TimeUnit.SECONDS)).isEqualTo(200);
            var committed = snapshot(user);
            assertThat(committed.claimed).isTrue();
            assertThat(committed.states.get("records")).isEqualTo("COMPLETED");
            var replay = b.patch(RECORD);
            success(replay, user, committed.states, false);
            assertThat(snapshot(user)).isEqualTo(committed);
            log("lost", new Lost(before, RECORD, 200, committed, replay, snapshot(user)));
        }
    }

    record Rollback(Snapshot start, Command request, Reply failure, Reply retry, Snapshot end) {}
    record Lost(Snapshot start, Command request, int headers, Snapshot committed, Reply replay, Snapshot end) {}

    static long[] counts() {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(calls),0), coalesce(sum(calls) FILTER (WHERE query ILIKE '%user_guide_states%'),0),
                    coalesce(sum(calls) FILTER (WHERE query ILIKE 'UPDATE user_guide_states%'),0)
                FROM pg_stat_statements WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database())
                    AND query NOT ILIKE '%pg_stat_statements%'
                """, (r, i) -> new long[]{r.getLong(1), r.getLong(2), r.getLong(3)});
    }

    @Test
    void requestTimingAndStatementDeltas() throws Exception {
        UUID a = member(), b = member();
        Browser first = device(a), second = device(a), other = device(b);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int sample = 0; sample <= 20; sample++) {
                for (var name : List.of("getEmpty", "insert", "getExisting", "promote", "duplicate", "same", "different")) {
                    if (name.equals("getEmpty") || name.equals("same") || name.equals("different")) {
                        jdbc.update("DELETE FROM user_guide_states WHERE user_id IN (?,?)", a, b);
                    }
                    List<Reply> replies;
                    long[] before = counts();
                    if (name.equals("same") || name.equals("different")) {
                        var partner = name.equals("same") ? second : other;
                        var barrier = new CyclicBarrier(2);
                        var x = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return first.patch(FINISH); });
                        var y = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return partner.patch(RECORD); });
                        replies = List.of(x.get(), y.get());
                    } else {
                        replies = List.of(name.startsWith("get") ? first.get() : first.patch(name.equals("insert") ? SKIP : FINISH));
                    }
                    long[] after = counts();
                    assertThat(replies).allMatch(r -> r.status == 200);
                    int updates = switch (name) {
                        case "insert", "promote" -> 1;
                        case "same", "different" -> 2;
                        default -> 0;
                    };
                    assertThat(after[2] - before[2]).as(name).isEqualTo(updates);
                    if (sample > 0) log("timing", Map.of("scenario", name, "sample", sample,
                            "calls", after[0] - before[0], "guideSql", after[1] - before[1], "updates", updates,
                            "nanos", replies.stream().map(Reply::elapsed).toList(),
                            "starts", replies.stream().map(Reply::started).toList()));
                }
            }
        }
    }

    @Test
    void independentUserCanWriteWhileAnotherGuideRowIsLocked() throws Exception {
        UUID a = member(), b = member();
        var one = device(a);
        var two = device(b);
        one.patch(SKIP);
        two.patch(SKIP);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
             var lock = jdbc.getDataSource().getConnection();
             var stmt = lock.prepareStatement("SELECT user_id FROM user_guide_states WHERE user_id=? FOR UPDATE")) {
            lock.setAutoCommit(false);
            stmt.setObject(1, a);
            try (var result = stmt.executeQuery()) {
                assertThat(result.next()).isTrue();
            }
            var waiting = pool.submit(() -> one.patch(FINISH));
            var blocked = waitForBlocked("FROM user_guide_states WHERE user_id", 1);
            var independent = two.patch(FINISH);
            assertThat(independent.status).isEqualTo(200);
            assertThat(waiting.isDone()).isFalse();
            // A shared key lock permits non-key user changes. Withdrawal/reset use explicit FOR UPDATE.
            try (var probe = jdbc.getDataSource().getConnection(); var sql = probe.createStatement()) {
                probe.setAutoCommit(false);
                sql.execute("SELECT id FROM users WHERE id='" + a + "' FOR NO KEY UPDATE NOWAIT");
                probe.rollback();
            }
            lock.commit();
            var delayed = waiting.get(20, TimeUnit.SECONDS);
            assertThat(delayed.status).isEqualTo(200);
            log("locks", Map.of("blocked", blocked, "independent", independent, "delayed", delayed));
        }
    }

}
