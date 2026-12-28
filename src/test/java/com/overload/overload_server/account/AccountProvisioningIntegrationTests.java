package com.overload.overload_server.account;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.auth.email.EmailProtection;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.IsolatedPostgresDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("postgres")
@Testcontainers
class AccountProvisioningIntegrationTests {

	@Container
	private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_account_test")
			.withUsername("overload_test")
			.withPassword(UUID.randomUUID().toString());

	private IsolatedPostgresDatabase database;
	private ConfigurableApplicationContext context;
	private JdbcTemplate jdbc;
	private AccountProvisioningService service;

	@BeforeAll
	static void prepareMigratedTemplate() {
		Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
	}

	@BeforeEach
	void startApplication() throws Exception {
		database = IsolatedPostgresDatabase.fromContainerDatabase(postgres);
		context = new SpringApplicationBuilder(OverloadServerApplication.class).web(WebApplicationType.NONE)
				.run("--spring.profiles.active=integration", "--spring.datasource.url=" + database.jdbcUrl(),
						"--spring.datasource.username=" + postgres.getUsername(),
						"--spring.datasource.password=" + postgres.getPassword(),
						"--spring.datasource.hikari.connection-init-sql=SET statement_timeout = '15s'");
		jdbc = context.getBean(JdbcTemplate.class);
		com.overload.testfixture.MixedPersistenceAssertions.verify(context);
		service = context.getBean(AccountProvisioningService.class);
	}

	@AfterEach
	void stopApplication() throws Exception {
		try {
			if (context != null) context.close();
		} finally {
			if (database != null) database.close();
		}
	}

	@Test
	void createsPrivateSeedsForIndependentIdentitiesWithoutMockWorkoutData() {
		assertCounts(0, 0, 0, 0);
		var first = service.provision(VerifiedIdentity.email("first@example.test"), "첫 계정");
		var second = service.provision(VerifiedIdentity.email("second@example.com"), null);
		assertThat(first.id()).isNotEqualTo(second.id());
		assertThat(first.dataGeneration()).isZero();
		assertThat(first.nickname()).isEqualTo("첫 계정");
		assertThat(second.nickname()).isNull();
		assertSeed(first);
		assertSeed(second);
		assertThat(presetId(first)).isNotEqualTo(presetId(second));
		assertThat(routineIds(first)).isEmpty();assertThat(routineIds(second)).isEmpty();
		assertCounts(2, 2, 0, 2);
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
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_guide_states", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_versions",Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_plan_history",Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM workout_calendar_control", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_training_assessments", Integer.class)).isZero();
	}

	@Test
	void reentryPreservesExistingNamesSettingsAndRoutineIds() {
		var identity = VerifiedIdentity.email("First.Last+Tag@EXAMPLE.COM");
		var first = service.provision(identity, "원래 닉네임");
		var initialPreset = presetId(first);
		addRoutine(first, "벤치프레스");
		var ids = routineIds(first);
		jdbc.update("UPDATE routines SET name = '개인 편집' WHERE id = ? AND user_id = ?",
				ids.getFirst(), first.id());
		jdbc.update("UPDATE user_workout_settings SET rest_intervals=jsonb_set(rest_intervals, '{0,seconds}', '77') WHERE user_id = ?", first.id());
		var again = service.provision(VerifiedIdentity.email("First.Last+Tag@example.com"), "새 닉네임");
		assertThat(again).isEqualTo(first);
		assertThat(presetId(again)).isEqualTo(initialPreset);
		assertThat(routineIds(again)).containsExactlyElementsOf(ids);
		assertThat(jdbc.queryForObject("SELECT (rest_intervals #>> '{0,seconds}')::int FROM user_workout_settings WHERE user_id = ?",
				Integer.class, first.id())).isEqualTo(77);
		assertThat(jdbc.queryForObject("SELECT name FROM routines WHERE id = ?", String.class,
				ids.getFirst())).isEqualTo("개인 편집");
		assertCounts(1, 1, 1, 1);
	}

