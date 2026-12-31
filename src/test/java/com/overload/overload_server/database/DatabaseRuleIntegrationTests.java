package com.overload.overload_server.database;

import com.overload.overload_server.account.PublicDemoAccount;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rules that the newest schema itself enforces. The application normally rejects these values earlier. */
@Tag("postgres")
@Testcontainers
class DatabaseRuleIntegrationTests {
    private static final String CHECK = "23514", REFERENCE = "23503", UNIQUE = "23505", REQUIRED = "23502";
    private static final String PLAN = "{\"schemaVersion\":2,\"weightExercises\":[],\"cardioActivities\":[]}";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_database_rule_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString());
    private static JdbcTemplate jdbc;
    private UUID owner, routine, exercise, manufacturer;

    @BeforeAll
    static void applySchema() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).load().migrate();
    }

    @BeforeEach
    void createOwner() {
        owner = member(UUID.randomUUID());
        routine = routine(owner);
        exercise = UUID.randomUUID();
        manufacturer = UUID.randomUUID();
        jdbc.update("INSERT INTO standard_exercise(id,name) VALUES (?,?)", exercise, "exercise " + exercise);
        jdbc.update("INSERT INTO manufacturer(id,name) VALUES (?,?)", manufacturer, "manufacturer " + manufacturer);
    }

    @Test
    void everyMemberKeepsALoginEmail() {
        assertRejected(REFERENCE, "INSERT INTO users(id) VALUES (?)", UUID.randomUUID());
        assertRejected(REFERENCE, "DELETE FROM auth_identities WHERE user_id=?", owner);
        assertRejected(UNIQUE, """
                INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
                VALUES (gen_random_uuid(),?,'email','overload:email',repeat('b',64),decode('00','hex'))
                """, owner);
        assertRejected(CHECK, "UPDATE auth_identities SET email_ciphertext=NULL WHERE user_id=?", owner);
        assertRejected(CHECK, "UPDATE auth_identities SET subject='member@example.test' WHERE user_id=?", owner);
    }

    @Test
    void accessChangesEndEarlierLoginsAndReservedAccountsStayOrdinary() {
        var version = "SELECT recovery_auth_version FROM users WHERE id=?";
        var before = jdbc.queryForObject(version, UUID.class, owner);
        jdbc.update("UPDATE users SET nickname='renamed' WHERE id=?", owner);
        assertThat(jdbc.queryForObject(version, UUID.class, owner)).isEqualTo(before);
        jdbc.update("UPDATE users SET suspended=true WHERE id=?", owner);
        assertThat(jdbc.queryForObject(version, UUID.class, owner)).isNotEqualTo(before);
        assertRejected(CHECK, "UPDATE users SET admin_role='ADMIN' WHERE id=?", owner);

        member(PublicDemoAccount.ID);
        assertRejected(CHECK, "UPDATE users SET admin_role='ADMIN' WHERE id=?", PublicDemoAccount.ID);
        assertRejected(CHECK, "UPDATE users SET suspended=true WHERE id=?", PublicDemoAccount.ID);
    }

    @Test
    void guideStatesStartUnseenAndAcceptOnlyKnownValues() {
        jdbc.update("INSERT INTO user_guide_states(user_id) VALUES (?)", owner);
        var row = jdbc.queryForMap("SELECT * FROM user_guide_states WHERE user_id=?", owner);
        assertThat(row).containsEntry("replay_hint_claimed", false);
        for (String column : List.of("home_state", "routine_state", "workout_state", "records_state")) {
            assertThat(row).containsEntry(column, "UNSEEN");
            assertRejected(CHECK, "UPDATE user_guide_states SET " + column + "='invalid' WHERE user_id=?", owner);
            assertRejected(REQUIRED, "UPDATE user_guide_states SET " + column + "=NULL WHERE user_id=?", owner);
        }
        assertRejected(UNIQUE, "INSERT INTO user_guide_states(user_id) VALUES (?)", owner);
        assertRejected(REFERENCE, "INSERT INTO user_guide_states(user_id) VALUES (?)", UUID.randomUUID());
    }

    @Test
    void aNoticeRemembersThatItWasPublished() {
        UUID notice = UUID.randomUUID();
        jdbc.update("INSERT INTO notices(id,notice_key,title,body,type) VALUES (?,?,'Title','Body','GENERAL')", notice, "rule-" + notice);
        var published = "SELECT ever_published FROM notices WHERE id=?";
        assertThat(jdbc.queryForObject(published, Boolean.class, notice)).isFalse();
        jdbc.update("UPDATE notices SET status='PUBLISHED',published_at=statement_timestamp() WHERE id=?", notice);
        jdbc.update("UPDATE notices SET status='DRAFT',published_at=NULL WHERE id=?", notice);
        assertThat(jdbc.queryForObject(published, Boolean.class, notice)).isTrue();
    }

    @Test
    void routinePlacementsKeepTheirOwnerOrderAndValidPlan() {
        String insert = """
                INSERT INTO routine_weight_placements(id,user_id,data_generation,routine_id,standard_exercise_id,position,
                    set_count,min_reps,max_reps,initial_weight,approved_weight,manufacturer_id,load_type,created_at,updated_at)
                VALUES (?,?,0,?,?,?,?,6,10,60,?::numeric,?,?,now(),now())
                """;
        UUID placement = UUID.randomUUID(), other = member(UUID.randomUUID());
        jdbc.update(insert, placement, owner, routine, exercise, 0, 3, "62.5", manufacturer, "PLATE");
        assertRejected(UNIQUE, insert, UUID.randomUUID(), owner, routine, exercise, 0, 3, "60", null, null);
        assertRejected(REFERENCE, insert, UUID.randomUUID(), other, routine, exercise, 1, 3, "60", null, null);
        assertRejected(REFERENCE, insert, UUID.randomUUID(), owner, routine, UUID.randomUUID(), 1, 3, "60", null, null);
        assertRejected(REFERENCE, insert, UUID.randomUUID(), owner, routine, exercise, 1, 3, "60", UUID.randomUUID(), null);
        assertRejected(CHECK, insert, UUID.randomUUID(), owner, routine, exercise, 1, 0, "60", null, null);
        assertRejected(CHECK, insert, UUID.randomUUID(), owner, routine, exercise, 1, 3, "NaN", null, null);
        assertRejected(CHECK, insert, UUID.randomUUID(), owner, routine, exercise, 1, 3, "60", null, "WEIGHT_STACK");

        String change = """
                INSERT INTO progress_change_events(id,user_id,data_generation,routine_id,placement_id,routine_name,exercise_name,
                    previous_weight,next_weight,occurred_at,recorded_at,source)
                VALUES (gen_random_uuid(),?,0,?,?,'routine','exercise',60,?,now(),now(),'ROUTINE_EDITOR')
                """;
        jdbc.update(change, owner, routine, placement, 62.5);
        assertRejected(REFERENCE, change, other, routine, placement, 62.5);
        assertRejected(REFERENCE, change, owner, routine, UUID.randomUUID(), 62.5);
        assertRejected(CHECK, change, owner, routine, placement, 60);
    }

    @Test
    void planningHistoryAndImportIdentityCannotBeRewritten() {
        jdbc.update("INSERT INTO routine_plan_history VALUES (?,0,?,1,now(),false,'{}')", owner, routine);
        jdbc.update("INSERT INTO weekly_schedule_versions VALUES (?,0,1,now(),current_date,'Asia/Seoul','[]')", owner);
        assertRejected(CHECK, "UPDATE routine_plan_history SET deleted=true WHERE user_id=?", owner);
        assertRejected(CHECK, "UPDATE weekly_schedule_versions SET effective_from=effective_from-1 WHERE user_id=?", owner);

        String imported = "UPDATE routines SET import_request_id=?,import_request_hash=?,import_result=?::jsonb WHERE id=?";
        UUID request = UUID.randomUUID();
        assertRejected(CHECK, imported, request, null, "{}", routine);
        assertRejected(CHECK, imported, request, "not-a-hash", "{}", routine);
        jdbc.update(imported, request, "a".repeat(64), "{}", routine);
        assertRejected(UNIQUE, imported, request, "a".repeat(64), "{}", routine(owner));
    }

    @Test
    void aWorkoutKeepsItsStartAndAllowsOneActiveSession() {
        UUID session = session(PLAN, PLAN);
        assertThatThrownBy(() -> session(PLAN, PLAN)).satisfies(failure -> assertState(failure, UNIQUE));
        for (String change : List.of("initial_plan_snapshot='{\"schemaVersion\":2,\"changed\":true}'",
                "started_at=started_at-interval '1 minute'", "workout_date=workout_date-1", "started_device_id=gen_random_uuid()",
                "status='FINISHED',ended_at=now(),closed_at=now(),completion_assessment_snapshot='{\"schemaVersion\":1}'",
                "status='FINISHED',ended_at=started_at-interval '1 minute',closed_at=now(),completion_assessment_snapshot='{\"schemaVersion\":2}'")) {
            assertRejected(CHECK, "UPDATE workout_sessions SET " + change + " WHERE id=?", session);
        }
        finish(session);
        assertRejected(CHECK, "UPDATE workout_sessions SET ended_at=ended_at-interval '1 minute' WHERE id=?", session);

        String oldPlan = PLAN.replace(":2,", ":1,");
        assertThatThrownBy(() -> session(oldPlan, PLAN)).satisfies(failure -> assertState(failure, CHECK));
        assertThatThrownBy(() -> session(PLAN, oldPlan)).satisfies(failure -> assertState(failure, CHECK));
        assertThat(session(PLAN, PLAN)).isNotNull();
    }

    @Test
    void performedSetsKeepTheirExerciseEquipmentAndLoad() {
        UUID session = session(PLAN, PLAN), item = UUID.randomUUID();
        String activity = "INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id) VALUES (?,?,?,0,?,?)";
        assertRejected(CHECK, activity, item, session, owner, "WEIGHT", null);
        assertRejected(CHECK, activity, item, session, owner, "CARDIO", exercise);
        jdbc.update(activity, item, session, owner, "WEIGHT", exercise);

        String insert = """
                INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,context_kind,
                    approval_state_at_recording,manufacturer_id,load_type,bodyweight_load)
                VALUES (?,?,?,?,60,8,now(),'TODAY_ONLY','TODAY_ONLY',?,?,?::jsonb)
                """;
        UUID set = UUID.randomUUID();
        jdbc.update(insert, set, session, item, 1, manufacturer, "PLATE", null);
        assertRejected(UNIQUE, insert, UUID.randomUUID(), session, item, 1, null, null, null);
        assertRejected(REFERENCE, insert, UUID.randomUUID(), session, item, 2, UUID.randomUUID(), "PLATE", null);
        assertRejected(CHECK, insert, UUID.randomUUID(), session, item, 2, null, "WEIGHT_STACK", null);
        assertRejected(CHECK, "UPDATE performed_sets SET load_type='STACK' WHERE id=?", set);
        assertRejected(CHECK, "UPDATE performed_sets SET manufacturer_id=NULL WHERE id=?", set);

        int ordinal = 2;
        for (String load : List.of("0", "12.5", "1000", "0.000001")) {
            jdbc.update(insert, UUID.randomUUID(), session, item, ordinal++, null, "BODYWEIGHT", "{\"additionalWeightKg\":\"" + load + "\"}");
        }
        for (String load : List.of("{}", "[]", "{\"additionalWeightKg\":12.5}", "{\"additionalWeightKg\":\"-1\"}",
                "{\"additionalWeightKg\":\"1.0\"}", "{\"additionalWeightKg\":\"1000.000001\"}", "{\"additionalWeightKg\":\"0\",\"unit\":\"lb\"}")) {
            assertRejected(CHECK, insert, UUID.randomUUID(), session, item, ordinal, null, "BODYWEIGHT", load);
        }
        assertRejected(CHECK, insert, UUID.randomUUID(), session, item, ordinal, null, "BODYWEIGHT", null);
        assertRejected(CHECK, insert, UUID.randomUUID(), session, item, ordinal, null, "PLATE", "{\"additionalWeightKg\":\"0\"}");
    }

    @Test
    void cardioResultsKeepWholeSecondsAndTheOriginOfTheirDistance() {
        UUID session = session(PLAN, PLAN), result = cardio(session, "TREADMILL"), outdoor = cardio(session, "OUTDOOR");
        String time = "UPDATE cardio_results SET timer_ms=?,active_ms=?,corrected=? WHERE id=?";
        for (long[] valid : new long[][] {{1124, 1000, 0}, {1500, 2000, 0}, {1500, 3000, 1}, {59600, 60000, 0},
                {499, 1000, 1}, {0, 86400000, 1}, {86400001, 1000, 1}, {86400000, 86400000, 0}}) {
            assertThat(jdbc.update(time, valid[0], valid[1], valid[2] == 1, result)).isOne();
        }
        for (long[] invalid : new long[][] {{1124, 1124, 0}, {1500, 1500, 0}, {1500, 3124, 1}, {499, 0, 0},
                {499, 499, 0}, {1500, 3000, 0}, {86400001, 86400000, 0}, {0, 86401000, 1}}) {
            assertRejected(CHECK, time, invalid[0], invalid[1], invalid[2] == 1, result);
        }

        jdbc.update(time, 3600000L, 3600000L, false, result);
        String measured = "UPDATE cardio_results SET distance=?::numeric,measurement=?::jsonb WHERE id=?";
        String calculated = "{\"actualSpeedKmh\":\"8.5\",\"distanceSource\":\"CALCULATED\"}";
        jdbc.update(measured, "8.5", calculated, result);
        assertRejected(CHECK, measured, "8.4", calculated, result);
        assertRejected(CHECK, measured, null, calculated, result);
        jdbc.update(measured, "8.4", calculated.replace("CALCULATED", "MANUAL"), result);
        jdbc.update(measured, null, "{\"actualSpeedKmh\":null,\"distanceSource\":null}", result);
        for (String invalid : List.of("{}", "{\"actualSpeedKmh\":8.5,\"distanceSource\":null}", "{\"actualSpeedKmh\":\"100.1\",\"distanceSource\":null}",
                "{\"actualSpeedKmh\":null,\"distanceSource\":\"MANUAL\"}", "{\"actualSpeedKmh\":null,\"distanceSource\":null,\"unit\":\"mi\"}")) {
            assertRejected(CHECK, measured, null, invalid, result);
        }
        String incline = "{\"actualSpeedKmh\":null,\"distanceSource\":null,\"actualInclinePercent\":\"5\"}";
        jdbc.update(measured, null, incline, result);
        assertRejected(CHECK, measured, null, incline, outdoor);
        assertRejected(CHECK, "UPDATE cardio_results SET status='SKIPPED' WHERE id=?", result);
    }

    @Test
    void catalogValuesStayKnownAndTheQualityAuditFindsGaps() throws Exception {
        for (String type : List.of("COMPOUND", "ISOLATION", "OTHER")) {
            jdbc.update("UPDATE standard_exercise SET joint_type=? WHERE id=?", type, exercise);
        }
        for (String type : List.of("", "UNKNOWN", "compound")) {
            assertRejected(CHECK, "UPDATE standard_exercise SET joint_type=? WHERE id=?", type, exercise);
        }
        assertRejected(CHECK, "UPDATE standard_exercise SET load_semantics='ASSISTANCE' WHERE id=?", exercise);
        String candidate = """
                INSERT INTO exercise_db_v1_candidate(source_exercise_id,source_file_sha256,source_position,original,findings)
                VALUES (?,repeat('a',64),1,?::jsonb,'{}')
                """;
        jdbc.update(candidate, "rule001", "{\"exerciseId\":\"rule001\"}");
        assertRejected(CHECK, candidate, "rule002", "{\"exerciseId\":\"rule001\"}");

        UUID primary = UUID.randomUUID(), secondary = UUID.randomUUID();
        jdbc.update("INSERT INTO muscle(id,group_code,name,is_active) VALUES (?,'LEGS','개발 예시',false),(?,'LEGS',?,true)",
                primary, secondary, "secondary " + secondary);
        jdbc.update("""
                INSERT INTO exercise_muscle(standard_exercise_id,muscle_id,role,primary_order) VALUES (?,?,'PRIMARY',1),(?,?,'SECONDARY',NULL)
                """, exercise, primary, exercise, secondary);
        String audit = "SELECT * FROM (" + Files.readString(Path.of("docs/dev-data/standard-exercise-catalog-quality-audit.sql"))
                .strip().replaceFirst(";$", "") + ") audit WHERE id=?";
        assertThat(jdbc.queryForMap(audit, exercise)).containsEntry("joint_type_missing", false).containsEntry("active_primary_missing", true)
                .containsEntry("inactive_muscle_present", true).containsEntry("development_label_present", true)
                .containsEntry("primary_count", 0L).containsEntry("secondary_count", 1L);
        jdbc.update("UPDATE muscle SET is_active=true WHERE id=?", primary);
        jdbc.update("UPDATE standard_exercise SET joint_type=NULL WHERE id=?", exercise);
        assertThat(jdbc.queryForMap(audit, exercise)).containsEntry("joint_type_missing", true).containsEntry("active_primary_missing", false)
                .containsEntry("inactive_muscle_present", false).containsEntry("primary_count", 1L);
    }

    private static UUID member(UUID id) {
        jdbc.update("""
                WITH member AS (INSERT INTO users(id) VALUES (?) RETURNING id)
                INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
                SELECT gen_random_uuid(),id,'email','overload:email',repeat(md5(id::text),2),decode('00','hex') FROM member
                """, id);
        return id;
    }

    private static UUID routine(UUID owner) {
        return jdbc.queryForObject("""
                INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at)
                VALUES (gen_random_uuid(),?,0,'routine',now(),now()) RETURNING id
                """, UUID.class, owner);
    }

    private UUID session(String initial, String applied) {
        return jdbc.queryForObject("""
                INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,
                    started_device_id,editor_device_id,initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at)
                VALUES (gen_random_uuid(),?,0,?,now()-interval '1 hour',current_date,'UTC',gen_random_uuid(),gen_random_uuid(),
                    ?::jsonb,?::jsonb,now(),now(),now()) RETURNING id
                """, UUID.class, owner, routine, initial, applied);
    }

    private static void finish(UUID session) {
        jdbc.update("""
                UPDATE workout_sessions SET status='FINISHED',ended_at=now(),closed_at=now(),
                    completion_assessment_snapshot='{"schemaVersion":2}' WHERE id=?
                """, session);
    }

    private UUID cardio(UUID session, String kind) {
        UUID activity = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id,cardio_activity_id,cardio_kind,name_at_addition)
                SELECT ?,?,?,0,'CARDIO',?,id,kind,name FROM cardio_activity_catalog WHERE kind=? ORDER BY id LIMIT 1
                """, activity, session, owner, exercise, kind);
        return jdbc.queryForObject("""
                INSERT INTO cardio_results(id,session_id,session_activity_id,status,started_at,occurred_at,timer_ms,active_ms,corrected)
                VALUES (gen_random_uuid(),?,?,'COMPLETED',now()-interval '1 hour',now(),1000,1000,false) RETURNING id
                """, UUID.class, session, activity);
    }

    private static void assertRejected(String state, String sql, Object... values) {
        assertThatThrownBy(() -> jdbc.update(sql, values)).satisfies(failure -> assertState(failure, state));
    }

    private static void assertState(Throwable failure, String state) {
        assertThat(failure).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(((DataAccessException) failure).getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class,
                cause -> assertThat(cause.getSQLState()).as(cause.getMessage()).isEqualTo(state));
    }
}
