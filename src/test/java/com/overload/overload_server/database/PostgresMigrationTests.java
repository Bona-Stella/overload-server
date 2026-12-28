package com.overload.overload_server.database;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.testfixture.IsolatedPostgresDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.HashMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("postgres")
@Testcontainers
class PostgresMigrationTests {

	@Container
	private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_task007_test")
			.withUsername("overload_test")
			.withPassword(UUID.randomUUID().toString());

	private IsolatedPostgresDatabase database;

	@BeforeEach
	void openFreshDatabase() throws Exception {
		database = IsolatedPostgresDatabase.empty(postgres);
	}

	@AfterEach
	void closeFreshDatabase() throws Exception {
		if (database != null) database.close();
	}

	@Test
	void v88AddsOnlyLazyAccountGuideStates() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		var jdbc = new JdbcTemplate(source);
		var previous = Flyway.configure().dataSource(source).target("87").load();
		assertThat(previous.migrate().migrationsExecuted).isEqualTo(87);
		var owner = UUID.randomUUID();
		new org.springframework.transaction.support.TransactionTemplate(
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(source)).executeWithoutResult(status -> {
			jdbc.update("INSERT INTO users(id,nickname,data_generation) VALUES (?,'fixture',7)", owner);
			jdbc.update("""
					INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
					VALUES (gen_random_uuid(),?,'email','overload:email',repeat('a',64),decode('00','hex'))
					""", owner);
			jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)", owner);
		});
		var history = "SELECT version, checksum FROM flyway_schema_history WHERE version::int<=87 ORDER BY installed_rank";
		var checksums = jdbc.queryForList(history);
		var tables = "SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'";
		var original = jdbc.queryForList(tables, String.class);
		var users = jdbc.queryForList("SELECT * FROM users");
		var flyway = Flyway.configure().dataSource(source).target("88").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		flyway.validate();
		assertThat(flyway.migrate().migrationsExecuted).isZero();
		assertThat(jdbc.queryForList(history)).isEqualTo(checksums);
		assertThat(jdbc.queryForList("SELECT * FROM users")).isEqualTo(users);
		assertThat(jdbc.queryForObject("SELECT user_id FROM exercise_video_access", UUID.class)).isEqualTo(owner);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_guide_states", Integer.class)).isZero();
		original.add("user_guide_states");
		assertThat(jdbc.queryForList(tables, String.class)).containsExactlyInAnyOrderElementsOf(original);
		var columns = jdbc.queryForList("""
				SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
				FROM information_schema.columns WHERE table_schema='public' AND table_name='user_guide_states'
				ORDER BY ordinal_position
				""");
		assertThat(columns).hasSize(6).allMatch(c -> c.get("is_nullable").equals("NO"));
		var constraints = jdbc.queryForList("""
				SELECT conname, contype::text AS kind, pg_get_constraintdef(oid) AS definition
				FROM pg_constraint WHERE conrelid='user_guide_states'::regclass ORDER BY conname
				""");
		assertThat(constraints.stream().filter(c -> c.get("kind").equals("c")).count()).isEqualTo(4);
		assertThat(constraints.toString()).contains("PRIMARY KEY (user_id)", "REFERENCES users(id) ON DELETE CASCADE");
		var indexes = jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND tablename='user_guide_states'");
		assertThat(indexes).hasSize(1);
		jdbc.update("INSERT INTO user_guide_states(user_id) VALUES (?)", owner);
		var row = jdbc.queryForMap("SELECT * FROM user_guide_states");
		assertThat(row).containsEntry("replay_hint_claimed", false);
		for (String column : List.of("home_state", "routine_state", "workout_state", "records_state")) {
			assertThat(row).containsEntry(column, "UNSEEN");
			assertThatThrownBy(() -> jdbc.update("UPDATE user_guide_states SET " + column + "='invalid'"))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThatThrownBy(() -> jdbc.update("UPDATE user_guide_states SET " + column + "=NULL"))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
		for (UUID id : List.of(owner, UUID.randomUUID())) {
			assertThatThrownBy(() -> jdbc.update("INSERT INTO user_guide_states(user_id) VALUES (?)", id))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
		System.out.println("GUIDE_DB " + tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(
				java.util.Map.of("server", jdbc.queryForObject("SHOW server_version", String.class),
						"columns", columns, "constraints", constraints, "indexes", indexes, "tables", original.size(),
						"history", jdbc.queryForList("SELECT version,checksum,success FROM flyway_schema_history ORDER BY installed_rank"),
						"validate", true, "unchanged", checksums.size(), "backfill", 0)));
	}

	@Test
	void v87RejectsAmbiguityAndPreservesMatchingProofAndOwner() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("86").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var owner = UUID.randomUUID();
		var proof = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
		jdbc.update("""
				INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
				VALUES (gen_random_uuid(),?,'email','overload:email',repeat('a',64),decode('00','hex'))
				""", owner);
		jdbc.update("""
				INSERT INTO user_reauthentication_emails(user_id,id,verified_at,verification_source,email_lookup,email_ciphertext,masked_email)
				VALUES (?,?,now(),'EMAIL_LOGIN_OTP',repeat('b',64),decode('00','hex'),'a***@e***.test')
				""", owner, proof);
		var latest = Flyway.configure().dataSource(source).load();
		assertThatThrownBy(latest::migrate).hasStackTraceContaining("V87 requires review");
		jdbc.update("UPDATE user_reauthentication_emails SET email_lookup=repeat('a',64)");
		var revision = jdbc.queryForObject("SELECT recovery_auth_version FROM users",UUID.class);
		latest.migrate();
		assertThat(jdbc.queryForObject("SELECT proof_id FROM auth_identities WHERE user_id=?",UUID.class,owner)).isEqualTo(proof);
		assertThat(jdbc.queryForObject("SELECT recovery_auth_version FROM users",UUID.class)).isEqualTo(revision);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM auth_identities WHERE user_id=?",owner))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO users(id) VALUES (gen_random_uuid())"))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void v60PreservesExistingRoutineAndPlanningHistoryWhileAddingScopedRequestMetadata() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("59").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var owner = UUID.randomUUID();
		var routine = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
		jdbc.update("""
				INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at)
				VALUES (?,?,0,'Existing routine',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
				""", routine, owner);
		jdbc.update("""
				INSERT INTO routine_plan_history(user_id,data_generation,routine_id,routine_version,recorded_at,deleted,plan)
				VALUES (?,0,?,0,CURRENT_TIMESTAMP,false,'{}')
				""", owner, routine);
		var before = jdbc.queryForMap("SELECT * FROM routines WHERE id=?", routine);
		var history = jdbc.queryForMap("SELECT * FROM routine_plan_history WHERE routine_id=?", routine);
		var flyway = Flyway.configure().dataSource(source).target("60").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		flyway.validate();
		var after = jdbc.queryForMap("SELECT * FROM routines WHERE id=?", routine);
		assertThat(after).containsEntry("import_request_id", null).containsEntry("import_request_hash", null)
				.containsEntry("import_result", null);
		after.keySet().removeAll(List.of("import_request_id", "import_request_hash", "import_result"));
		assertThat(after).isEqualTo(before);
		assertThat(jdbc.queryForMap("SELECT * FROM routine_plan_history WHERE routine_id=?", routine)).isEqualTo(history);
		assertThat(jdbc.queryForObject("SELECT to_regclass('routines_import_request_unique') IS NOT NULL", Boolean.class)).isTrue();
		assertThatThrownBy(() -> jdbc.update("UPDATE routines SET import_request_id=? WHERE id=?", UUID.randomUUID(), routine))
				.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
	}

	@Test
	void v61ChangesOnlyTheDefaultForNewSettingsRows() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("60").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var oldDefault = UUID.randomUUID();
		var customized = UUID.randomUUID();
		var newAccount = UUID.randomUUID();
		for (var owner : List.of(oldDefault, customized, newAccount)) {
			jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
		}
		String initial = "INSERT INTO user_workout_settings(user_id,data_generation) VALUES (?,0)";
		jdbc.update(initial, oldDefault);
		jdbc.update(initial, customized);
		jdbc.update("""
				UPDATE user_workout_settings
				SET rest_intervals = '[{"minReps":1,"maxReps":null,"seconds":3600}]', volume=42, version=2
				WHERE user_id=?
				""", customized);
		String oldRows = "SELECT * FROM user_workout_settings WHERE user_id IN (?,?) ORDER BY user_id";
		var before = jdbc.queryForList(oldRows, oldDefault, customized);
		String history = "SELECT version,checksum FROM flyway_schema_history WHERE version <> '61' ORDER BY installed_rank";
		var priorHistory = jdbc.queryForList(history);

		var flyway = Flyway.configure().dataSource(source).target("61").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		flyway.validate();
		assertThat(jdbc.queryForList(history)).isEqualTo(priorHistory);
		assertThat(jdbc.queryForList(oldRows, oldDefault, customized)).isEqualTo(before);
		jdbc.update(initial, newAccount);
		assertThat(jdbc.queryForObject("""
				SELECT rest_intervals = '[
				    {"minReps":1,"maxReps":5,"seconds":210},{"minReps":6,"maxReps":10,"seconds":180},
				    {"minReps":11,"maxReps":15,"seconds":120},{"minReps":16,"maxReps":null,"seconds":90}
				]'::jsonb FROM user_workout_settings WHERE user_id=?
				""", Boolean.class, newAccount)).isTrue();
	}

	@Test
	void v72RejectsExistingPlaintextCredentialsWithoutChangingThem() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("71").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var user = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", user);
		var identity = legacyIdentity(jdbc, user, "legacy@example.test");
		assertThatThrownBy(() -> Flyway.configure().dataSource(source).load().migrate())
				.hasMessageContaining("V72 requires a database without legacy email authentication data");
		assertThat(jdbc.queryForObject("SELECT subject FROM auth_identities WHERE id = ?", String.class, identity))
				.isEqualTo("legacy@example.test");
		assertThat(jdbc.queryForObject("SELECT to_regclass('email_key_configuration') IS NULL", Boolean.class)).isTrue();
	}

	@Test
	void v62PreservesExistingCredentialsAndStartsTheirLoginGenerationAtZero() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("61").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var owner = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
		jdbc.update("""
				INSERT INTO auth_identities(id,user_id,provider,issuer,subject)
				VALUES (?,?,'email','overload:email','existing@example.test'),
				       (?,?,'google','https://accounts.google.com','existing-test-subject')
				""", UUID.randomUUID(), owner, UUID.randomUUID(), owner);
		var checkpoint = "SELECT version,checksum FROM flyway_schema_history WHERE version <> '62' ORDER BY installed_rank";
		var oldChecksums = jdbc.queryForList(checkpoint);
		var oldCredentials = jdbc.queryForList("SELECT * FROM auth_identities WHERE user_id=? ORDER BY provider", owner);

		var flyway = Flyway.configure().dataSource(source).target("62").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		flyway.validate();
		assertThat(jdbc.queryForList(checkpoint)).isEqualTo(oldChecksums);
		assertThat(jdbc.queryForObject("SELECT generation FROM account_login_boundary WHERE singleton", Long.class)).isZero();
		var newCredentials = jdbc.queryForList("SELECT * FROM auth_identities WHERE user_id=? ORDER BY provider", owner);
		assertThat(newCredentials).allSatisfy(row -> assertThat(row.remove("login_generation")).isEqualTo(0L));
		assertThat(newCredentials).isEqualTo(oldCredentials);
	}

	@Test
	void v59PreservesExistingDeviceMembershipWithUnknownEnvironment() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("58").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var owner = UUID.randomUUID();
		var primary = UUID.randomUUID().toString();
		var device = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
		jdbc.update("""
				INSERT INTO spring_session VALUES (?, ?, 1, 1, 1000, 1001, ?)
				""", primary, UUID.randomUUID().toString(), owner.toString());
		jdbc.update("""
				INSERT INTO auth_device_sessions
					(id, user_id, device_id, spring_session_primary_id, login_started_at, last_authenticated_at, os, browser, device_type)
				VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'iOS', 'Safari', 'MOBILE')
				""", UUID.randomUUID(), owner, device, primary);
		var before = jdbc.queryForMap("SELECT * FROM auth_device_sessions WHERE device_id = ?", device);
		var flyway = Flyway.configure().dataSource(source).target("59").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		var after = jdbc.queryForMap("SELECT * FROM auth_device_sessions WHERE device_id = ?", device);
		assertThat(after).containsEntry("execution_environment", null);
		after.remove("execution_environment");
		assertThat(after).isEqualTo(before);
		flyway.validate();
	}

	@Test
	void v58MigratesCustomRestValuesWithoutChangingSettingsMetadataOrAlerts() {
		var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(source).target("57").load().migrate();
		var jdbc = new JdbcTemplate(source);
		UUID owner = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id, data_generation) VALUES (?, 7)", owner);
		jdbc.update("""
				INSERT INTO user_workout_settings
					(user_id, data_generation, reps1_to5_seconds, reps6_to10_seconds, reps11_to12_seconds, reps13_plus_seconds,
					 visual, top, bottom, threshold_seconds, end_sound, middle_sound, middle_at_seconds, volume, version,
					 created_at, updated_at)
				VALUES (?, 7, 0, 211, 47, 3600, 'DIM', false, true, 10, false, true, 60, 38, 9,
				        '2026-01-01T00:00:00Z', '2026-01-02T00:00:00Z')
				""", owner);
		var history = jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history ORDER BY installed_rank");
		var previous = jdbc.queryForMap("SELECT * FROM user_workout_settings WHERE user_id = ?", owner);
		for (String column : List.of("reps1_to5_seconds", "reps6_to10_seconds", "reps11_to12_seconds", "reps13_plus_seconds")) {
			previous.remove(column);
		}
		var flyway = Flyway.configure().dataSource(source).target("58").load();
		assertThat(flyway.migrate().migrationsExecuted).isOne();
		flyway.validate();
		assertThat(jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history WHERE version <> '58' ORDER BY installed_rank"))
				.isEqualTo(history);
		var migrated = jdbc.queryForMap("SELECT * FROM user_workout_settings WHERE user_id = ?", owner);
		assertThat(migrated.remove("rest_intervals")).isNotNull();
		assertThat(migrated).isEqualTo(previous);
		assertThat(jdbc.queryForObject("""
				SELECT rest_intervals = '[
					{"minReps":1,"maxReps":5,"seconds":0},{"minReps":6,"maxReps":10,"seconds":211},
					{"minReps":11,"maxReps":12,"seconds":47},{"minReps":13,"maxReps":null,"seconds":3600}
				]'::jsonb FROM user_workout_settings WHERE user_id = ?
				""", Boolean.class, owner)).isTrue();
		assertThat(flyway.migrate().migrationsExecuted).isZero();
	}

    @Test
    void v57ValidatesExistingRowsAndEnforcesWholeSecondTime() {
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(source).target("56").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID owner = UUID.randomUUID(), routine = UUID.randomUUID(), session = UUID.randomUUID(), device = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id) VALUES (?)", owner);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'cardio',now(),now())", routine, owner);
        jdbc.update("""
                INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,
                started_device_id,editor_device_id,initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at)
                VALUES (?,?,0,?,now()-interval '1 hour',current_date,'UTC',?,?,
                '{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}','{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',now(),now(),now())
                """, session, owner, routine, device, device);
        for (long[] pair : new long[][] {{1000,1000}, {1124,2000}}) {
            UUID activity = UUID.randomUUID(), id = UUID.randomUUID();
            jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind) VALUES (?,?,?,0,'CARDIO')", activity, session, owner);
            jdbc.update("""
                    INSERT INTO cardio_results(id,session_id,session_activity_id,status,started_at,occurred_at,timer_ms,active_ms,corrected)
                    VALUES (?,?,?,'COMPLETED',now()-interval '1 hour',now(),?,?,?)
                    """, id, session, activity, pair[0], pair[1], pair[0] != pair[1]);
            if (pair[0] != pair[1]) {
                jdbc.update("""
                        INSERT INTO record_change_events(id,session_id,record_kind,record_id,change_kind,before_value,after_value,recorded_at)
                        VALUES (?,?,'CARDIO',?,'CORRECTED',jsonb_build_object('activeMs',?::bigint),jsonb_build_object('activeMs',?::bigint),now())
                        """, UUID.randomUUID(), session, id, pair[0], pair[1]);
            }
        }
        jdbc.update("UPDATE workout_sessions SET status='FINISHED', ended_at=now(),closed_at=now(),completion_assessment_snapshot='{\"schemaVersion\":2}' WHERE id=?", session);
        var tables = List.of("cardio_results", "record_change_events", "workout_sessions", "session_exercises", "daily_training_assessments");
        var latest = Flyway.configure().dataSource(source).target("57").load();
        String automatic = "UPDATE cardio_results SET timer_ms=?, active_ms=?, corrected=? WHERE timer_ms=1000";
        assertThat(jdbc.update(automatic, 1000, 1124, true)).isOne();
        assertThatThrownBy(latest::migrate).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
        assertThat(jdbc.queryForObject("SELECT active_ms FROM cardio_results WHERE timer_ms=1000", Long.class)).isEqualTo(1124L);
        assertThat(jdbc.update(automatic, 1000, 1000, false)).isOne();
        var before = tables.stream().map(table -> jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t ORDER BY 1", String.class)).toList();
        assertThat(latest.migrate().migrationsExecuted).isOne();
        latest.validate();
        for (int i = 0; i < tables.size(); i++) {
            assertThat(jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + tables.get(i) + " t ORDER BY 1", String.class))
                    .as(tables.get(i)).isEqualTo(before.get(i));
        }
        UUID id = jdbc.queryForObject("SELECT id FROM cardio_results WHERE timer_ms=1000", UUID.class);
        String update = "UPDATE cardio_results SET timer_ms=?, active_ms=?, corrected=? WHERE id=?";
        for (long[] valid : new long[][] {{1124,1000,0}, {1500,2000,0}, {1500,3000,1}, {59600,60000,0},
                {499,1000,1}, {0,86400000,1}, {86400001,1000,1}, {86400000,86400000,0}}) {
            assertThat(jdbc.update(update, valid[0], valid[1], valid[2] == 1, id)).isOne();
        }
        for (long[] invalid : new long[][] {{1124,1124,0}, {1500,1500,0}, {1500,3124,1}, {499,0,0},
                {499,499,0}, {1500,3000,0}, {86400001,86400000,0}, {0,86401000,1}}) {
            assertThatThrownBy(() -> jdbc.update(update, invalid[0], invalid[1], invalid[2] == 1, id))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void v52GuardsLegacyRowsAndV53PreservesExistingDataAndAddsVideoUsage() {
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(source).target("51").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID user = UUID.randomUUID(), legacy = UUID.randomUUID(), standard = UUID.randomUUID(), routine = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id) VALUES (?)", user);
        jdbc.update("INSERT INTO exercise_definitions(id,user_id,data_generation,name) VALUES (?,?,0,'preserve')", legacy, user);
        jdbc.update("INSERT INTO exercise_gif_access(user_id) VALUES (?)", user);
        jdbc.update("INSERT INTO standard_exercise(id,name) VALUES (?,'standard')", standard);
        jdbc.update("""
                INSERT INTO exercise_source(source_system,source_exercise_id,standard_exercise_id,original_name)
                VALUES ('EXERCISEDB_V1','Test123',?,'source')
                """, standard);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'plan',now(),now())", routine, user);
        var preservedTables = List.of("users", "routines", "standard_exercise", "exercise_source",
                "exercise_gif_access", "cardio_activity_catalog", "flyway_schema_history");
        var rows = preservedTables.stream()
                .map(table -> jdbc.queryForList("SELECT * FROM " + table + (table.equals("flyway_schema_history") ? " ORDER BY installed_rank" : " ORDER BY 1,2")))
                .toList();
        var latest = Flyway.configure().dataSource(source).target("52").load();
        assertThatThrownBy(latest::migrate).hasMessageContaining("V52 requires an empty exercise_definitions table");
        assertThat(jdbc.queryForObject("SELECT name FROM exercise_definitions WHERE id=?", String.class, legacy)).isEqualTo("preserve");
        assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("51");

        jdbc.update("DELETE FROM exercise_definitions WHERE id=?", legacy);
        assertThat(latest.migrate().migrationsExecuted).isOne();
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.exercise_definitions')::text", String.class)).isNull();
        var v52History = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
        assertThat(v52History.subList(0, 51)).isEqualTo(rows.getLast());

        var v53 = Flyway.configure().dataSource(source).target("53").load();
        assertThat(v53.migrate().migrationsExecuted).isOne();
        v53.validate();
        assertThat(v53.info().current().getVersion().getVersion()).isEqualTo("53");
        for (int index = 0; index < preservedTables.size() - 1; index++) {
            assertThat(jdbc.queryForList("SELECT * FROM " + preservedTables.get(index) + " ORDER BY 1,2")).isEqualTo(rows.get(index));
        }
        assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE installed_rank <= 52 ORDER BY installed_rank"))
                .isEqualTo(v52History);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_video_usage", Integer.class)).isZero();
        jdbc.update("INSERT INTO exercise_video_usage(user_id) VALUES (?)", user);
        assertThat(jdbc.queryForMap("SELECT daily_attempts, monthly_attempts FROM exercise_video_usage WHERE user_id=?", user))
                .containsEntry("daily_attempts", 0).containsEntry("monthly_attempts", 0);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO exercise_video_usage(user_id) VALUES (?)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rebuildsV44LinksWithPrimaryPrecedenceAndKeepsTheFirstReviewedPosition() {
        var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(dataSource).target("44").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        UUID primary = UUID.randomUUID(), secondary = UUID.randomUUID();
        jdbc.update("INSERT INTO standard_exercise(id,name) VALUES (?,'primary merge'),(?,'secondary merge')", primary, secondary);
        String root = "d3200000-0000-4000-8000-";
        var triceps = UUID.fromString(root + "000000000023");
        var lateral = UUID.fromString(root + "000000000024");
        var medial = UUID.fromString(root + "000000000025");
        var chest = UUID.fromString(root + "000000000001");
        jdbc.update("""
                INSERT INTO exercise_muscle VALUES (?,?,'PRIMARY',1),(?,?,'PRIMARY',2),(?,?,'SECONDARY',NULL),
                    (?,?,'SECONDARY',NULL),(?,?,'SECONDARY',NULL)
                """, primary, lateral, primary, chest, primary, medial, secondary, lateral, secondary, medial);
        assertThat(Flyway.configure().dataSource(dataSource).target("45").load().migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT muscle_id FROM exercise_muscle WHERE standard_exercise_id=? ORDER BY primary_order",
                UUID.class, primary)).containsExactly(triceps, chest);
        assertThat(jdbc.queryForList("SELECT role FROM exercise_muscle WHERE standard_exercise_id=? AND muscle_id=?",
                String.class, secondary, triceps)).containsExactly("SECONDARY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM muscle WHERE id IN (?,?)", Integer.class, lateral, medial)).isZero();
    }

    @Test
    void addsExplicitReviewedRegionWithoutInferringOrRewritingExistingClassification() {
        var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(dataSource).target("42").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        UUID exercise = UUID.randomUUID();
        UUID first = UUID.fromString("d3200000-0000-4000-8000-000000000001");
        jdbc.update("""
                INSERT INTO standard_exercise(id,name,ppl_split,front_back_split,splits_reviewed,muscle_targets_reviewed)
                VALUES (?,'reviewed exercise','PUSH','FRONT',true,true)
                """, exercise);
        jdbc.update("INSERT INTO exercise_muscle VALUES (?,?,'PRIMARY',1)", exercise, first);
        var history = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var original = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);
        var flyway = Flyway.configure().dataSource(dataSource).target("43").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(flyway.info().current().getVersion().toString()).isEqualTo("43");
        assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise))
                .containsAllEntriesOf(original).containsEntry("reviewed_region_code", null);
        assertThat(jdbc.queryForObject("SELECT muscle_id FROM exercise_muscle WHERE standard_exercise_id=? AND primary_order=1",
                UUID.class, exercise)).isEqualTo(first);
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=42 ORDER BY installed_rank"))
                .isEqualTo(history);
        flyway.validate();
    }

	@Test
	void migratesEmptyDatabaseOnceAndPreservesUsersAcrossRestart() throws Exception {
		try (var connection = DriverManager.getConnection(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
			 var statement = connection.createStatement();
			 var tables = statement.executeQuery(
					 "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'")) {
			assertThat(tables.next()).isTrue();
			assertThat(tables.getInt(1)).isZero();
		}

		var userId = UUID.randomUUID();
		List<java.util.Map<String, Object>> history;
		try (var context = startApplication(WebApplicationType.NONE)) {
			var jdbc = context.getBean(JdbcTemplate.class);
			var flyway = context.getBean(Flyway.class);
			assertThat(jdbc.queryForList("""
					SELECT table_name FROM information_schema.tables
					WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name
					""", String.class)).containsExactly(
					"account_login_boundary", "account_notice_reads", "account_signup_documents", "admin_activity", "admin_delete_receipt",
					"admin_demo_reset", "admin_demo_worker", "admin_invitation", "auth_device_sessions", "auth_identities",
					"cardio_activity_catalog", "cardio_results", "daily_training_assessments", "deload_analysis_versions", "deload_periods",
					"deload_policies", "deload_routines", "deload_temporary_plans", "deload_weekly_assessments", "email_key_configuration",
					"email_otp_challenges", "email_otp_limits", "email_otp_login_claims", "email_otp_rate_limits", "exercise_alias",
					"exercise_combination_memo_writers", "exercise_combination_memos", "exercise_db_v1_candidate", "exercise_muscle",
					"exercise_source", "exercise_video_access", "exercise_video_grant_guard", "exercise_video_usage", "flyway_schema_history",
					"google_identity_change_versions", "google_signup_attempts", "manufacturer", "muscle", "notices", "performed_sets", "progress_change_events",
					"public_demo_baseline", "record_change_events", "recovery_binding", "recovery_receipts",
					"routine_cardio_placements", "routine_plan_history", "routine_weight_placements", "routines", "session_exercises",
					"session_weight_approval_requests", "spring_session", "spring_session_attributes", "standard_exercise", "support_inquiries",
					"user_guide_states", "user_manufacturer_preferences", "user_selected_manufacturers", "user_workout_settings",
					"users", "weekly_schedule_presets", "weekly_schedule_state", "weekly_schedule_versions", "workout_assessment_benchmarks",
					"workout_calendar_control", "workout_sessions");
			assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
			assertThat(flyway.info().current().getVersion().toString()).isEqualTo("89");
			assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_video_access", Integer.class)).isZero();
			assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
			assertThat(flyway.getConfiguration().isBaselineOnMigrate()).isFalse();
			flyway.validate();
			history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
			assertThat(history).hasSize(89);
			assertThat(history.get(57)).containsEntry("version", "58")
					.containsEntry("script", "V58__store_variable_rest_intervals.sql").containsEntry("success", true);
			assertThat(history.get(58)).containsEntry("version", "59")
					.containsEntry("script", "V59__add_device_execution_environment.sql").containsEntry("success", true);
			assertThat(history.get(59)).containsEntry("version", "60")
					.containsEntry("script", "V60__record_routine_import_requests.sql").containsEntry("success", true);
			assertThat(history.get(60)).containsEntry("version", "61")
					.containsEntry("script", "V61__initialize_workout_generations.sql").containsEntry("success", true);
			assertThat(history.get(61)).containsEntry("version", "62")
					.containsEntry("script", "V62__fence_pending_logins_on_account_withdrawal.sql").containsEntry("success", true);
			assertThat(history.get(62)).containsEntry("version", "63")
					.containsEntry("script", "V63__add_exercise_load_semantics.sql").containsEntry("success", true);
			assertThat(history.get(63)).containsEntry("version", "64")
					.containsEntry("script", "V64__add_stairs_cardio_activity.sql").containsEntry("success", true);
			assertThat(jdbc.queryForMap("SELECT id, category, name, kind, active FROM cardio_activity_catalog WHERE kind=\'STAIRS\'"))
					.containsEntry("id", UUID.fromString("ca000000-0000-4000-8000-000000000009")).containsEntry("category", "WALKING")
					.containsEntry("name", "계단").containsEntry("active", true);
			assertThat(history.get(65)).containsEntry("version", "66").containsEntry("script", "V66__add_manufacturer_preferences.sql").containsEntry("success", true);
			assertThat(history.get(66)).containsEntry("version", "67").containsEntry("script", "V67__add_manufacturer_english_name.sql").containsEntry("success", true);
			assertThat(history.get(67)).containsEntry("version", "68").containsEntry("script", "V68__deload_completion_notice.sql").containsEntry("success", true);
			assertThat(history.get(68)).containsEntry("version", "69").containsEntry("script", "V69__deload_manual_return.sql").containsEntry("success", true);
			assertThat(history.get(70)).containsEntry("version", "71").containsEntry("script", "V71__separate_deload_routines_and_assignments.sql").containsEntry("success", true);
			assertThat(history.get(71)).containsEntry("version", "72").containsEntry("script", "V72__protect_authentication_email_addresses.sql").containsEntry("success", true);
			assertThat(history.get(72)).containsEntry("version", "73").containsEntry("script", "V73__preserve_delayed_deload_cancellation_protection.sql").containsEntry("success", true);
			assertThat(history.get(74)).containsEntry("version", "75").containsEntry("script", "V75__preserve_started_deload_origins_during_swaps.sql").containsEntry("success", true);
			assertThat(history.getLast()).containsEntry("version", "89").containsEntry("script", "V89__add_support_inquiries.sql").containsEntry("success", true);
			assertThat(history.get(87)).containsEntry("version", "88").containsEntry("script", "V88__create_user_guide_states.sql").containsEntry("success", true);
			assertThat(history.get(86)).containsEntry("version", "87").containsEntry("success", true);
			assertThat(history.get(51)).containsEntry("version", "52")
					.containsEntry("script", "V52__drop_unused_exercise_definitions.sql").containsEntry("success", true);
			assertThat(history.get(33)).containsEntry("version", "34")
					.containsEntry("script", "V34__stage_exercisedb_v1_candidates.sql").containsEntry("success", true);
			assertThat(history.get(32)).containsEntry("version", "33")
					.containsEntry("script", "V33__link_standard_cardio_exercises.sql").containsEntry("success", true);
			assertThat(history.get(31)).containsEntry("version", "32")
					.containsEntry("script", "V32__expand_standard_exercise_catalog.sql").containsEntry("success", true);
			assertThat(history.get(30)).containsEntry("version", "31")
					.containsEntry("script", "V31__add_weekly_schedule_preset_name.sql").containsEntry("success", true);
			assertThat(history.get(29)).containsEntry("version", "30")
					.containsEntry("script", "V30__create_weekly_schedule_presets.sql").containsEntry("success", true);
            assertThat(history.get(25)).containsEntry("version", "26").containsEntry("script", "V26__add_excluded_deload_weekly_assessments.sql").containsEntry("success", true);
            assertThat(history.get(21)).containsEntry("version", "22").containsEntry("script", "V22__add_bodyweight_additional_load.sql").containsEntry("success", true);
            assertThat(history.get(20)).containsEntry("version", "21").containsEntry("script", "V21__add_actual_cardio_measurements.sql").containsEntry("success", true);
			assertThat(history.get(19)).containsEntry("version", "20").containsEntry("script", "V20__allow_immediate_first_weekly_schedule.sql").containsEntry("success", true);
			assertThat(history.get(18)).containsEntry("version", "19").containsEntry("script", "V19__add_weekly_schedule_and_routine_plan_history.sql").containsEntry("success", true);
			assertThat(history.get(17)).containsEntry("version", "18")
					.containsEntry("script", "V18__add_standard_exercise_joint_type.sql").containsEntry("success", true);
			assertThat(history.getFirst()).containsEntry("version", "1")
					.containsEntry("script", "V1__create_users.sql").containsEntry("success", true);
			assertThat(history.get(1)).containsEntry("version", "2")
					.containsEntry("script", "V2__create_account_provisioning.sql").containsEntry("success", true);
			assertThat(history.get(2)).containsEntry("version", "3")
					.containsEntry("script", "V3__create_spring_session.sql").containsEntry("success", true);
			assertThat(history.get(3)).containsEntry("version", "4")
					.containsEntry("script", "V4__create_email_otp.sql").containsEntry("success", true);
			assertThat(history.get(4)).containsEntry("version", "5")
					.containsEntry("script", "V5__add_email_reauthentication.sql").containsEntry("success", true);
			assertThat(history.get(5)).containsEntry("version","6").containsEntry("script","V6__add_reauthentication_emails.sql").containsEntry("success",true);
			assertThat(history.get(6)).containsEntry("version","7").containsEntry("script","V7__preserve_retired_email_otp_identity_references.sql").containsEntry("success",true);
			assertThat(history.get(7)).containsEntry("version","8").containsEntry("script","V8__preserve_google_unlink_references.sql").containsEntry("success",true);
			assertThat(history.get(8)).containsEntry("version","9").containsEntry("script","V9__add_workout_write_foundation.sql").containsEntry("success",true);
			assertThat(history.get(9)).containsEntry("version","10").containsEntry("script","V10__remove_obsolete_workout_command_storage.sql").containsEntry("success",true);
			assertThat(history.get(10)).containsEntry("version","11").containsEntry("script","V11__create_routine_management.sql").containsEntry("success",true);
			assertThat(history.get(13)).containsEntry("version","14").containsEntry("script","V14__add_workout_session_closure.sql").containsEntry("success",true);
			assertThat(history.get(14)).containsEntry("version","15").containsEntry("script","V15__add_closed_workout_record_edits.sql").containsEntry("success",true);
			assertThat(history.get(15)).containsEntry("version","16").containsEntry("script","V16__create_standard_exercise_catalog.sql").containsEntry("success",true);
			assertThat(history.get(12)).containsEntry("version","13").containsEntry("script","V13__add_workout_snapshots.sql").containsEntry("success",true);
			assertThat(history.get(11)).containsEntry("version","12").containsEntry("script","V12__create_workout_sessions.sql").containsEntry("success",true);
            com.overload.testfixture.EmailOtpFixtures.insertMember(context,userId);
			var user = jdbc.queryForMap("SELECT * FROM users WHERE id = ?", userId);
			assertThat(user).containsEntry("id", userId).containsEntry("data_generation", 0L)
					.containsEntry("nickname", null);
			assertThat(jdbc.queryForObject("SELECT created_at FROM users WHERE id = ?",
					OffsetDateTime.class, userId)).isNotNull();
			assertThat(jdbc.queryForObject("SELECT created_at = updated_at FROM users WHERE id = ?",
					Boolean.class, userId)).isTrue();
		}

		try (var context = startApplication(WebApplicationType.NONE)) {
			var jdbc = context.getBean(JdbcTemplate.class);
			assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank"))
					.isEqualTo(history);
			assertThat(jdbc.queryForObject("SELECT id FROM users", UUID.class)).isEqualTo(userId);
			assertThat(context.getBean(Flyway.class).migrate().migrationsExecuted).isZero();
		}
	}

    @Test void v29PreservesV28OriginsVersionsAndMigrationChecksums() {
        var source=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("28").load();
        source.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
            database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        var owner=UUID.randomUUID();
        var period=UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,created_at,updated_at) VALUES (?,'2026-10-01T00:00:00Z','2026-10-01T00:00:00Z')",owner);
        jdbc.update("""
            INSERT INTO deload_analysis_versions(user_id,data_generation,version,enabled,epoch,recorded_at,epoch_started_at,time_zone,reason)
            VALUES(?,0,0,true,0,'2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','UTC','ADOPTED_INITIAL')
            """,owner);
        jdbc.update("""
            INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,start_date,time_zone,
              status,version,method,split,source_snapshot,updated_at)
            VALUES(?,?,0,?,?,?,'2026-11-08T03:00:00Z','2026-11-08','UTC','ACTIVE',0,'REST','REST','{}','2026-11-08T03:00:00Z')
            """,period,owner,UUID.randomUUID(),"a".repeat(64),"b".repeat(64));
        var before=jdbc.queryForObject("SELECT to_jsonb(p)::text FROM deload_periods p WHERE id=?",String.class,period);
        var analysis=jdbc.queryForObject("SELECT to_jsonb(v)::text FROM deload_analysis_versions v WHERE user_id=?",String.class,owner);
        var checksums=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("29").load();
        assertThat(latest.migrate().migrationsExecuted).isOne();
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::int<=28 ORDER BY installed_rank")).isEqualTo(checksums);
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(p)-'end_reason'-'end_request_id')::text FROM deload_periods p WHERE id=?",String.class,period)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(v)-'completed_period_id')::text FROM deload_analysis_versions v WHERE user_id=?",String.class,owner)).isEqualTo(analysis);
        assertThatThrownBy(()->jdbc.update("""
            UPDATE deload_periods SET status='COMPLETED',version=1,closed_at=started_at,closed_date=start_date WHERE id=?
            """,period)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("""
            UPDATE deload_periods SET status='CANCELLED',version=1,closed_at=started_at,closed_date=start_date,
                end_reason='USER_CANCELLED',end_request_id=? WHERE id=?
            """,UUID.randomUUID(),period);
        assertThatThrownBy(()->jdbc.update("UPDATE deload_periods SET status='ACTIVE' WHERE id=?",period))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("""
            INSERT INTO deload_analysis_versions(user_id,data_generation,version,enabled,epoch,recorded_at,epoch_started_at,time_zone,reason,completed_period_id)
            VALUES(?,0,1,true,1,'2026-11-08T03:00:00Z','2026-11-08T03:00:00Z','UTC','DELOAD_COMPLETED',?)
            """,owner,period)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        latest.validate();
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    @Test void v28ExtendsSourceWithoutRewritingNormalSessionsInitialJsonOrV27PeriodOrigins() {
        var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("27").load();old.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        UUID owner=UUID.randomUUID(),routine=UUID.randomUUID(),device=UUID.randomUUID();jdbc.update("INSERT INTO users(id,created_at,updated_at) VALUES (?,now(),now())",owner);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'preserve V28',now(),now())",routine,owner);
        jdbc.update("INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash,last_workout_synced_at,created_at,updated_at) VALUES (?,?,0,?,'2026-11-01T00:00:00Z','2026-11-01','UTC',?,?,'{\"schemaVersion\":2,\"routineName\":\"immutable Ω\"}','{\"schemaVersion\":2}',?,'2026-11-01T00:00:00Z',now(),now())",UUID.randomUUID(),owner,routine,device,device,"d".repeat(64));
        UUID period=UUID.randomUUID();jdbc.update("INSERT INTO deload_periods(id,user_id,data_generation,request_id,request_hash,source_hash,started_at,start_date,time_zone,status,version,method,split,source_snapshot,updated_at) VALUES (?,?,0,?,?,?,'2026-11-08T00:00:00Z','2026-11-08','UTC','ACTIVE',0,'KEEP','ORIGINAL','{\"saved\":true}',now())",period,owner,UUID.randomUUID(),"a".repeat(64),"b".repeat(64));
        jdbc.update("INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan) VALUES (?,?,0,?,0,'2026-11-08',?::jsonb)",UUID.randomUUID(),owner,period,"{\"label\":\"saved V27 plan\",\"date\":\"2026-11-08\",\"weights\":[{\"original\":{\"initialWeightKg\":\"60\",\"approvedWeightKg\":\"60\",\"setCount\":3},\"weightKg\":\"50\",\"setCount\":2,\"minReps\":5,\"maxReps\":8}],\"cardio\":[]}");
        var tables=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name<>'flyway_schema_history' ORDER BY table_name",String.class);var before=new HashMap<String,List<String>>();for(var table:tables)before.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));
        var checksums=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("28").load();assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        for(var table:tables){var added=table.equals("workout_sessions")?List.of("first_deload_activity_at","abandoned_at"):table.equals("deload_periods")?List.of("current_method","current_split","last_change_id","last_change_hash"):table.equals("deload_temporary_plans")?List.of("current_plan","deleted_at","live_date"):List.<String>of();var value="to_jsonb(t)";for(var col:added)value+="-'"+col+"'";assertThat(jdbc.queryForList("SELECT ("+value+")::text FROM "+table+" t ORDER BY ("+value+")::text",String.class)).as(table).isEqualTo(before.get(table));}
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::integer<=27 ORDER BY installed_rank")).isEqualTo(checksums);latest.validate();assertThat(latest.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT current_plan->'weights'->0->>'initialWeightKg' FROM deload_temporary_plans WHERE period_id=?",String.class,period)).isEqualTo("50");
        assertThat(jdbc.queryForObject("SELECT current_plan->'weights'->0->>'approvedWeightKg' FROM deload_temporary_plans WHERE period_id=?",String.class,period)).isNull();
        assertThatThrownBy(()->jdbc.update("UPDATE workout_sessions SET source_routine_id=NULL WHERE user_id=?",owner)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void v27AddsPeriodSchemaWithoutChangingExistingV26FactsOrChecksums() {
        var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("26").load();old.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        UUID owner=UUID.randomUUID(),routine=UUID.randomUUID(),device=UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,created_at,updated_at) VALUES (?,now(),now())",owner);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'preserve V27 Ω',now(),now())",routine,owner);
        jdbc.update("INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at) VALUES (?,?,0,?,'2026-11-01T00:00:00Z','2026-11-01','UTC',?,?,'{\"schemaVersion\":2}','{\"schemaVersion\":2}','2026-11-01T00:00:00Z',now(),now())",UUID.randomUUID(),owner,routine,device,device);
        var tables=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name<>'flyway_schema_history' ORDER BY table_name",String.class);var before=new java.util.HashMap<String,List<String>>();
        for(var table:tables)before.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));
        var checksums=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("27").load();assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        for(var table:tables) {String value=table.equals("workout_sessions")?"(to_jsonb(t)-'deload_period_id'-'deload_plan_id')":"to_jsonb(t)";assertThat(jdbc.queryForList("SELECT "+value+"::text FROM "+table+" t ORDER BY "+value+"::text",String.class)).as(table).isEqualTo(before.get(table));}
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::integer<=26 ORDER BY installed_rank")).isEqualTo(checksums);latest.validate();assertThat(latest.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_periods",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_temporary_plans",Integer.class)).isZero();
    }
    @Test void v26AddsExcludedStateWithoutRewritingAnyV25RowsOrChecksums() {
        var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("25").load();old.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        var owner=UUID.randomUUID();jdbc.update("INSERT INTO users(id,created_at,updated_at) VALUES (?,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z')",owner);
        var routine=UUID.randomUUID();var device=UUID.randomUUID();
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'preserve V26 Ω',now(),now())",routine,owner);
        jdbc.update("""
            INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,
                initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash,last_workout_synced_at,created_at,updated_at)
            VALUES(?,?,0,?,'2026-02-01T00:00:00Z','2026-02-01','UTC',?,?,
                '{"schemaVersion":2,"routineName":"preserve V26 Ω","weightExercises":[],"cardioActivities":[]}',
                '{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',?,'2026-02-01T00:00:00Z',now(),now())
            """,UUID.randomUUID(),owner,routine,device,device,"c".repeat(64));
        jdbc.update("""
            INSERT INTO deload_analysis_versions(user_id,data_generation,version,enabled,epoch,recorded_at,epoch_started_at,time_zone,reason)
            VALUES (?,0,0,true,0,'2026-11-02T00:00:00Z','2026-11-02T00:00:00Z','UTC','ADOPTED_INITIAL')
            """,owner);
        jdbc.update("""
            INSERT INTO deload_weekly_assessments(user_id,data_generation,epoch,week_start,status,e_numerator,e_denominator,n,operation,contribution_numerator,contribution_denominator,rule_version,revision,input_revision,confirmed_at,updated_at)
            VALUES (?,0,0,'2026-11-02','CONFIRMED',2,1,2,'ADD',1,1,1,3,'existing-add',now(),now()),
                   (?,0,0,'2026-11-09','CONFIRMED',1,1,1,'RESET',0,1,1,4,'existing-reset',now(),now()),
                   (?,0,0,'2026-11-16','PENDING',NULL,NULL,NULL,NULL,NULL,NULL,1,5,'existing-pending',NULL,now())
            """,owner,owner,owner);
        var tables=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name<>'flyway_schema_history' ORDER BY table_name",String.class);
        var before=new java.util.HashMap<String,List<String>>();
        for(var table:tables)before.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));
        var checksums=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("26").load();assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        for(var table:tables)assertThat(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class)).as(table).isEqualTo(before.get(table));
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::integer<=25 ORDER BY installed_rank")).isEqualTo(checksums);
        latest.validate();assertThat(latest.migrate().migrationsExecuted).isZero();
        jdbc.update("UPDATE deload_weekly_assessments SET status='EXCLUDED',e_numerator=NULL,e_denominator=NULL,n=NULL,operation=NULL,contribution_numerator=NULL,contribution_denominator=NULL,confirmed_at=now(),updated_at=now() WHERE user_id=? AND week_start='2026-11-02'",owner);
        for(var bad:List.of("e_numerator=0","e_denominator=1","n=0","operation='RESET'","contribution_numerator=0","contribution_denominator=1","confirmed_at=NULL","confirmed_at='infinity'","confirmed_at=updated_at+interval '1 hour'","status='OTHER'"))
            assertThatThrownBy(()->jdbc.update("UPDATE deload_weekly_assessments SET "+bad+" WHERE user_id=? AND week_start='2026-11-02'",owner)).as(bad).isInstanceOf(DataIntegrityViolationException.class);
        // The old CONFIRMED arithmetic constraints remain intact after the new branch is introduced.
        assertThatThrownBy(()->jdbc.update("UPDATE deload_weekly_assessments SET contribution_numerator=1 WHERE user_id=? AND week_start='2026-11-09'",owner)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM deload_weekly_assessments WHERE user_id=? AND week_start='2026-11-02'",String.class,owner)).isEqualTo("EXCLUDED");
    }
    @Test void v24ThroughV30PreservesWorkoutOriginsAndLeavesExistingAccountsUnadopted() {
        var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("24").load();old.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        UUID user=UUID.randomUUID(),routine=UUID.randomUUID(),session=UUID.randomUUID(),device=UUID.randomUUID();
        UUID item=UUID.randomUUID(),placement=UUID.randomUUID(),approval=UUID.randomUUID(),performed=UUID.randomUUID();
        UUID exercise=com.overload.testfixture.CatalogFixtures.exercise(jdbc);
        jdbc.update("INSERT INTO users(id,nickname,created_at,updated_at) VALUES (?,'legacy','2026-01-01T00:00:00Z','2026-01-01T00:00:00Z')",user);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,version,created_at,updated_at) VALUES (?,?,0,'preserve',1,now(),now())",routine,user);
        jdbc.update("""
            INSERT INTO routine_weight_placements(id,user_id,data_generation,routine_id,standard_exercise_id,position,set_count,
                min_reps,max_reps,initial_weight,approved_weight,created_at,updated_at)
            VALUES (?,?,0,?,?,0,3,6,10,60,62.5,now(),now())
            """,placement,user,routine,exercise);
        var initial="""
            {"schemaVersion":2,"routineId":"%s","routineName":"preserve Ω","routineVersion":"0",
             "weightExercises":[{"sessionExerciseId":"%s","sourcePlacementId":"%s","standardExerciseId":"%s",
                 "exerciseName":"preserve Ω","setCount":3,"minReps":6,"maxReps":10,"initialWeightKg":"60","approvedWeightKg":"60"}],
             "cardioActivities":[]}
            """.formatted(routine,item,placement,exercise);
        var applied="""
            {"schemaVersion":2,"weightExercises":[{"sessionExerciseId":"%s","setCount":3,"minReps":6,"maxReps":10}],"cardioActivities":[]}
            """.formatted(item);
        jdbc.update("""
            INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,
                initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash,last_snapshot_saved_at,last_workout_synced_at,
                local_revision,writer_epoch,version,created_at,updated_at)
            VALUES(?,?,0,?,'2026-02-01T00:00:00Z','2026-02-01','UTC',?,?,?::jsonb,?::jsonb,?,
                '2026-02-01T00:05:00Z','2026-02-01T00:05:00Z',1,1,2,now(),now())
            """,session,user,routine,device,device,initial,applied,"b".repeat(64));
        jdbc.update("""
            INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id)
            VALUES (?,?,?,0,'WEIGHT',?)
            """,item,session,user,exercise);
        jdbc.update("""
            INSERT INTO session_weight_approval_requests(id,session_id,session_exercise_id,sequence,expected_routine_version,
                previous_weight,next_weight,occurred_at,status,routine_version_before,routine_version_after)
            VALUES (?,?,?,1,0,60,62.5,'2026-02-01T00:01:00Z','APPLIED',0,1)
            """,approval,session,item);
        jdbc.update("""
            INSERT INTO performed_sets(id,session_id,session_exercise_id,ordinal,weight,reps,completed_at,
                context_kind,approval_request_id,approval_state_at_recording,approved_weight_at_recording)
            VALUES (?,?,?,1,62.5,8,'2026-02-01T00:02:00Z','APPROVAL_REQUEST',?,'APPLIED',62.5)
            """,performed,session,item,approval);
        jdbc.update("""
            INSERT INTO progress_change_events(id,user_id,data_generation,routine_id,placement_id,routine_name,exercise_name,
                previous_weight,next_weight,occurred_at,recorded_at,source,session_id,session_exercise_id,approval_request_id)
            VALUES (?,?,0,?,?,'preserve','preserve Ω',60,62.5,'2026-02-01T00:01:00Z',now(),'WORKOUT',?,?,?)
            """,UUID.randomUUID(),user,routine,placement,session,item,approval);
        jdbc.update("""
            INSERT INTO record_change_events(id,session_id,record_kind,record_id,change_kind,before_value,after_value,recorded_at)
            VALUES (?,?,'SET',?,'CORRECTED','{"reps":9}','{"reps":8}',now())
            """,UUID.randomUUID(),session,performed);
        jdbc.update("""
            UPDATE workout_sessions SET status='FINISHED',ended_at='2026-02-01T00:05:00Z',closed_at='2026-02-01T00:05:00Z',
                completion_assessment_snapshot='{"schemaVersion":2,"preserved":true}' WHERE id=?
            """,session);
        var tables=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name<>'flyway_schema_history' ORDER BY table_name",String.class);
        var before=new java.util.HashMap<String,java.util.List<String>>();
        for(var table:tables)before.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));
        var history=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("25").load();assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        for(var table:tables)assertThat(jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class)).isEqualTo(before.get(table));
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=24 ORDER BY installed_rank")).isEqualTo(history);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_weekly_assessments",Integer.class)).isZero();
        assertThat(latest.migrate().migrationsExecuted).isZero();latest.validate();
        var finalSchema=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("30").load();
        assertThat(finalSchema.migrate().migrationsExecuted).isEqualTo(5);
        for(var table:tables) {
            var projected=table.equals("workout_sessions")
                ? "(to_jsonb(t)-'deload_period_id'-'deload_plan_id'-'first_deload_activity_at'-'abandoned_at')"
                : "to_jsonb(t)";
            assertThat(jdbc.queryForList("SELECT "+projected+"::text FROM "+table+" t ORDER BY "+projected+"::text",String.class))
                .as(table).isEqualTo(before.get(table));
        }
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=24 ORDER BY installed_rank")).isEqualTo(history);
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE installed_rank>24 ORDER BY installed_rank",String.class))
            .containsExactly("25","26","27","28","29","30");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_presets",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_state",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_weekly_assessments",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_periods",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_temporary_plans",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
            SELECT deload_period_id IS NULL AND deload_plan_id IS NULL AND first_deload_activity_at IS NULL AND abandoned_at IS NULL
            FROM workout_sessions WHERE id=?
            """,Boolean.class,session)).isTrue();
        finalSchema.validate();
        assertThat(finalSchema.migrate().migrationsExecuted).isZero();
    }
    @Test void v24PromotesLatestIntentWithoutRewritingLegacyReservationRows() {
        var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("23").load();old.migrate();
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        UUID user=UUID.randomUUID(),routine=UUID.randomUUID();jdbc.update("INSERT INTO users(id) VALUES (?)",user);
        jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'legacy',now(),now())",routine,user);
        jdbc.update("INSERT INTO weekly_schedule_versions VALUES (?,0,1,'2026-11-02T00:00:00Z','2026-11-02','Asia/Seoul','[]')",user);
        String latest="[{\"dayOfWeek\":2,\"routineId\":\""+routine+"\"}]";
        jdbc.update("INSERT INTO weekly_schedule_versions VALUES (?,0,2,'2026-11-06T00:00:00Z','2026-11-09','Asia/Seoul',?::jsonb)",user,latest);
        UUID session=UUID.randomUUID(),device=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,started_device_id,editor_device_id,
                initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash,last_workout_synced_at,created_at,updated_at)
            VALUES(?,?,0,?,'2026-11-02T14:59:00Z','2026-11-02','UTC',?,?,
                '{"schemaVersion":2,"routineName":"legacy Ω","weightExercises":[],"cardioActivities":[]}',
                '{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',?,'2026-11-02T14:59:00Z','2026-11-02T14:59:00Z','2026-11-02T14:59:00Z')
            """,session,user,routine,device,device,"a".repeat(64));
        var originalSession=jdbc.queryForObject("SELECT to_jsonb(s)::text FROM workout_sessions s WHERE id=?",String.class,session);
        var before=jdbc.queryForList("SELECT * FROM weekly_schedule_versions WHERE user_id=? ORDER BY version",user);
        var history=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("24").load().migrate();
        assertThat(jdbc.queryForList("SELECT * FROM weekly_schedule_versions WHERE user_id=? AND version<3 ORDER BY version",user)).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=23 ORDER BY installed_rank")).isEqualTo(history);
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(s)-'schedule_version_at_start')::text FROM workout_sessions s WHERE id=?",String.class,session)).isEqualTo(originalSession);
        assertThat(jdbc.queryForObject("SELECT schedule_version_at_start FROM workout_sessions WHERE id=?",Long.class,session)).isNull();
        assertThat(jdbc.queryForObject("SELECT baseline_version FROM workout_calendar_control WHERE user_id=?",Long.class,user)).isEqualTo(3L);
        var promoted=jdbc.queryForMap("SELECT * FROM weekly_schedule_versions WHERE user_id=? AND version=3",user);
        assertThat(promoted.get("assignments").toString()).contains(routine.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions WHERE user_id=?",Integer.class,user)).isEqualTo(3);
        assertThatThrownBy(()->jdbc.update("UPDATE weekly_schedule_versions SET assignments='[]' WHERE user_id=? AND version=2",user)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT version FROM weekly_schedule_versions WHERE user_id=? AND version>=(SELECT baseline_version FROM workout_calendar_control WHERE user_id=?) ORDER BY version DESC LIMIT 1",Long.class,user,user)).isEqualTo(3L);
    }

	@Test
	void upgradesV1WithoutChangingExistingUsersOrApplyingSeedAtStartup() throws Exception {
		var v1 = Flyway.configure().dataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.target("1").load();
		v1.migrate();
		var existingUser = UUID.randomUUID();
		try (var connection = DriverManager.getConnection(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
			 var statement = connection.prepareStatement(
					 "INSERT INTO users (id, nickname, data_generation) VALUES (?, 'existing', 7)")) {
			statement.setObject(1, existingUser);
			statement.executeUpdate();
		}
		try (var context = startApplication(WebApplicationType.NONE, "86")) {
			var jdbc = context.getBean(JdbcTemplate.class);
			assertThat(jdbc.queryForMap("SELECT id, nickname, data_generation FROM users"))
					.containsEntry("id", existingUser).containsEntry("nickname", "existing")
					.containsEntry("data_generation", 7L);
			assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version = '1'",
					Integer.class)).isEqualTo(1980645960);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities", Integer.class)).isZero();
			assertThat(jdbc.queryForObject("SELECT to_regclass('public.exercise_definitions')::text", String.class)).isNull();
			assertThat(jdbc.queryForObject("SELECT count(*) FROM user_workout_settings", Integer.class)).isZero();
			assertThat(context.getBean(Flyway.class).migrate().migrationsExecuted).isZero();
		}
	}

	@Test
	void upgradesV2WithBothExistingMigrationChecksumsAndUserDataPreserved() {
		var v2 = Flyway.configure().dataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.target("2").load();
		v2.migrate();
		var checksums = java.util.Arrays.stream(v2.info().applied()).map(info -> info.getChecksum()).toList();
		try (var context = startApplication(WebApplicationType.NONE)) {
			var latest = context.getBean(Flyway.class);
			assertThat(latest.info().current().getVersion().toString()).isEqualTo("89");
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(2).map(info -> info.getChecksum()).toList())
					.isEqualTo(checksums);
			assertThat(latest.migrate().migrationsExecuted).isZero();
		}
	}

	@Test
	void v31PreservesExistingPresetDataAndStoresNamesAcrossRestart() {
		var v30 = Flyway.configure().dataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword()).target("30").load();
		v30.migrate();
		var jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		UUID owner = UUID.randomUUID(), preset = UUID.randomUUID(), routine = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id,created_at,updated_at) VALUES (?,now(),now())", owner);
		jdbc.update("""
				INSERT INTO weekly_schedule_presets(user_id,data_generation,id,display_order,preset_version,rotation_included,assignments)
				VALUES (?,0,?,1,3,true,?::jsonb)
				""", owner, preset, "[{\"dayOfWeek\":2,\"routineId\":\"" + routine + "\"}]");
		jdbc.update("""
				INSERT INTO weekly_schedule_state(user_id,data_generation,active_preset_id,state_version,auto_enabled,next_rotation_at)
				VALUES (?,0,?,4,true,'2026-11-23T00:00:00Z')
				""", owner, preset);
		var original = jdbc.queryForMap("SELECT * FROM weekly_schedule_presets WHERE id=?", preset);
		var state = jdbc.queryForMap("SELECT * FROM weekly_schedule_state WHERE user_id=?", owner);
		var checksums = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
		try (var context = startApplication(WebApplicationType.NONE, "86")) {
			var migrated = context.getBean(JdbcTemplate.class);
			var withName = migrated.queryForMap("SELECT * FROM weekly_schedule_presets WHERE id=?", preset);
			assertThat(withName).containsEntry("name", null);
			withName.remove("name");
			assertThat(withName).isEqualTo(original);
			assertThat(migrated.queryForMap("SELECT * FROM weekly_schedule_state WHERE user_id=?", owner)).isEqualTo(state);
			assertThat(migrated.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=30 ORDER BY installed_rank"))
					.isEqualTo(checksums);
			migrated.update("UPDATE weekly_schedule_presets SET name=? WHERE id=?", "지속되는 일정", preset);
		}
		try (var context = startApplication(WebApplicationType.NONE, "86")) {
			assertThat(context.getBean(JdbcTemplate.class).queryForObject("SELECT name FROM weekly_schedule_presets WHERE id=?", String.class, preset))
					.isEqualTo("지속되는 일정");
			assertThat(context.getBean(Flyway.class).migrate().migrationsExecuted).isZero();
		}
	}

	@Test
	void v32SeedsStableMusclesAndPreservesExistingCatalogIdentityAndRoles() {
		var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(dataSource).target("31").load().migrate();
		var jdbc = new JdbcTemplate(dataSource);
		UUID exercise = new UUID(0, 1), first = new UUID(0, 2), second = new UUID(0, 3), secondary = new UUID(0, 4);
		UUID manufacturer = new UUID(0, 5);
		jdbc.update("INSERT INTO standard_exercise(id,name,joint_type) VALUES (?,'기존 운동','COMPOUND')", exercise);
		jdbc.update("INSERT INTO exercise_alias VALUES (?,'Old lift','old lift')", exercise);
		jdbc.update("INSERT INTO manufacturer(id,name) VALUES (?,'기존 제조사')", manufacturer);
		jdbc.update("INSERT INTO muscle(id,group_code,name) VALUES (?,'BACK','기존1'),(?,'BACK','기존2'),(?,'BACK','기존3')",
				first, second, secondary);
		jdbc.update("INSERT INTO exercise_muscle VALUES (?,?,'PRIMARY'),(?,?,'SECONDARY'),(?,?,'PRIMARY')",
				exercise, second, exercise, secondary, exercise, first);
		var oldExercise = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);
		var oldChecksums = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");

		var latest = Flyway.configure().dataSource(dataSource).target("32").load();
		assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
		latest.validate();
		assertThat(latest.migrate().migrationsExecuted).isZero();
		assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=31 ORDER BY installed_rank"))
				.isEqualTo(oldChecksums);
		assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise))
				.containsAllEntriesOf(oldExercise).containsEntry("exercise_type", "WEIGHT").containsEntry("record_method", "SETS_REPS")
				.containsEntry("muscle_targets_reviewed", false).containsEntry("splits_reviewed", false);
		assertThat(jdbc.queryForObject("SELECT alias FROM exercise_alias WHERE standard_exercise_id=?", String.class, exercise))
				.isEqualTo("Old lift");
		assertThat(jdbc.queryForObject("SELECT name FROM manufacturer WHERE id=?", String.class, manufacturer)).isEqualTo("기존 제조사");
		assertThat(jdbc.queryForList("SELECT primary_order FROM exercise_muscle WHERE standard_exercise_id=? ORDER BY muscle_id",
				Integer.class, exercise)).containsExactly(1, 2, null);
		assertThat(jdbc.queryForList("SELECT role FROM exercise_muscle WHERE standard_exercise_id=? ORDER BY muscle_id",
				String.class, exercise)).containsExactly("PRIMARY", "PRIMARY", "SECONDARY");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_source", Integer.class)).isZero();

		var expectedNames = java.util.Map.of(
                "CHEST", List.of("대흉근 상부", "대흉근 중부", "대흉근 하부", "소흉근"),
                "BACK", List.of("광배근", "능형근", "상부승모근", "중부승모근", "하부승모근", "척추기립근", "대원근"),
                "SHOULDERS", List.of("전면삼각근", "측면삼각근", "후면삼각근", "극상근", "극하근", "소원근", "견갑하근", "전거근"),
                "ARMS", List.of("상완이두근", "상완근", "상완요골근", "상완삼두근 장두", "상완삼두근 외측두", "상완삼두근 내측두", "전완굴근군", "전완신근군"),
                "LEGS", List.of("대퇴사두근", "햄스트링", "대둔근", "중둔근", "소둔근", "내전근군", "비복근", "가자미근", "전경골근", "고관절 굴곡근군(장요근 중심)"),
                "CORE", List.of("복직근", "복사근군", "복횡근"));
		var seedRows = jdbc.queryForList("SELECT id, group_code, name FROM muscle WHERE id>? ORDER BY id", secondary);
		assertThat(seedRows).hasSize(40);
		for (var group : expectedNames.entrySet()) {
			assertThat(seedRows.stream().filter(row -> row.get("group_code").equals(group.getKey())).map(row -> row.get("name")))
					.containsExactlyElementsOf(group.getValue());
		}
		for (int index = 0; index < seedRows.size(); index++) {
			var expectedId = UUID.fromString("d3200000-0000-4000-8000-%012d".formatted(index + 1));
			assertThat(seedRows.get(index)).containsEntry("id", expectedId);
		}
		assertThat(jdbc.queryForMap("SELECT default_ppl_split,default_front_back_split FROM muscle WHERE name='대흉근 상부'"))
				.containsEntry("default_ppl_split", "PUSH").containsEntry("default_front_back_split", "FRONT");
		assertThat(jdbc.queryForMap("SELECT default_ppl_split,default_front_back_split FROM muscle WHERE name='고관절 굴곡근군(장요근 중심)'"))
				.containsEntry("default_ppl_split", "LEGS").containsEntry("default_front_back_split", null);
		assertThat(jdbc.queryForMap("SELECT default_ppl_split,default_front_back_split FROM muscle WHERE name='극하근'"))
				.containsEntry("default_ppl_split", null).containsEntry("default_front_back_split", null);
	}

	@Test
	void v33PreservesLegacyCardioSnapshotsAndAllowsNewLinkedIdentities() {
		var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(dataSource).target("32").load().migrate();
		var jdbc = new JdbcTemplate(dataSource);
		UUID user = UUID.randomUUID(), routine = UUID.randomUUID(), placement = UUID.randomUUID();
		UUID session = UUID.randomUUID(), exercise = UUID.randomUUID(), device = UUID.randomUUID();
		jdbc.update("INSERT INTO users(id) VALUES (?)", user);
		jdbc.update("INSERT INTO routines(id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,0,'routine',now(),now())", routine,user);
		jdbc.update("""
				INSERT INTO routine_cardio_placements(id,user_id,data_generation,routine_id,position,kind,name,target_seconds,activity_id,created_at,updated_at)
				VALUES (?,?,0,?,0,'TREADMILL','old treadmill',600,?,now(),now())
				""", placement,user,routine,com.overload.testfixture.CatalogFixtures.TREADMILL);
		jdbc.update("""
				INSERT INTO workout_sessions(id,user_id,data_generation,source_routine_id,started_at,workout_date,started_time_zone,
				    started_device_id,editor_device_id,initial_plan_snapshot,applied_plan_snapshot,last_workout_synced_at,created_at,updated_at)
				VALUES (?,?,0,?,'2026-11-01T10:00:00Z','2026-11-01','UTC',?,?,
				        '{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',
				        '{"schemaVersion":2,"weightExercises":[],"cardioActivities":[]}',now(),now(),now())
				""", session,user,routine,device,device);
		jdbc.update("INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind) VALUES (?,?,?,0,'CARDIO')", exercise,session,user);
		jdbc.update("UPDATE workout_sessions SET local_revision=1,last_snapshot_hash=?,last_snapshot_saved_at=now() WHERE id=?",
				"a".repeat(64), session);
		var before = jdbc.queryForMap("SELECT initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash FROM workout_sessions WHERE id=?",session);
		var oldPlacement = jdbc.queryForMap("SELECT * FROM routine_cardio_placements WHERE id=?",placement);
		var flyway = Flyway.configure().dataSource(dataSource).target("33").load();
		assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
		flyway.validate();
		assertThat(jdbc.queryForMap("SELECT initial_plan_snapshot,applied_plan_snapshot,last_snapshot_hash FROM workout_sessions WHERE id=?",session)).isEqualTo(before);
		assertThat(jdbc.queryForMap("SELECT * FROM routine_cardio_placements WHERE id=?",placement))
				.containsAllEntriesOf(oldPlacement).containsEntry("standard_exercise_id", null);
		assertThat(jdbc.queryForMap("SELECT standard_exercise_id,cardio_activity_id,cardio_kind FROM session_exercises WHERE id=?",exercise))
				.containsEntry("standard_exercise_id",null).containsEntry("cardio_activity_id",null).containsEntry("cardio_kind",null);
		var standard = UUID.randomUUID();
		var second = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO standard_exercise(id,name,exercise_type,record_method,cardio_activity_id)
				VALUES (?,'treadmill','CARDIO','CARDIO',?), (?,'interval','CARDIO','CARDIO',?)
				""", standard, com.overload.testfixture.CatalogFixtures.TREADMILL,
				second, com.overload.testfixture.CatalogFixtures.TREADMILL);
		assertThat(jdbc.queryForList("SELECT id FROM standard_exercise WHERE cardio_activity_id=?",UUID.class,
				com.overload.testfixture.CatalogFixtures.TREADMILL)).containsExactlyInAnyOrder(standard,second);
		assertThatThrownBy(() -> jdbc.update("UPDATE session_exercises SET standard_exercise_id=? WHERE id=?", standard, exercise))
				.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
		jdbc.update("""
				INSERT INTO session_exercises(id,session_id,user_id,data_generation,kind,standard_exercise_id,cardio_activity_id,cardio_kind,name_at_addition)
				VALUES (?,?,?,0,'CARDIO',?,?,'TREADMILL','treadmill')
				""", UUID.randomUUID(),session,user,standard,com.overload.testfixture.CatalogFixtures.TREADMILL);
	}

	@Test
	void v34AddsAnEmptyReviewQueueAndPreservesExistingSourceLinks() {
		var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
				database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(dataSource).target("33").load().migrate();
		var jdbc = new JdbcTemplate(dataSource);
		UUID exercise = UUID.randomUUID();
		jdbc.update("INSERT INTO standard_exercise(id,name,muscle_targets_reviewed,splits_reviewed) VALUES (?,'검수 완료',true,true)", exercise);
		jdbc.update("INSERT INTO exercise_source VALUES ('EXERCISEDB_V1','Case123',?,'Press','private-key')", exercise);
		var original = jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise);
		var links = jdbc.queryForList("SELECT * FROM exercise_source");
		var history = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
		var latest = Flyway.configure().dataSource(dataSource).target("34").load();
		assertThat(latest.migrate().migrationsExecuted).isOne();
		latest.validate();
		assertThat(jdbc.queryForMap("SELECT * FROM standard_exercise WHERE id=?", exercise)).isEqualTo(original);
		assertThat(jdbc.queryForList("SELECT * FROM exercise_source")).isEqualTo(links);
		assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE installed_rank<=33 ORDER BY installed_rank"))
				.isEqualTo(history);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_db_v1_candidate", Integer.class)).isZero();
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO exercise_db_v1_candidate(source_exercise_id,source_file_sha256,source_position,original,findings)
				VALUES ('Case123',?,1,'{"exerciseId":"case123"}','{}')
				""", "a".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void upgradesV3WithAllExistingChecksumsAndUserDataUnchanged() throws Exception {
		var old = Flyway.configure().dataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.target("3").load();
		old.migrate();
		var checksums = java.util.Arrays.stream(old.info().applied()).map(info -> info.getChecksum()).toList();
		var userId = UUID.randomUUID();
		try (var connection = DriverManager.getConnection(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
			 var insert = connection.prepareStatement("INSERT INTO users (id, data_generation) VALUES (?, 11)")) {
			insert.setObject(1, userId); insert.executeUpdate();
		}
		try (var context = startApplication(WebApplicationType.NONE, "86")) {
			var latest = context.getBean(Flyway.class);
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(3).map(info -> info.getChecksum()).toList())
					.isEqualTo(checksums);
			assertThat(context.getBean(JdbcTemplate.class).queryForObject("SELECT data_generation FROM users WHERE id = ?",
					Long.class, userId)).isEqualTo(11L);
			assertThat(latest.migrate().migrationsExecuted).isZero();
		}
	}

	@Test
	void upgradesV4PreservingLoginStateCountersSessionBytesAndAllPriorChecksums() {
		var old = Flyway.configure().dataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword()).target("4").load();
		old.migrate();
		var checksums = java.util.Arrays.stream(old.info().applied()).map(info -> info.getChecksum()).toList();
		var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
		var jdbc = new JdbcTemplate(dataSource);
		var user = UUID.randomUUID(); var identity = UUID.randomUUID(); var challenge = UUID.randomUUID();
		var primary = UUID.randomUUID().toString(); var session = UUID.randomUUID().toString(); var key = "a".repeat(64);
		jdbc.update("INSERT INTO users (id,nickname,data_generation) VALUES (?,'preserved',7)", user);
		jdbc.update("INSERT INTO auth_identities (id,user_id,provider,issuer,subject) VALUES (?,?,'email','overload:email','migration@example.test')", identity, user);
		jdbc.update("INSERT INTO exercise_definitions (id,user_id,data_generation,name) VALUES (?,?,7,'preserved')", UUID.randomUUID(), user);
		jdbc.update("INSERT INTO user_workout_settings (user_id,data_generation,rest_low_seconds,rest_medium_seconds,rest_high_seconds) VALUES (?,7,77,66,55)", user);
		jdbc.update("INSERT INTO email_otp_limits (email_key,purpose,last_issued_at,failed_attempts,failure_window_end) VALUES (?,'LOGIN',CURRENT_TIMESTAMP,3,CURRENT_TIMESTAMP+INTERVAL '30 minutes')", key);
		jdbc.update("""
				INSERT INTO email_otp_challenges (id,email_key,purpose,recipient,binding_hash,verifier,state,issued_at,expires_at,accepted_at,failed_attempts)
				VALUES (?,?,'LOGIN','migration@example.test',?,?,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '5 minutes',CURRENT_TIMESTAMP,2)
				""", challenge, key, "b".repeat(64), new byte[32]);
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id=?", challenge);
		jdbc.update("INSERT INTO email_otp_rate_limits VALUES (?,'LOGIN',CURRENT_TIMESTAMP,4)", "c".repeat(64));
		jdbc.update("INSERT INTO spring_session VALUES (?,?,1,2,60,9999999999999,?)", primary, session, user.toString());
		jdbc.update("INSERT INTO spring_session_attributes VALUES (?,'preserved',?)", primary, new byte[]{1,2,3});
		var tables = List.of("users", "auth_identities", "exercise_definitions", "user_workout_settings", "email_otp_limits", "email_otp_rate_limits", "spring_session");
		var snapshots = tables.stream().map(table -> legacyRows(jdbc, table)).toList();
		var bytes = jdbc.queryForObject("SELECT attribute_bytes FROM spring_session_attributes", byte[].class);
		{
			var latest = Flyway.configure().dataSource(dataSource).target("49").load();
			latest.migrate();
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(4).map(info -> info.getChecksum()).toList()).isEqualTo(checksums);
			assertThat(tables.stream().map(table -> legacyRows(jdbc, table)).toList()).isEqualTo(snapshots);
			assertThat(jdbc.queryForObject("SELECT attribute_bytes FROM spring_session_attributes", byte[].class)).isEqualTo(bytes);
			assertThat(jdbc.queryForMap("SELECT purpose,state,failed_attempts,reauth_user_id,reauth_identity_id FROM email_otp_challenges"))
					.containsEntry("purpose", "LOGIN").containsEntry("state", "ACTIVE").containsEntry("failed_attempts", 2)
					.containsEntry("reauth_user_id", null).containsEntry("reauth_identity_id", null);
			assertThat(latest.migrate().migrationsExecuted).isZero();
			assertThatThrownBy(() -> jdbc.update("UPDATE email_otp_challenges SET purpose='REAUTH' WHERE id=?", challenge))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
	}

	@Test
	void upgradesV5BackfillingOnlyUnambiguousRetainedOtpProofWithoutChangingPriorData() throws Exception {
		var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("5").load();old.migrate();
		var checksums=java.util.Arrays.stream(old.info().applied()).map(info->info.getChecksum()).toList();
		var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
		var proven=UUID.randomUUID();var bare=UUID.randomUUID();var google=UUID.randomUUID();var ambiguous=UUID.randomUUID();
		for(var user:List.of(proven,bare,google,ambiguous)){jdbc.update("INSERT INTO users(id,nickname,data_generation) VALUES (?,'preserved',7)",user);}
		var provenId=legacyIdentity(jdbc,proven,"proof@example.test");legacyIdentity(jdbc,bare,"unproven@example.test");
		jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com','legacy-google-sub')",UUID.randomUUID(),google);
		var one=legacyIdentity(jdbc,ambiguous,"first@example.test");var two=legacyIdentity(jdbc,ambiguous,"second@example.test");
		legacyProof(jdbc,proven,provenId,"proof@example.test","LOGIN");legacyProof(jdbc,proven,provenId,"proof@example.test","REAUTH");
		legacyProof(jdbc,ambiguous,one,"first@example.test","LOGIN");legacyProof(jdbc,ambiguous,two,"second@example.test","LOGIN");
		var oldKey=legacyHash("email","proof@example.test");
		var newKey=legacyHash("email",proven+"\nproof@example.test");
		jdbc.update("INSERT INTO email_otp_limits(email_key,purpose,last_issued_at,failed_attempts,failure_window_end) VALUES (?,'REAUTH',CURRENT_TIMESTAMP,5,CURRENT_TIMESTAMP+INTERVAL '30 minutes')",oldKey);
		var budget=jdbc.queryForMap("SELECT last_issued_at,failed_attempts,failure_window_end FROM email_otp_limits WHERE email_key=? AND purpose='REAUTH'",oldKey);
		for(var scope:List.of("request-email","verify-email")){
			jdbc.update("INSERT INTO email_otp_rate_limits(bucket_key,purpose,window_started_at,hits) VALUES (?,'REAUTH',CURRENT_TIMESTAMP,5)",legacyHash(scope,"proof@example.test"));
		}
		var oldLimits=jdbc.queryForList("SELECT * FROM email_otp_limits ORDER BY email_key,purpose");
		var oldRates=jdbc.queryForList("SELECT * FROM email_otp_rate_limits ORDER BY bucket_key,purpose");
		var users=jdbc.queryForList("SELECT * FROM users ORDER BY id");var identities=jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities ORDER BY id");
		var challenges=jdbc.queryForList("SELECT id,purpose,state,consumed_at FROM email_otp_challenges ORDER BY id");
		{
			var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("71").load();
			latest.migrate();
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(5).map(info->info.getChecksum()).toList()).isEqualTo(checksums);
			assertThat(jdbc.queryForList("SELECT * FROM users ORDER BY id")).isEqualTo(users);assertThat(jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities ORDER BY id")).isEqualTo(identities);
			assertThat(jdbc.queryForList("SELECT id,purpose,state,consumed_at FROM email_otp_challenges ORDER BY id")).isEqualTo(challenges);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM user_reauthentication_emails",Integer.class)).isEqualTo(1);
			assertThat(jdbc.queryForObject("SELECT user_id FROM user_reauthentication_emails",UUID.class)).isEqualTo(proven);
			assertThat(jdbc.queryForMap("SELECT email,status,verification_source FROM user_reauthentication_emails")).containsEntry("email","proof@example.test").containsEntry("status","VERIFIED").containsEntry("verification_source","HISTORICAL_OTP");
			assertThat(jdbc.queryForMap("SELECT last_issued_at,failed_attempts,failure_window_end FROM email_otp_limits WHERE email_key=? AND purpose='REAUTH'",newKey)).isEqualTo(budget);
			assertThat(jdbc.queryForObject("SELECT active_challenge_id FROM email_otp_limits WHERE email_key=? AND purpose='REAUTH'",UUID.class,newKey)).isNull();
			assertThat(jdbc.queryForList("SELECT * FROM email_otp_limits ORDER BY email_key,purpose")).containsAll(oldLimits);
			assertThat(jdbc.queryForList("SELECT * FROM email_otp_rate_limits ORDER BY bucket_key,purpose")).containsAll(oldRates).hasSize(oldRates.size()+2);
			for(var scope:List.of("request-email","verify-email")){
				var oldBucket=jdbc.queryForMap("SELECT window_started_at,hits FROM email_otp_rate_limits WHERE bucket_key=? AND purpose='REAUTH'",legacyHash(scope,"proof@example.test"));
				assertThat(jdbc.queryForMap("SELECT window_started_at,hits FROM email_otp_rate_limits WHERE bucket_key=? AND purpose='REAUTH'",legacyHash(scope,proven+"\nproof@example.test"))).isEqualTo(oldBucket);
			}
			assertThat(jdbc.queryForObject("SELECT count(*) FROM reauth_email_candidates",Integer.class)).isZero();assertThat(latest.migrate().migrationsExecuted).isZero();
		}
	}
	@Test
	void upgradesV6WithoutRewritingExistingIdentityOtpOrSerializedSessionData() {
		var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("6").load();old.migrate();
		var checksums=java.util.Arrays.stream(old.info().applied()).map(info->info.getChecksum()).toList();
		var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
		var user=UUID.randomUUID();jdbc.update("INSERT INTO users(id,nickname,data_generation) VALUES (?,'preserved',7)",user);
		var identity=legacyIdentity(jdbc,user,"preserved-email@example.test");legacyProof(jdbc,user,identity,"preserved-email@example.test","REAUTH");
		var primary=UUID.randomUUID().toString();var sid=UUID.randomUUID().toString();long now=System.currentTimeMillis();
		jdbc.update("INSERT INTO spring_session VALUES (?,?,?,?,?,?,?)",primary,sid,now,now,7776000,now+7776000000L,user.toString());
		var at=java.time.Instant.now();var metadata=new com.overload.overload_server.security.SessionMetadata(user,at,at.plus(java.time.Duration.ofDays(90)),at);
		var bytes=new org.springframework.core.serializer.support.SerializingConverter().convert(metadata);
		jdbc.update("INSERT INTO spring_session_attributes VALUES (?,?,?)",primary,com.overload.overload_server.security.SessionMetadata.ATTRIBUTE,bytes);
		var users=jdbc.queryForList("SELECT * FROM users");var identities=jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities");
		var history=jdbc.queryForList("SELECT id,state,reauth_identity_id,consumed_at,encode(verifier,'hex') AS verifier FROM email_otp_challenges");
		{
			var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("71").load();
			latest.migrate();
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(6).map(info->info.getChecksum()).toList()).isEqualTo(checksums);
			assertThat(jdbc.queryForList("SELECT * FROM users")).isEqualTo(users);assertThat(jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities")).isEqualTo(identities);
			assertThat(jdbc.queryForList("SELECT id,state,reauth_identity_id,consumed_at,encode(verifier,'hex') AS verifier FROM email_otp_challenges")).isEqualTo(history);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges WHERE retired_reauth_identity_id IS NOT NULL",Integer.class)).isZero();
			var stored=jdbc.queryForObject("SELECT attribute_bytes FROM spring_session_attributes WHERE session_primary_id=?",byte[].class,primary);
			assertThat(stored).isEqualTo(bytes);assertThat(new org.springframework.core.serializer.support.DeserializingConverter().convert(stored)).isEqualTo(metadata);
			assertThat(latest.migrate().migrationsExecuted).isZero();
		}
	}
	@Test
	void upgradesV7PreservingGoogleCandidateOtpAndSerializedEmailProofWithoutCascadingHistory() {
		var old=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("7").load();old.migrate();
		var checksums=java.util.Arrays.stream(old.info().applied()).map(info->info.getChecksum()).toList();
		var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()));
		var user=UUID.randomUUID();var identity=UUID.randomUUID();var contact=UUID.randomUUID();var candidate=UUID.randomUUID();
		jdbc.update("INSERT INTO users(id,nickname,data_generation) VALUES (?,'preserved',7)",user);
		jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com','preserved-google-sub')",identity,user);
		jdbc.update("INSERT INTO user_reauthentication_emails(user_id,id,email,verified_at,verification_source) VALUES (?,?,'preserved@example.test',CURRENT_TIMESTAMP,'GOOGLE_EMAIL_OTP')",user,contact);
		jdbc.update("INSERT INTO reauth_email_candidates(id,user_id,google_identity_id,google_subject,email,binding_hash,expires_at,consumed_at) VALUES (?,?,?,'preserved-google-sub','preserved@example.test',?,CURRENT_TIMESTAMP+INTERVAL '5 minutes',CURRENT_TIMESTAMP)",candidate,user,identity,"f".repeat(64));
		legacyProof(jdbc,user,identity,"preserved@example.test","CONTACT_ENROLL");
		var primary=UUID.randomUUID().toString();var sid=UUID.randomUUID().toString();long now=System.currentTimeMillis();
		jdbc.update("INSERT INTO spring_session VALUES (?,?,?,?,?,?,?)",primary,sid,now,now,7776000,now+7776000000L,user.toString());
		var at=java.time.Instant.now();var proof=com.overload.overload_server.security.EmailOwnershipProof.verified(contact,"preserved@example.test",at,com.overload.overload_server.security.EmailOwnershipProof.Source.CONTACT_ENROLL).bind(user,sid);
		var bytes=new org.springframework.core.serializer.support.SerializingConverter().convert(proof);
		jdbc.update("INSERT INTO spring_session_attributes VALUES (?,?,?)",primary,com.overload.overload_server.security.EmailOwnershipProof.ATTRIBUTE,bytes);
		var owners=jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities");var candidates=jdbc.queryForList("SELECT id,user_id,google_identity_id,email,consumed_at FROM reauth_email_candidates");
		var history=jdbc.queryForList("SELECT id,state,reauth_user_id,reauth_identity_id,consumed_at,encode(verifier,'hex') AS verifier FROM email_otp_challenges");
		{
			var latest=Flyway.configure().dataSource(database.jdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("71").load();
			latest.migrate();
			assertThat(java.util.Arrays.stream(latest.info().applied()).limit(7).map(info->info.getChecksum()).toList()).isEqualTo(checksums);
			assertThat(jdbc.queryForList("SELECT id,user_id,provider,issuer,subject,created_at FROM auth_identities")).isEqualTo(owners);
			assertThat(jdbc.queryForList("SELECT id,user_id,google_identity_id,email,consumed_at FROM reauth_email_candidates")).isEqualTo(candidates);
			assertThat(jdbc.queryForList("SELECT id,state,reauth_user_id,reauth_identity_id,consumed_at,encode(verifier,'hex') AS verifier FROM email_otp_challenges")).isEqualTo(history);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM google_identity_change_versions",Integer.class)).isZero();
			var stored=jdbc.queryForObject("SELECT attribute_bytes FROM spring_session_attributes WHERE session_primary_id=?",byte[].class,primary);
			assertThat(stored).isEqualTo(bytes);assertThat(new org.springframework.core.serializer.support.DeserializingConverter().convert(stored)).isEqualTo(proof);
			assertThatThrownBy(()->jdbc.update("DELETE FROM auth_identities WHERE id=?",identity)).isInstanceOf(DataIntegrityViolationException.class);
			jdbc.update("UPDATE email_otp_challenges SET retired_reauth_identity_id=reauth_identity_id,reauth_identity_id=NULL WHERE purpose='CONTACT_ENROLL' AND reauth_identity_id=?",identity);
			// Candidate FK alone must prevent deletion; retaining the OTP FK must not mask CASCADE regressions.
			assertThatThrownBy(()->jdbc.update("DELETE FROM auth_identities WHERE id=?",identity)).isInstanceOf(DataIntegrityViolationException.class);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM reauth_email_candidates",Integer.class)).isEqualTo(1);
			assertThat(latest.migrate().migrationsExecuted).isZero();
		}
	}
	private String legacyHash(String scope,String recipient) throws Exception {
		var digest=java.security.MessageDigest.getInstance("SHA-256");
		digest.update(scope.getBytes(java.nio.charset.StandardCharsets.UTF_8));digest.update((byte)0);
		return java.util.HexFormat.of().formatHex(digest.digest(recipient.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
	}
	private UUID legacyIdentity(JdbcTemplate jdbc,UUID owner,String email){var id=UUID.randomUUID();jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'email','overload:email',?)",id,owner,email);return id;}
	private void legacyProof(JdbcTemplate jdbc,UUID owner,UUID identity,String email,String purpose){
		String key=UUID.randomUUID().toString().replace("-","").repeat(2);var id=UUID.randomUUID();
		jdbc.update("INSERT INTO email_otp_limits(email_key,purpose,failure_window_end) VALUES (?,?,CURRENT_TIMESTAMP+INTERVAL '30 minutes')",key,purpose);
		jdbc.update("""
				INSERT INTO email_otp_challenges(id,email_key,purpose,recipient,binding_hash,verifier,state,issued_at,expires_at,accepted_at,consumed_at,reauth_user_id,reauth_identity_id)
				VALUES (?,?,?,?,?,?,'CONSUMED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '5 minutes',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?)
				""",id,key,purpose,email,key,new byte[32],purpose.equals("LOGIN")?null:owner,purpose.equals("LOGIN")?null:identity);
	}

	@Test
	void enforcesMinimalUserSchemaAndRejectsInvalidWrites() {
		try (var context = startApplication(WebApplicationType.NONE)) {
			var jdbc = context.getBean(JdbcTemplate.class);
			assertThat(jdbc.queryForList("""
					SELECT column_name || ':' || udt_name || ':' || is_nullable
					FROM information_schema.columns
					WHERE table_schema = 'public' AND table_name = 'users'
					ORDER BY ordinal_position
					""", String.class)).containsExactly(
					"id:uuid:NO", "data_generation:int8:NO", "nickname:text:YES",
					"created_at:timestamptz:NO", "updated_at:timestamptz:NO", "recovery_auth_version:uuid:NO",
					"recovery_auth_locked:bool:NO", "recovery_reset_generation:int8:YES", "admin_role:text:NO",
					"suspended:bool:NO", "admin_version:int8:NO", "required_provider:text:YES");
			assertThatThrownBy(() -> jdbc.update(
					"INSERT INTO users (id, data_generation) VALUES (?, -1)", UUID.randomUUID()))
					.isInstanceOf(DataIntegrityViolationException.class)
					.hasMessageContaining("users_data_generation_nonnegative");
			assertThatThrownBy(() -> jdbc.update("INSERT INTO users (id) VALUES (NULL)"))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThatThrownBy(() -> jdbc.update(
					"INSERT INTO users (id, data_generation) VALUES (?, NULL)", UUID.randomUUID()))
					.isInstanceOf(DataIntegrityViolationException.class);
			for (var column : List.of("created_at", "updated_at")) {
				assertThatThrownBy(() -> jdbc.update(
						"INSERT INTO users (id, " + column + ") VALUES (?, NULL)", UUID.randomUUID()))
						.isInstanceOf(DataIntegrityViolationException.class);
			}
			var userId = context.getBean(com.overload.overload_server.account.AccountProvisioningService.class)
                    .provision(com.overload.overload_server.account.VerifiedIdentity.email("migration@example.test"),"테스트 사용자").id();
			assertThatThrownBy(() -> jdbc.update("INSERT INTO users (id) VALUES (?)", userId))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThat(jdbc.queryForObject("SELECT nickname FROM users WHERE id = ?", String.class, userId))
					.isEqualTo("테스트 사용자");
			assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(1);
		}
	}

	@Test
	void preservesHealthHttpContractWithRealPostgres() throws Exception {
		try (var context = startApplication(WebApplicationType.SERVLET);
			 var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
			int port = ((WebServerApplicationContext) context).getWebServer().getPort();
			var uri = URI.create("http://127.0.0.1:" + port + "/api/v1/health");
			var get = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(get.statusCode()).isEqualTo(200);
			assertThat(get.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
			assertThat(get.body()).isEqualTo("{\"status\":\"UP\"}");
			var post = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
					.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
			assertThat(post.statusCode()).isEqualTo(405);
		}
	}

	private List<java.util.Map<String, Object>> legacyRows(JdbcTemplate jdbc, String table) {
		// Compare every pre-V9 column, not the newly added metadata columns.
		var columns = switch (table) {
			case "exercise_definitions" -> "id,user_id,data_generation,name,created_at,updated_at";
			case "user_workout_settings" -> "user_id,data_generation,rest_low_seconds,rest_medium_seconds,rest_high_seconds,created_at,updated_at";
			default -> "*";
		};
		return jdbc.queryForList("SELECT " + columns + " FROM " + table);
	}

	private ConfigurableApplicationContext startApplication(WebApplicationType webApplicationType) {
		return startApplication(webApplicationType, "latest");
	}

	private ConfigurableApplicationContext startApplication(WebApplicationType webApplicationType, String target) {
		var context = new SpringApplicationBuilder(OverloadServerApplication.class)
				.web(webApplicationType)
				.run("--spring.profiles.active=integration",
						"--spring.datasource.url=" + database.jdbcUrl(),
						"--spring.datasource.username=" + postgres.getUsername(),
						"--spring.datasource.password=" + postgres.getPassword(),
						"--server.address=127.0.0.1", "--server.port=0", "--spring.flyway.target=" + target);
		com.overload.testfixture.MixedPersistenceAssertions.verify(context);
		return context;
	}

}
