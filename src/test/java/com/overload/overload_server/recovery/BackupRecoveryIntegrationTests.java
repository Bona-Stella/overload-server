package com.overload.overload_server.recovery;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.auth.email.EmailProtection;
import com.overload.overload_server.catalog.BaselineCatalogFixture;
import com.overload.overload_server.workoutsession.BaselineTrainingCommand;
import com.overload.testfixture.EmailOtpFixtures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.Network;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
class BackupRecoveryIntegrationTests {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HEALTH = "/api/v1/health";
    private static final String SESSION = "/api/v1/auth/session";
    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ROUTINES = "/api/v1/routines";
    private static final String SCHEDULE = "/api/v1/weekly-schedule";
    private static final String WORKOUTS = "/api/v1/workout-sessions";
    private static final String LOGIN = "/api/v1/auth/email-otp/";
    private static final String REAUTH = "/api/v1/auth/reauth/email/";
    private static final java.util.List<String> TRAINING = java.util.List.of("workout_calendar_control", "weekly_schedule_versions",
            "workout_sessions", "routines");
    private final String otpKey = Base64.getEncoder().encodeToString(randomBytes());
    private final String routineKey = Base64.getEncoder().encodeToString(randomBytes());
    @TempDir Path files;

    @Test void productionDemoAndEmailSessionsUseTheSameProtectedApiAndSeparateOwners() throws Exception {
        try (var network = Network.newNetwork();
             var guard = database(network, UUID.randomUUID().toString()).withNetworkAliases("overload-guard");
             var source = database(network, guard.getEnvMap().get("RECOVERY_LINK_PASSWORD"));
             var target = database(network, guard.getEnvMap().get("RECOVERY_LINK_PASSWORD"))) {
            guard.start(); source.start(); target.start();
            var archive = files.resolve("demo.ovpg");
            var key = Files.writeString(files.resolve("demo.key"), HexFormat.of().formatHex(randomBytes()));
            String backupId;
            try (var application = app(source)) { /* Apply the current schema before enrolling. */ }
            command(true, "init-control", guard);
            command(true, "enroll", guard, source.getContainerId());
            UUID ordinary;
            UUID ordinaryRoutine;
            try (var application = app(source)) {
                var jdbc = jdbc(source);
                BaselineCatalogFixture.load(jdbc);
                ordinary = addUser(application, "production-fixture@example.test");
                ordinaryRoutine = routine(jdbc, ordinary);
            }
            try (var production = app(source, "--spring.profiles.active=production", "--AUTH_TRUSTED_PROXY_IPS=127.0.0.1",
                    "--OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=true", "--OVERLOAD_PUBLIC_DEMO_DATABASE=overload_recovery_isolated",
                    "--OVERLOAD_LOG_DIRECTORY=build/ci-production-logs/demo");
                 var demo = new Browser(production); var ordinaryBrowser = new Browser(production)) {
                var demoBody = Map.<String, Object>of("email", PublicDemoAccount.EMAIL);
                assertThat(demo.trustedPost("/api/v1/auth/public-demo/login", demoBody).statusCode()).isEqualTo(503);
                runProductionDemoReset(source, 0);
                backupId = field(command(true, "backup", guard, source.getContainerId(), archive.toString(), key.toString()), "backup");
                var demoDb = jdbc(source);
                assertThat(demoDb.queryForObject("""
                        SELECT count(*) FROM public_demo_baseline WHERE user_id=?
                        AND baseline_date=(statement_timestamp() AT TIME ZONE 'Asia/Seoul')::date
                        """, Long.class, PublicDemoAccount.ID)).isOne();
                UUID demoRoutine = demoDb.queryForObject("""
                        SELECT id FROM routines WHERE user_id=? AND deleted_at IS NULL ORDER BY id LIMIT 1
                        """, UUID.class, PublicDemoAccount.ID);
                assertThat(demo.trustedPost("/api/v1/auth/public-demo/login", demoBody).statusCode()).isEqualTo(204);
                var session = JSON.readTree(demo.trusted("GET", SESSION, null, null).body());
                assertThat(session.get("userId").asString()).isEqualTo(PublicDemoAccount.ID.toString());
                assertThat(session.get("tier").asString()).isEqualTo("TEST");
                assertThat(session.get("publicDemo").asBoolean()).isTrue();
                assertThat(demo.trusted("GET", ROUTINES, null, null).body())
                        .contains(demoRoutine.toString()).doesNotContain(ordinaryRoutine.toString());
                var sender = production.getBean(EmailOtpFixtures.FakeSender.class);
                assertThat(ordinaryBrowser.trustedPost(LOGIN + "request", EmailOtpFixtures.signupRequest(InternalTestAccount.EMAIL)).statusCode()).isEqualTo(503);
                assertThat(sender.messages).isEmpty();
                var issued = ordinaryBrowser.trustedPost(LOGIN + "request", EmailOtpFixtures.signupRequest("production-fixture@example.test"));
                assertThat(issued.statusCode()).isEqualTo(202);
                var otp = sender.messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));
                assertThat(ordinaryBrowser.trustedPost(LOGIN + "verify", Map.of("email", otp.recipient(), "challengeId", otp.issuanceId(),
                        "code", otp.code(), "deviceId", UUID.randomUUID())).statusCode()).isEqualTo(204);
                assertThat(JSON.readTree(ordinaryBrowser.trusted("GET", SESSION, null, null).body()).get("userId").asString()).isEqualTo(ordinary.toString());
                assertThat(ordinaryBrowser.trusted("GET", ROUTINES, null, null).body())
                        .contains(ordinaryRoutine.toString()).doesNotContain(demoRoutine.toString());
                jdbc(source).update("UPDATE public_demo_baseline SET baseline_date=baseline_date-1 WHERE user_id=?", PublicDemoAccount.ID);
                var closed = demo.trusted("GET", SESSION, null, null);
                assertThat(closed.statusCode()).isEqualTo(401);
                assertThat(JSON.readTree(closed.body()).get("code").asString()).isEqualTo("PUBLIC_DEMO_UNAVAILABLE");
                // The ended login no longer blocks the anonymous requests needed to sign in again.
                assertThat(JSON.readTree(demo.trusted("GET", SESSION, null, null).body()).get("code").asString())
                        .isEqualTo("AUTHENTICATION_REQUIRED");
                assertThat(demo.trusted("GET", "/api/v1/auth/csrf", null, null).statusCode()).isEqualTo(200);
                assertThat(ordinaryBrowser.trusted("GET", SESSION, null, null).statusCode()).isEqualTo(200);
            }
            // The daily refresh replaces the backed-up demo generation, including its applied weekly schedule.
            var sourceDb = jdbc(source);
            var backedUp = generation(sourceDb, PublicDemoAccount.ID);
            assertThat(count(sourceDb, "workout_calendar_control", PublicDemoAccount.ID)).isOne();
            runProductionDemoReset(source, backedUp);
            assertThat(generation(sourceDb, PublicDemoAccount.ID)).isEqualTo(backedUp + 1);
            var job = field(command(true, "close", guard), "job");
            sourceDb.queryForList("SELECT recovery_settle()");
            command(true, "restore", guard, target.getContainerId(), job, backupId, archive.toString(), key.toString(), "-");
            command(true, "resume", guard, target.getContainerId(), job);
            var restored = jdbc(target);
            assertThat(restored.queryForObject("SELECT recovery_reset_generation FROM users WHERE id=?", Long.class, PublicDemoAccount.ID))
                    .isEqualTo(backedUp + 1);
            for (String table : TRAINING) assertThat(count(restored, table, PublicDemoAccount.ID)).as(table).isZero();
            assertThat(restored.queryForList("SELECT id FROM routines WHERE user_id=?", UUID.class, ordinary)).containsExactly(ordinaryRoutine);
        }
    }

    @Test void restoresOnlyVerifiedDataAndFencesOldCredentialsClientsAndFailedRestores() throws Exception {
        String linkPassword = UUID.randomUUID().toString();
        try (var network = Network.newNetwork();
             var guard = database(network, linkPassword).withNetworkAliases("overload-guard");
             var source = database(network, linkPassword);
             var first = database(network, linkPassword);
             var second = database(network, linkPassword)) {
            guard.start();
            source.start();
            first.start();
            second.start();
            var sourceJdbc = jdbc(source);
            try (var application = app(source); var browser = new Browser(application)) {
                assertThat(browser.get(HEALTH).statusCode()).isEqualTo(503);
            }
            String migrations = "SELECT version, checksum, success FROM flyway_schema_history ORDER BY installed_rank";
            var originalMigrations = sourceJdbc.queryForList(migrations);
            command(true, "init-control", guard);
            command(true, "enroll", guard, source.getContainerId());
            try (var production = app(source, "--spring.profiles.active=production",
                    "--AUTH_TRUSTED_PROXY_IPS=127.0.0.1", "--OVERLOAD_LOG_DIRECTORY=build/ci-production-logs/recovery");
                 var browser = new Browser(production)) {
                assertThat(browser.get(HEALTH).statusCode()).isEqualTo(403);
                var trusted = HttpRequest.newBuilder(URI.create(browser.base + HEALTH))
                        .header("X-Overload-Client-IP", "192.0.2.1").GET().build();
                assertThat(browser.client.send(trusted, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            }

            var archive = files.resolve("backup.ovpg");
            var key = Files.writeString(files.resolve("backup.key"), HexFormat.of().formatHex(randomBytes()));
            UUID withdrawn;
            UUID reset;
            UUID changed;
            UUID kept;
            UUID formerOperator;
            UUID suspendedAfterBackup;
            UUID demoRequest=UUID.randomUUID();
            UUID keptRoutine;
            UUID session;
            UUID savedEditor = UUID.randomUUID();
            UUID erasedSet = UUID.randomUUID();
            String revokedCookie;
            String backupId;
            String job;
            try (var application = app(source);
                 var withdrawing = new Browser(application); var resetting = new Browser(application);
                 var stale = new Browser(application); var revoked = new Browser(application); var pendingLogin = new Browser(application)) {
                var jdbc = jdbc(source);
                for (int i = 0; i < 3; i++) assertThat(stale.get(HEALTH).statusCode()).isEqualTo(200);
                var control = jdbc(guard);
                assertThat(control.queryForList("""
                        SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename='overload_recovery_link'
                        """)).isNotEmpty();
                // Every pooled connection that kept a control connection replaces it without refusing a request.
                for (int i = 0; i < 12; i++) assertThat(stale.get(HEALTH).statusCode()).isEqualTo(200);
                control.update("UPDATE recovery_guard.state SET open=false");
                assertThat(stale.get(HEALTH).statusCode()).isEqualTo(503);
                control.update("UPDATE recovery_guard.state SET open=true");
                assertThat(stale.get(HEALTH).statusCode()).isEqualTo(200);
                withdrawn = addUser(application, "withdrawn@example.test");
                reset = addUser(application, "reset@example.test");
                changed = addUser(application, "changed@example.test");
                kept = addUser(application, "kept@example.test");
                formerOperator=addUser(application,"former-operator@example.test");
                suspendedAfterBackup=addUser(application,"suspended-after-backup@example.test");
                jdbc.update("UPDATE users SET admin_role='SUPER_ADMIN' WHERE id=?",formerOperator);
                jdbc.update("INSERT INTO admin_demo_reset(request_id,actor_id,expected_generation,reason) VALUES (?,?,0,'OPERATIONS')",demoRequest,formerOperator);
                var exercise = com.overload.testfixture.CatalogFixtures.reviewedExercise(jdbc);
                var withdrawnRoutine = trainingRoutine(application, withdrawn, exercise);
                var resetRoutine = trainingRoutine(application, reset, exercise);
                keptRoutine = trainingRoutine(application, kept, exercise);
                session = UUID.randomUUID();
                jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com','work17')",
                        UUID.randomUUID(), changed);

                assertThat(withdrawing.login("withdrawn@example.test")).isEqualTo(204);
                assertThat(resetting.login("reset@example.test")).isEqualTo(204);
                assertThat(stale.login("changed@example.test")).isEqualTo(204);
                assertThat(revoked.login("kept@example.test")).isEqualTo(204);
                withdrawing.scheduleAndFinish(withdrawnRoutine);
                resetting.scheduleAndFinish(resetRoutine);
                for (UUID owner : java.util.List.of(withdrawn, reset)) {
                    for (String table : TRAINING) assertThat(count(jdbc, table, owner)).as(table).isOne();
                }
                var startedAt = EmailOtpFixtures.CLOCK.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
                var started = revoked.send("POST", WORKOUTS, Map.of(
                        "id", session, "dataGeneration", "0", "routineId", keptRoutine, "editorDeviceId", savedEditor,
                        "startedAt", startedAt.toString(), "workoutDate", java.time.LocalDate.ofInstant(startedAt, java.time.ZoneOffset.UTC).toString(),
                        "startedTimeZone", "UTC"), revoked.csrf(), true);
                assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
                assertThat(jdbc.update("""
                    INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,
                                               context_kind,approval_state_at_recording,load_type)
                    SELECT ?,session_id,id,1,55,8,now(),'TODAY_ONLY','TODAY_ONLY','STACK'
                      FROM session_exercises WHERE session_id=? AND kind='WEIGHT' LIMIT 1
                    """, erasedSet, session)).isEqualTo(1);
                jdbc.update("""
                    UPDATE workout_sessions SET applied_plan_snapshot=applied_plan_snapshot ||
                      '{"legacy":[{"heartRateBpm":{"min":100,"max":140},"cadence":{"min":60,"max":90}}]}'::jsonb
                    WHERE id=?
                    """, session);
                jdbc.queryForList("SELECT clear_goal_heart_rate()");
                assertThat(jdbc.queryForObject("""
                    SELECT applied_plan_snapshot->'legacy'->0
                         = '{"cadence":{"min":60,"max":90}}'::jsonb FROM workout_sessions WHERE id=?
                    """, Boolean.class, session)).isTrue();
                jdbc.update("UPDATE workout_sessions SET applied_plan_snapshot=applied_plan_snapshot-'legacy' WHERE id=?", session);
                jdbc.update("""
                    INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,status,started_at,workout_date,
                      started_time_zone,started_device_id,editor_device_id,initial_plan_snapshot,last_workout_synced_at,
                      created_at,updated_at,applied_plan_snapshot,ended_at,closed_at,completion_assessment_snapshot)
                    SELECT gen_random_uuid(),user_id,data_generation,source_routine_id,'FINISHED',started_at,workout_date,
                      started_time_zone,started_device_id,editor_device_id,initial_plan_snapshot,last_workout_synced_at,
                      created_at,updated_at,applied_plan_snapshot,started_at,started_at,
                      jsonb_build_object('schemaVersion',2,'exercises',jsonb_build_array(jsonb_build_object(
                        'benchmarkEvidence',jsonb_build_object('sessionId',id,'performedSetIds',jsonb_build_array(?::uuid)))))
                    FROM workout_sessions WHERE id=?
                    """, erasedSet, session);
                revokedCookie = revoked.cookies.getCookieStore().getCookies().getFirst().toString();
                withdrawing.reauthenticate();
                resetting.reauthenticate();
                pendingLogin.issue(LOGIN, Map.of("email", "old-attempt@example.test"));
                backupId = field(command(true, "backup", guard, source.getContainerId(), archive.toString(), key.toString()), "backup");

                try (var tx = jdbc.getDataSource().getConnection()) {
                    tx.setAutoCommit(false);
                    try (var stage = tx.prepareStatement("SELECT recovery_stage(?, 'WITHDRAW', gen_random_uuid(), NULL)")) {
                        stage.setObject(1, kept);
                        stage.execute();
                    }
                    tx.rollback();
                }
                assertThat(withdrawing.send("DELETE", "/api/v1/account",
                        Map.of("expectedUserId", withdrawn, "expectedDataGeneration", "0"), withdrawing.csrf(), true).statusCode()).isEqualTo(204);
                assertThat(resetting.send("POST", "/api/v1/account/workout-reset",
                        Map.of("expectedDataGeneration", "0"), resetting.csrf(), true).statusCode()).isEqualTo(200);
                assertThat(jdbc.queryForList("SELECT id FROM routines WHERE id IN (?, ?)", UUID.class, withdrawnRoutine, resetRoutine)).isEmpty();
                jdbc.update("UPDATE performed_sets SET deleted_at=clock_timestamp() WHERE id=?", erasedSet);
                assertErasedSet(jdbc, erasedSet);
                changeAuthentication(application, jdbc, changed);
                jdbc.update("UPDATE users SET admin_role='USER' WHERE id=?",formerOperator);
                jdbc.update("UPDATE users SET suspended=true WHERE id=?",suspendedAfterBackup);
                assertThat(revoked.send("POST", "/api/v1/auth/logout", null, revoked.csrf(), true).statusCode()).isEqualTo(204);
                job = field(command(true, "close", guard), "job");
                assertThat(stale.get(HEALTH).statusCode()).isEqualTo(503);
            }
            // The source is offline to Spring. Without it, an unresolved transaction cannot be assumed aborted or committed.
            var control = jdbc(guard);
            sourceJdbc.queryForList("SELECT recovery_settle()");
            assertThat(control.queryForObject("""
                SELECT count(*) FROM recovery_guard.events WHERE owner=? AND operation='WITHDRAW' AND outcome='ABORTED'
                """, Long.class, kept)).isEqualTo(1);
            // Stage an unresolved case while the source is closed via the operator's isolated fixture.
            var pendingId = UUID.randomUUID();
            control.update("""
                UPDATE recovery_guard.state SET event_count = event_count + 1
                """);
            control.update("""
                INSERT INTO recovery_guard.events(number,event_id,token,owner,operation,local_xid,outcome)
                SELECT event_count,?,token,?,'WITHDRAW','999999999'::xid8,'PENDING' FROM recovery_guard.state
                """, pendingId, kept);
            assertThat(command(false, "restore", guard, first.getContainerId(), job, backupId, archive.toString(), key.toString(), "-"))
                    .contains("unresolved transactions");
            assertThat(command(false, "resume", guard, first.getContainerId(), job)).isNotEmpty();
            control.update("UPDATE recovery_guard.events SET outcome = 'ABORTED', local_xid = NULL WHERE event_id = ?", pendingId);
            var event = control.queryForMap("SELECT * FROM recovery_guard.events WHERE operation='WITHDRAW' AND outcome='COMMITTED'");
            control.update("DELETE FROM recovery_guard.events WHERE number = ?", event.get("number"));
            assertThat(command(false, "restore", guard, first.getContainerId(), job, backupId, archive.toString(), key.toString(), "-"))
                    .contains("history is incomplete");
            control.update("""
                INSERT INTO recovery_guard.events(number,event_id,token,owner,operation,outcome)
                VALUES (?,?,?,?,'WITHDRAW','COMMITTED')
                """, event.get("number"), event.get("event_id"), event.get("token"), event.get("owner"));

            var damaged = files.resolve("damaged.ovpg");
            var bytes = Files.readAllBytes(archive);
            bytes[35] ^= 1;
            Files.write(damaged, bytes);
            assertThat(command(false, "restore", guard, first.getContainerId(), job, backupId, damaged.toString(), key.toString(), "-"))
                    .contains("reservation was rejected");
            assertThat(command(false, "resume", guard, first.getContainerId(), job)).isNotEmpty();
            command(true, "restore", guard, first.getContainerId(), job, backupId, archive.toString(), key.toString(), "-");
            try (var application = app(first); var browser = new Browser(application)) {
                assertThat(browser.get(HEALTH).statusCode()).isEqualTo(503);
            }
            command(true, "resume", guard, first.getContainerId(), job);
            var firstDb = jdbc(first);
            assertThat(firstDb.queryForList(migrations)).isEqualTo(originalMigrations);
            assertThat(firstDb.queryForObject("SELECT recovery_auth_locked FROM users WHERE id=?",Boolean.class,formerOperator)).isTrue();
            assertThat(firstDb.queryForObject("SELECT recovery_auth_locked FROM users WHERE id=?",Boolean.class,suspendedAfterBackup)).isTrue();
            assertThat(firstDb.queryForObject("SELECT result FROM admin_demo_reset WHERE request_id=?",String.class,demoRequest)).isEqualTo("STALE");
            assertErasedSet(firstDb, erasedSet);
            long generation = assertRestored(firstDb, withdrawn, reset, changed, kept, keptRoutine, session, savedEditor);
            try (var application = app(first); var browser = new Browser(application); var outdated = new Browser(application)) {
                assertThat(browser.get(HEALTH).statusCode()).isEqualTo(200);
                assertThat(browser.withCookie(SESSION, revokedCookie).statusCode()).isEqualTo(401);
                assertThat(browser.login("changed@example.test")).isEqualTo(401);
                var provisioning = application.getBean(AccountProvisioningService.class);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> provisioning.provision(
                        VerifiedIdentity.google(VerifiedIdentity.GOOGLE_ISSUER, "work17"), null))
                        .isInstanceOf(AccountProvisioningService.LoginAttemptSuperseded.class);
                assertThat(outdated.login("kept@example.test")).isEqualTo(204);
                assertThat(outdated.send("GET", ROUTINES, null, null, false).statusCode()).isEqualTo(426);
                var listing = outdated.get(ROUTINES);
                assertThat(JSON.readTree(listing.body()).get("dataGeneration").asString()).isEqualTo(Long.toString(generation));
                assertThat(JSON.readTree(listing.body()).get("resetGeneration").asString()).isEqualTo("0");
                var oldWrite = outdated.send("DELETE", ROUTINES + "/" + keptRoutine,
                        Map.of("dataGeneration", "0", "expectedVersion", "0"), outdated.csrf(), true);
                assertThat(oldWrite.statusCode()).isEqualTo(409);
                assertThat(oldWrite.body()).contains("DATA_GENERATION_MISMATCH");
            }

            var repeat = field(command(true, "close", guard), "job");
            command(true, "restore", guard, second.getContainerId(), repeat, backupId, archive.toString(), key.toString(), "-");
            command(true, "resume", guard, second.getContainerId(), repeat);
            assertThat(assertRestored(jdbc(second), withdrawn, reset, changed, kept, keptRoutine, session, savedEditor))
                    .isGreaterThan(generation);
            assertThat(firstDb.queryForObject("SELECT recovery_service_open(true)", Boolean.class)).isFalse();
            try (var checkpointTarget = database(network, linkPassword)) {
                checkpointTarget.start();
                var checkpointArchive = files.resolve("checkpoint.ovpg");
                var witness = files.resolve("independent-witness");
                var witnessKey = Files.writeString(files.resolve("independent.key"), HexFormat.of().formatHex(randomBytes()));
                var checkpointJob = field(command(true, "close", guard), "job");
                var checkpointId = field(command(true, "checkpoint-backup", guard, second.getContainerId(),
                        checkpointArchive.toString(), key.toString()), "checkpoint-backup");
                command(true, "restore", guard, checkpointTarget.getContainerId(), checkpointJob, checkpointId,
                        checkpointArchive.toString(), key.toString(), "-");
                var witnessEnvironment = Map.of("OVERLOAD_RECOVERY_CHECKPOINT_FILE", witness.toString(),
                        "OVERLOAD_RECOVERY_CHECKPOINT_KEY_FILE", witnessKey.toString());
                command(true, witnessEnvironment, "checkpoint", guard, checkpointTarget.getContainerId(), checkpointJob);
                assertThat(command(false, "resume", guard, checkpointTarget.getContainerId(), checkpointJob))
                        .contains("independent checkpoint witness");
                var activeWitness = Map.of("OVERLOAD_RECOVERY_CHECKPOINT_FILE", witness + "." + checkpointId,
                        "OVERLOAD_RECOVERY_CHECKPOINT_KEY_FILE", witnessKey.toString(), "OVERLOAD_RECOVERY_CHECKPOINT_REQUIRED", "true");
                command(true, activeWitness, "resume", guard, checkpointTarget.getContainerId(), checkpointJob);
                assertThat(control.queryForObject("SELECT count(*) FROM recovery_guard.backups WHERE id=?", Long.class,
                        UUID.fromString(backupId))).isZero();
                assertThat(control.queryForObject("SELECT count(*) FROM recovery_guard.events", Long.class)).isZero();
                var archives = Files.createDirectory(files.resolve("archive-vault"));
                var archiveKeys = Files.createDirectory(files.resolve("key-vault"));
                var oldArchive = Files.copy(archive, archives.resolve(backupId + ".ovpg"));
                var oldKey = Files.copy(key, archiveKeys.resolve(backupId + ".key"));
                var liveArchive = Files.copy(checkpointArchive, archives.resolve(checkpointId + ".ovpg"));
                var old = java.nio.file.attribute.FileTime.from(java.time.Instant.now().minus(Duration.ofHours(2)));
                Files.setLastModifiedTime(oldArchive, old);
                Files.setLastModifiedTime(oldKey, old);
                assertThat(command(true, activeWitness, "dispose-archives", guard, archives.toRealPath().toString(),
                        archiveKeys.toRealPath().toString(), "--check")).contains("archive-vault-files=2");
                assertThat(Files.exists(oldArchive)).isTrue();
                command(true, activeWitness, "dispose-archives", guard, archives.toRealPath().toString(), archiveKeys.toRealPath().toString(), "--apply");
                assertThat(Files.exists(oldArchive)).isFalse();
                assertThat(Files.exists(oldKey)).isFalse();
                assertThat(Files.exists(liveArchive)).isTrue();
                assertErasedSet(jdbc(checkpointTarget), erasedSet);
                assertThat(jdbc(checkpointTarget).queryForObject("SELECT recovery_auth_locked FROM users WHERE id=?",
                        Boolean.class, changed)).isTrue();
            }

        }
    }

    private static void assertErasedSet(JdbcTemplate jdbc, UUID id) {
        assertThat(jdbc.queryForObject("""
            SELECT deleted_at IS NOT NULL AND weight=0 AND reps=1 AND completed_at=deleted_at
               AND load_type IS NULL AND session_exercise_id IS NULL
            FROM performed_sets WHERE id=?
            """, Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM workout_sessions
            WHERE completion_assessment_snapshot @> jsonb_build_object('exercises',jsonb_build_array(
                jsonb_build_object('benchmarkEvidence',jsonb_build_object('performedSetIds',jsonb_build_array(?::uuid)))))
            """, Long.class, id)).isZero();
    }

    private void changeAuthentication(ConfigurableApplicationContext app, JdbcTemplate jdbc, UUID owner) {
        // Apply the same identity and contact row transitions as unlink, replace and contact-change.
        var emails = app.getBean(EmailProtection.class);
        String next = "new-address@example.test";
        String lookup = emails.lookup(next);
        jdbc.update("DELETE FROM auth_identities WHERE user_id=? AND provider='google'", owner);
        jdbc.update("UPDATE auth_identities SET subject=?,email_ciphertext=?,proof_id=gen_random_uuid(),masked_email='n•••@e•••' WHERE user_id=? AND provider='email'",
                lookup,emails.encrypt(next,lookup),owner);
    }

    private long assertRestored(JdbcTemplate jdbc, UUID withdrawn, UUID reset, UUID changed, UUID kept, UUID routine, UUID session, UUID editor) {
        assertThat(jdbc.queryForList("SELECT id FROM users WHERE id=?", UUID.class, withdrawn)).isEmpty();
        for (UUID owner : java.util.List.of(withdrawn, reset)) {
            for (String table : TRAINING) assertThat(count(jdbc, table, owner)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT recovery_reset_generation FROM users WHERE id=?", Long.class, reset)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT recovery_auth_locked FROM users WHERE id=?", Boolean.class, changed)).isTrue();
        assertThat(jdbc.queryForObject("SELECT recovery_auth_locked FROM users WHERE id=?", Boolean.class, kept)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT editor_device_id FROM workout_sessions WHERE id=?", UUID.class, session)).isNotEqualTo(editor);
        assertThat(jdbc.queryForObject("SELECT writer_epoch FROM workout_sessions WHERE id=?", Long.class, session)).isEqualTo(1);
        return jdbc.queryForObject("SELECT data_generation FROM routines WHERE id=?", Long.class, routine);
    }

    private static UUID addUser(ConfigurableApplicationContext app, String email) {
        return app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email), null).id();
    }

    private void runProductionDemoReset(PostgreSQLContainer db, long expectedGeneration) throws Exception {
        var config = Map.of(
                "spring.datasource.url", db.getJdbcUrl(),
                "spring.datasource.username", db.getUsername(),
                "spring.datasource.password", db.getPassword(),
                "OVERLOAD_PUBLIC_DEMO_DATABASE", db.getDatabaseName(),
                "OVERLOAD_LOG_DIRECTORY", "build/ci-production-logs/demo-worker",
                "OTP_HMAC_KEY", otpKey,
                "ROUTINE_SHARE_HMAC_KEY", routineKey);
        var previous = new java.util.HashMap<String, String>();
        try {
            config.forEach((name, value) -> previous.put(name, System.setProperty(name, value)));
            BaselineTrainingCommand.main(new String[]{"reset-production-demo", "--db=" + db.getDatabaseName(),
                    "--owner=" + PublicDemoAccount.EMAIL, "--account-id=" + PublicDemoAccount.ID, "--expect-generation=" + expectedGeneration});
        } finally {
            previous.forEach((name, value) -> {
                if (value == null) System.clearProperty(name);
                else System.setProperty(name, value);
            });
            EmailOtpFixtures.CLOCK.reset();
        }
    }

    private static long count(JdbcTemplate jdbc, String table, UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=?", Long.class, owner);
    }

    private static long generation(JdbcTemplate jdbc, UUID owner) {
        return jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, owner);
    }

    private static UUID trainingRoutine(ConfigurableApplicationContext app, UUID owner, UUID exercise) {
        var id = UUID.randomUUID();
        app.getBean(com.overload.overload_server.routine.RoutineService.class).create(owner,
                new com.overload.overload_server.routine.RoutineRequests.Create(id, 0, "Recovery fixture",
                        java.util.List.of(new com.overload.overload_server.routine.RoutineRequests.Weight(
                                com.overload.overload_server.routine.RoutineRequests.Mode.NEW, UUID.randomUUID(),
                                exercise, null, "STACK", 1, 5, 10, java.math.BigDecimal.TEN)), java.util.List.of()));
        return id;
    }

    private static UUID routine(JdbcTemplate jdbc, UUID owner) {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'Recovery fixture',now(),now())", id, owner);
        return id;
    }

    private static PostgreSQLContainer database(Network network, String linkPassword) {
        return new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName("overload_recovery_isolated")
                .withUsername("overload_test").withPassword(UUID.randomUUID().toString()).withNetwork(network)
                .withEnv("RECOVERY_LINK_PASSWORD", linkPassword).withEnv("RECOVERY_GUARD_HOST", "overload-guard")
                .withEnv("RECOVERY_GUARD_DB", "overload_recovery_isolated").withEnv("RECOVERY_GUARD_SSLMODE", "disable");
    }

    private ConfigurableApplicationContext app(PostgreSQLContainer database, String... overrides) {
        var settings = new java.util.ArrayList<>(java.util.List.of(
                        "--spring.datasource.url=" + database.getJdbcUrl(),
                        "--spring.datasource.username=" + database.getUsername(), "--spring.datasource.password=" + database.getPassword(),
                        "--server.address=127.0.0.1", "--server.port=0", "--OTP_HMAC_KEY=" + otpKey,
                        "--ROUTINE_SHARE_HMAC_KEY=" + routineKey, "--OTP_EMAIL_ENABLED=false", "--GOOGLE_OIDC_ENABLED=false",
                        "--OVERLOAD_RECOVERY_REQUIRED=true",
                        "--overload.recovery.settlement-delay-ms=60000", "--spring.session.jdbc.cleanup-cron=-",
                        "--logging.level.root=WARN", "--spring.main.banner-mode=off"));
        if (overrides.length == 0) settings.add("--spring.profiles.active=local,integration");
        settings.addAll(java.util.List.of(overrides));
        return new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class)
                .run(settings.toArray(String[]::new));
    }

    private static JdbcTemplate jdbc(PostgreSQLContainer database) {
        return new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
    }

    private static String command(boolean success, String action, PostgreSQLContainer guard, String... args) throws Exception {
        return command(success, Map.of(), action, guard, args);
    }

    private static String command(boolean success, Map<String,String> environment, String action,
                                  PostgreSQLContainer guard, String... args) throws Exception {
        var command = new java.util.ArrayList<>(java.util.List.of("node", "scripts/database-recovery.mjs", action, guard.getContainerId()));
        command.addAll(java.util.List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(environment);
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            throw new AssertionError("Recovery command timed out: " + action);
        }
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(process.exitValue() == 0).as(action + "\n" + output).isEqualTo(success);
        return output;
    }

    private static String field(String text, String name) {
        var match = Pattern.compile(name + "=([a-f0-9-]{36})").matcher(text);
        assertThat(match.find()).as(text).isTrue();
        return match.group(1);
    }

    private static byte[] randomBytes() {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static final class Browser implements AutoCloseable {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
        final ConfigurableApplicationContext app;
        final String base;
        final UUID device = UUID.randomUUID();
        String trustedCookie;
        Browser(ConfigurableApplicationContext app) {
            this.app = app;
            this.base = "http://127.0.0.1:" + ((WebServerApplicationContext) app).getWebServer().getPort();
        }
        String csrf() throws Exception { return JSON.readTree(get(CSRF).body()).get("token").asString(); }
        HttpResponse<String> trustedPost(String path, Map<String, Object> body) throws Exception {
            var response = trusted("GET", CSRF, null, null);
            assertThat(response.statusCode()).isEqualTo(200);
            return trusted("POST", path, body, JSON.readTree(response.body()).get("token").asString());
        }
        HttpResponse<String> trusted(String method, String path, Object body, String csrf) throws Exception {
            try (var direct = HttpClient.newHttpClient()) {
                var request = HttpRequest.newBuilder(URI.create(base + path)).header("X-Overload-Client-IP", "192.0.2.1");
                if (trustedCookie != null) request.header("Cookie", trustedCookie);
                if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
                if (body != null) request.header("Content-Type", "application/json");
                var response = direct.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
                response.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("SESSION="))
                        .findFirst().ifPresent(value -> trustedCookie = value.split(";", 2)[0]);
                return response;
            }
        }
        HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null, true); }
        HttpResponse<String> withCookie(String path, String cookie) throws Exception {
            try (var direct = HttpClient.newHttpClient()) {
                return direct.send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
            }
        }
        com.overload.overload_server.auth.email.OtpEmailSender.Message issue(String route, Map<String, Object> body) throws Exception {
            var request = send("POST", route + "request", body, csrf(), true);
            assertThat(request.statusCode()).as(request.body()).isEqualTo(202);
            return app.getBean(EmailOtpFixtures.FakeSender.class).messages.get(
                    UUID.fromString(JSON.readTree(request.body()).get("challengeId").asString()));
        }
        int login(String email) throws Exception {
            var otp = issue(LOGIN, Map.of("email", email));
            return send("POST", LOGIN + "verify",
                    Map.of("email", email, "challengeId", otp.issuanceId(), "code", otp.code(), "deviceId", device),
                    csrf(), true).statusCode();
        }
        /** Applies a weekly schedule, then finishes one workout with a completed set. */
        void scheduleAndFinish(UUID routine) throws Exception {
            var view = JSON.readTree(get(SCHEDULE).body());
            var applied = send("PUT", SCHEDULE + "/presets/" + view.get("activePresetId").asString() + "/assignments", Map.of(
                    "dataGeneration", "0", "expectedStateVersion", view.get("stateVersion").asString(),
                    "expectedPresetVersion", view.at("/presets/0/presetVersion").asString(), "timeZone", "UTC",
                    "assignments", java.util.List.of(Map.of("dayOfWeek", 1, "routineId", routine))), csrf(), true);
            assertThat(applied.statusCode()).as(applied.body()).isEqualTo(200);
            var at = EmailOtpFixtures.CLOCK.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var id = UUID.randomUUID();
            var started = send("POST", WORKOUTS, Map.of("id", id, "dataGeneration", "0", "routineId", routine,
                    "editorDeviceId", device, "startedAt", at.toString(), "startedTimeZone", "UTC",
                    "workoutDate", java.time.LocalDate.ofInstant(at, java.time.ZoneOffset.UTC).toString()), csrf(), true);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(201);
            var state = (tools.jackson.databind.node.ObjectNode) JSON.readTree(started.body()).at("/snapshot/state").deepCopy();
            var set = ((tools.jackson.databind.node.ArrayNode) state.get("performedSets")).addObject();
            set.put("id", UUID.randomUUID().toString()).put("ordinal", 1).put("weightKg", "10").put("reps", 8)
                    .put("sessionExerciseId", state.at("/appliedPlan/weightExercises/0/sessionExerciseId").asString())
                    .put("completedAt", at.toString()).putNull("manufacturerId").put("loadType", "STACK");
            set.putObject("weightContext").put("kind", "INITIAL_APPROVED").putNull("requestId");
            var finished = send("POST", WORKOUTS + "/" + id + "/finish", Map.of("dataGeneration", "0", "editorDeviceId", device,
                    "writerEpoch", "0", "localRevision", "1", "snapshot", state, "endedAt", at.toString()), csrf(), true);
            assertThat(finished.statusCode()).as(finished.body()).isEqualTo(200);
        }
        void reauthenticate() throws Exception {
            var otp = issue(REAUTH, Map.of());
            assertThat(send("POST", REAUTH + "verify", Map.of("challengeId", otp.issuanceId(), "code", otp.code()),
                    csrf(), true).statusCode()).isEqualTo(204);
        }
        HttpResponse<String> send(String method, String path, Object body, String token, boolean recoveryCapable) throws Exception {
            var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20));
            if (token != null) request.header("X-CSRF-TOKEN", token);
            if (recoveryCapable) request.header("X-Workout-Recovery", "1");
            if (body != null) request.header("Content-Type", "application/json");
            return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
        }
        @Override public void close() { client.close(); }
    }
}

