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
			assertThat(flyway.info().current().getVersion().toString()).isEqualTo("91");
			assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_video_access", Integer.class)).isZero();
			assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
			assertThat(flyway.getConfiguration().isBaselineOnMigrate()).isFalse();
			flyway.validate();
			history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
			assertThat(history).allMatch(migration -> migration.get("success").equals(true));
			assertThat(history).extracting(migration -> migration.get("version")).containsExactlyElementsOf(
					java.util.stream.IntStream.rangeClosed(1, history.size()).mapToObj(String::valueOf).toList());
			assertThat(jdbc.queryForMap("SELECT id, category, name, kind, active FROM cardio_activity_catalog WHERE kind='STAIRS'"))
					.containsEntry("id", UUID.fromString("ca000000-0000-4000-8000-000000000009")).containsEntry("category", "WALKING")
					.containsEntry("name", "계단").containsEntry("active", true);
			com.overload.testfixture.EmailOtpFixtures.insertMember(context, userId);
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

	private ConfigurableApplicationContext startApplication(WebApplicationType webApplicationType) {
		var context = new SpringApplicationBuilder(OverloadServerApplication.class)
				.web(webApplicationType)
				.run("--spring.profiles.active=integration",
						"--spring.datasource.url=" + database.jdbcUrl(),
						"--spring.datasource.username=" + postgres.getUsername(),
						"--spring.datasource.password=" + postgres.getPassword(),
						"--server.address=127.0.0.1", "--server.port=0");
		com.overload.testfixture.MixedPersistenceAssertions.verify(context);
		return context;
	}
}