	@Test
	void reentryReturnsTheCurrentGenerationWithoutReseedingAnExistingAccount() {
		var userId = UUID.randomUUID();
		var routineId = UUID.randomUUID();
		new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class)).executeWithoutResult(status -> {
		jdbc.update("INSERT INTO users (id, data_generation, nickname) VALUES (?, 7, '기존 계정')", userId);
		EmailOtpFixtures.insertEmailIdentity(jdbc, context.getBean(EmailProtection.class), userId, "existing@example.com");
		});
		jdbc.update("INSERT INTO routines (id, user_id, data_generation, name, created_at, updated_at) VALUES (?, ?, 7, '개인 루틴', now(), now())",
				routineId, userId);
		jdbc.update("""
				INSERT INTO user_workout_settings
				(user_id, data_generation, rest_intervals)
				VALUES (?, 7, '[{"minReps":1,"maxReps":5,"seconds":100},{"minReps":6,"maxReps":10,"seconds":150},{"minReps":11,"maxReps":12,"seconds":80},{"minReps":13,"maxReps":null,"seconds":60}]')
				""", userId);
		var account = service.provision(VerifiedIdentity.email("existing@example.com"), "덮어쓰면 안 됨");
		assertThat(account).isEqualTo(new Account(userId, 7, "기존 계정"));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_presets", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM weekly_schedule_state", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions WHERE user_id=?",Integer.class,userId)).isZero();
		assertThat(routineIds(account)).containsExactly(routineId);
		assertThat(jdbc.queryForObject("SELECT (rest_intervals #>> '{0,seconds}')::int FROM user_workout_settings WHERE user_id = ?",
				Integer.class, userId)).isEqualTo(100);
		assertCounts(1, 1, 1, 1);
	}

	@Test
	void neverMergesLocalPartAliases() {
		var identities = List.of(VerifiedIdentity.email("First.Last+Tag@example.com"),
				VerifiedIdentity.email("first.last+Tag@example.com"),
				VerifiedIdentity.email("FirstLast+Tag@example.com"),
				VerifiedIdentity.email("First.Last@example.com"),
				VerifiedIdentity.email("First.Last+Tag@example.org"));
		var accounts = identities.stream().map(identity -> service.provision(identity, null)).toList();
		assertThat(accounts.stream().map(Account::id)).doesNotHaveDuplicates();
		assertCounts(5, 5, 0, 5);
	}

	@Test
	void uniqueCredentialResolvesForcedConcurrentFirstProvisioningWithoutOrphans() throws Exception {
		jdbc.execute("""
				CREATE FUNCTION task007_gate_identity() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN PERFORM pg_advisory_xact_lock(70071); RETURN NEW; END $$
				""");
		jdbc.execute("""
				CREATE TRIGGER task007_gate BEFORE INSERT ON auth_identities
				FOR EACH ROW EXECUTE FUNCTION task007_gate_identity()
				""");
		var identity = VerifiedIdentity.email("concurrent@example.test");
		try (var gate = DriverManager.getConnection(database.jdbcUrl(), postgres.getUsername(), postgres.getPassword());
			 var statement = gate.createStatement();
			 var executor = Executors.newFixedThreadPool(4)) {
			statement.execute("SELECT pg_advisory_lock(70071)");
			var futures = new ArrayList<Future<Account>>();
			try {
				for (int index = 0; index < 4; index++) {
					futures.add(executor.submit(() -> service.provision(identity, "동시 가입")));
				}
				int blocked = 0;
				for (int attempt = 0; attempt < 200; attempt++) {
					blocked = jdbc.queryForObject("""
							SELECT count(*) FROM pg_stat_activity
							WHERE datname = current_database() AND wait_event = 'advisory'
							""", Integer.class);
					if (blocked == 4) {
						break;
					}
					Thread.sleep(20);
				}
				assertThat(blocked).as("all four transactions reached the identity INSERT before any committed")
						.isEqualTo(4);
			} finally {
				statement.execute("SELECT pg_advisory_unlock(70071)");
			}
			var winner = futures.getFirst().get(20, TimeUnit.SECONDS);
			for (var future : futures) {
				assertThat(future.get(20, TimeUnit.SECONDS)).isEqualTo(winner);
			}
			assertSeed(winner);
			assertCounts(1, 1, 0, 1);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"users", "auth_identities", "user_workout_settings", "deload_analysis_versions",
			"weekly_schedule_presets", "weekly_schedule_state"})
	void sqlFailureAtEachStageRollsBackTheEntireAccountAndAllowsRetry(String table) {
		jdbc.execute("""
				CREATE FUNCTION task007_fail_insert() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'task007 forced SQL failure' USING ERRCODE = '23514'; END $$
				""");
		jdbc.execute("CREATE TRIGGER task007_fail BEFORE INSERT ON " + table
				+ " FOR EACH ROW EXECUTE FUNCTION task007_fail_insert()");
		var identity = VerifiedIdentity.email("rollback@example.com");
		assertThatThrownBy(() -> service.provision(identity, null))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("task007 forced SQL failure");
		assertCounts(0, 0, 0, 0);
		jdbc.execute("DROP TRIGGER task007_fail ON " + table);
		var account = service.provision(identity, null);
		assertSeed(account);
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void permitsDuplicateDisplayNamesButRejectsForeignOwnerAndGenerationReferences() {
		var first = service.provision(VerifiedIdentity.email("owner-a@example.com"), null);
		var second = service.provision(VerifiedIdentity.email("owner-b@example.com"), null);
		addRoutine(first, "벤치프레스");
		var firstRoutine = routineIds(first).getFirst();
		jdbc.update("INSERT INTO routines (id, user_id, data_generation, name, created_at, updated_at) VALUES (?, ?, 0, ?, now(), now())",
				UUID.randomUUID(), first.id(), "벤치프레스");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id = ? AND name = ?",
				Integer.class, first.id(), "벤치프레스")).isEqualTo(2);
		// Test-only consumer of the production composite key; no future workout tables are introduced.
		jdbc.execute("""
				CREATE TABLE task007_owner_reference_probe (
				    user_id UUID, data_generation BIGINT, routine_id UUID,
				    FOREIGN KEY (user_id, data_generation, routine_id)
				        REFERENCES routines (user_id, data_generation, id)
				)
				""");
		jdbc.update("INSERT INTO task007_owner_reference_probe VALUES (?, 0, ?)", first.id(), firstRoutine);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO task007_owner_reference_probe VALUES (?, 0, ?)",
				second.id(), firstRoutine)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO task007_owner_reference_probe VALUES (?, 1, ?)",
				first.id(), firstRoutine)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO routines (id, user_id, data_generation, name, created_at, updated_at) VALUES (?, ?, 1, 'stale', now(), now())",
				UUID.randomUUID(), first.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE users SET data_generation = 1 WHERE id = ?", first.id()))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void databaseRejectsDuplicateCredentialsInvalidProvidersAndInvalidSettings() {
		var first = service.provision(VerifiedIdentity.email("first@example.com"), null);
		var second = service.provision(VerifiedIdentity.email("second@example.com"), null);
		assertThatThrownBy(() -> EmailOtpFixtures.insertEmailIdentity(jdbc, context.getBean(EmailProtection.class),
				second.id(), "first@EXAMPLE.COM")).isInstanceOf(DataIntegrityViolationException.class);
		for (var values : List.of(
				new String[]{"email", "overload:email", "first@example.com"},
				new String[]{"unsupported", "issuer", "subject"},
				new String[]{"email", "", "valid@example.com"},
				new String[]{"email", "other", "valid@example.com"},
				new String[]{"email", "overload:email", "\t "},
				new String[]{"email", null, "valid@example.com"},
				new String[]{"email", "overload:email", null})) {
			assertThatThrownBy(() -> jdbc.update("""
					INSERT INTO auth_identities (id, user_id, provider, issuer, subject) VALUES (?, ?, ?, ?, ?)
					""", UUID.randomUUID(), second.id(), values[0], values[1], values[2]))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO auth_identities (id, user_id, provider, issuer, subject)
				VALUES (?, ?, 'email', 'overload:email', 'unknown@example.com')
				""", UUID.randomUUID(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
		for (var invalid : List.of("[]", "{}", "null", "[{}]", "[42]", "[{\"seconds\":1.5}]",
				"[{\"seconds\":-1}]", "[{\"seconds\":3601}]", "[{\"seconds\":null}]", "[{\"seconds\":\"30\"}]",
				"[{\"seconds\":[30]}]", "[[{\"seconds\":30}]]")) {
			assertThatCode(() -> jdbc.update("UPDATE user_workout_settings SET rest_intervals = ?::jsonb WHERE user_id = ?",
					invalid, first.id())).as("rest_intervals = %s", invalid).isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThat(jdbc.queryForList("""
				SELECT data_type FROM information_schema.columns WHERE table_name = 'user_workout_settings'
				AND column_name = 'rest_intervals'
				""", String.class)).containsExactly("jsonb");
		assertCounts(2, 2, 0, 2);
	}

	@Test
	void databaseEnforcesPresetScopeOrderAndActiveReference() {
		var first = service.provision(VerifiedIdentity.email("first@example.com"), null);
		var second = service.provision(VerifiedIdentity.email("second@example.com"), null);
		for (int order = 2; order <= 4; order++) {
			jdbc.update("""
					INSERT INTO weekly_schedule_presets(user_id, data_generation, id, display_order)
					VALUES (?, ?, ?, ?)
					""", first.id(), first.dataGeneration(), UUID.randomUUID(), order);
		}
		for (int invalidOrder : List.of(1, 5)) {
			assertThatThrownBy(() -> jdbc.update("""
					INSERT INTO weekly_schedule_presets(user_id, data_generation, id, display_order)
					VALUES (?, ?, ?, ?)
					""", first.id(), first.dataGeneration(), UUID.randomUUID(), invalidOrder))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThatThrownBy(() -> jdbc.update("""
				UPDATE weekly_schedule_state SET active_preset_id = ? WHERE user_id = ?
				""", presetId(second), first.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				UPDATE weekly_schedule_state SET data_generation = data_generation + 1 WHERE user_id = ?
				""", first.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				UPDATE weekly_schedule_state SET next_rotation_at = now() WHERE user_id = ?
				""", first.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				DELETE FROM weekly_schedule_presets WHERE user_id = ? AND display_order = 1
				""", first.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				UPDATE weekly_schedule_presets SET assignments = '{}'::jsonb WHERE user_id = ?
				""", second.id())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				UPDATE weekly_schedule_presets SET assignments =
				    (SELECT jsonb_agg(jsonb_build_object('dayOfWeek', n)) FROM generate_series(1, 8) n)
				WHERE user_id = ?
				""", second.id())).isInstanceOf(DataIntegrityViolationException.class);
	}

	private UUID presetId(Account account) {
		return jdbc.queryForObject("""
				SELECT id FROM weekly_schedule_presets WHERE user_id = ? AND data_generation = ?
				""", UUID.class, account.id(), account.dataGeneration());
	}

	private void addRoutine(Account account, String name) {
		jdbc.update("""
				INSERT INTO routines (id,user_id,data_generation,name,created_at,updated_at) VALUES (?,?,?,?,now(),now())
				""", UUID.randomUUID(), account.id(), account.dataGeneration(), name);
	}

	private List<UUID> routineIds(Account account) {
		return jdbc.queryForList("""
				SELECT id FROM routines WHERE user_id = ? AND data_generation = ? ORDER BY id
				""", UUID.class, account.id(), account.dataGeneration());
	}

	private void assertSeed(Account account) {
		var preset = presetId(account);
		assertThat(preset).isNotNull();
		assertThat(jdbc.queryForObject("""
				SELECT display_order = 1 AND NOT rotation_included AND preset_version = 0 AND assignments = '[]'::jsonb
				FROM weekly_schedule_presets WHERE user_id = ? AND data_generation = ? AND id = ?
				""", Boolean.class, account.id(), account.dataGeneration(), preset)).isTrue();
		assertThat(jdbc.queryForObject("""
				SELECT active_preset_id = ? AND NOT auto_enabled AND state_version = 0 AND next_rotation_at IS NULL
				FROM weekly_schedule_state WHERE user_id = ? AND data_generation = ?
				""", Boolean.class, preset, account.id(), account.dataGeneration())).isTrue();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM deload_analysis_versions WHERE user_id=? AND data_generation=? AND version=0 AND epoch=0 AND enabled AND reason='INITIAL' AND time_zone IS NULL", Integer.class, account.id(), account.dataGeneration())).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT a.epoch_started_at=u.created_at FROM deload_analysis_versions a JOIN users u ON u.id=a.user_id WHERE a.user_id=? AND a.version=0",Boolean.class,account.id())).isTrue();
		assertThat(jdbc.queryForList("""
				SELECT name FROM routines WHERE user_id = ? AND data_generation = ?
				""", String.class, account.id(), account.dataGeneration()))
				.isEmpty();
		var settings = jdbc.queryForMap("""
				SELECT rest_intervals = '[
						{"minReps":1,"maxReps":10,"seconds":180},{"minReps":11,"maxReps":12,"seconds":150},
						{"minReps":13,"maxReps":15,"seconds":120},{"minReps":16,"maxReps":null,"seconds":90}
					]'::jsonb AS default_rest,
					visual, top, bottom, threshold_seconds, end_sound, middle_sound, middle_at_seconds, volume, version
				FROM user_workout_settings WHERE user_id = ? AND data_generation = ?
				""", account.id(), account.dataGeneration());
		assertThat(settings).containsExactlyInAnyOrderEntriesOf(java.util.Map.ofEntries(
				java.util.Map.entry("default_rest", true),
				java.util.Map.entry("visual", "FLASH"), java.util.Map.entry("top", true), java.util.Map.entry("bottom", true),
				java.util.Map.entry("threshold_seconds", 5), java.util.Map.entry("end_sound", true),
				java.util.Map.entry("middle_sound", false), java.util.Map.entry("middle_at_seconds", 30),
				java.util.Map.entry("volume", 70), java.util.Map.entry("version", 0L)));
	}

	private void assertCounts(int users, int identities, int routines, int settings) {
		if (users == 0) {
			for (var table : List.of("deload_analysis_versions", "weekly_schedule_presets", "weekly_schedule_state")) {
				assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class)).isZero();
			}
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(users);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities", Integer.class)).isEqualTo(identities);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routines", Integer.class)).isEqualTo(routines);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_workout_settings", Integer.class)).isEqualTo(settings);
	}

}
