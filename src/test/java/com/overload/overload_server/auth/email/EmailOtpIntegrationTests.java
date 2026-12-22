package com.overload.overload_server.auth.email;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.WeeklyPresetFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.overload.testfixture.EmailOtpFixtures.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("postgres")
@Testcontainers
class EmailOtpIntegrationTests {

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_email_otp_test").withUsername("overload_test")
			.withPassword(UUID.randomUUID().toString());
	static final String HMAC_KEY = OtpCryptoTests.randomKey();
	static final JsonMapper JSON = JsonMapper.builder().build();
	static ConfigurableApplicationContext application;
	static JdbcTemplate jdbc;
	static EmailOtpService service;
	static EmailOtpFixtures.FakeSender sender;
	CookieManager cookies;
	HttpClient client;

	@BeforeAll
	static void start() { CLOCK.reset(); startApplication(); }

	static void startApplication() {
		application = new SpringApplicationBuilder(OverloadServerApplication.class, EmailOtpFixtures.class)
				.web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
						"--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
						"--spring.datasource.username=" + POSTGRES.getUsername(),
						"--spring.datasource.password=" + POSTGRES.getPassword(),
						"--OTP_HMAC_KEY=" + HMAC_KEY, "--OTP_EMAIL_ENABLED=false", "--server.address=127.0.0.1",
						"--server.port=0", "--spring.session.jdbc.cleanup-cron=-", "--overload.auth.cleanup.cron=-");
		jdbc = application.getBean(JdbcTemplate.class);
		com.overload.testfixture.MixedPersistenceAssertions.verify(application);
		service = application.getBean(EmailOtpService.class);
		sender = application.getBean(EmailOtpFixtures.FakeSender.class);
	}

	@Test void publicDemoLoginIsUnavailableInOrdinaryEmailEnvironment() throws Exception {
		var csrf = token();
		var path = "/api/v1/auth/public-demo/login";
		var disabled = send("POST", path, Map.of("email", "demo@overload.test"), csrf, null);
		assertThat(disabled.statusCode()).isEqualTo(503);
		assertThat(JSON.readTree(disabled.body()).get("code").asString()).isEqualTo("PUBLIC_DEMO_UNAVAILABLE");
		assertThat(send("POST", path, Map.of("email", "ordinary@example.test"), csrf, null).statusCode()).isEqualTo(403);
		assertThat(get("/api/v1/auth/session").statusCode()).isEqualTo(401);
		assertThat(sender.messages).isEmpty();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_rate_limits", Integer.class)).isZero();
	}

	@Test void disabledDeveloperLoginDoesNotFallBackToOrdinaryEmailOtp() throws Exception {
		var csrf = token();
		var response = send("POST", "/api/v1/auth/email-otp/request",
				Map.of("email", "developer@overload.test"), csrf, null);
		assertThat(response.statusCode()).isEqualTo(503);
		assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("EMAIL_LOGIN_UNAVAILABLE");
		assertThat(sender.messages).isEmpty();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Integer.class)).isZero();
	}

	@BeforeEach
	void isolate() {
		CLOCK.reset(); sender.reset();
		// The database belongs exclusively to this class; never a developer's Compose database.
		jdbc.update("DELETE FROM spring_session");
		jdbc.update("DELETE FROM email_otp_login_claims");
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id = NULL");
		jdbc.execute("TRUNCATE " + String.join(",", List.of("email_otp_challenges", "email_otp_limits", "email_otp_rate_limits",
				"deload_weekly_assessments", "deload_analysis_versions", "routines", "user_workout_settings",
				"weekly_schedule_state", "weekly_schedule_presets", "auth_identities", "users")) + " CASCADE");
		cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
		client = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
	}

	@AfterEach
	void closeClient() { client.close(); }

	@AfterAll
	static void stop() { if (application != null) { application.close(); } }

	@Test
	void localCatalogLoginUsesTheRegularChallengeWithoutSendingOrProvingOwnership() {
		var email = "developer@overload.test";
		var testCode = "001027";
		var ip = "127.0.0.1";
		var nonce = UUID.randomUUID().toString();
		var crypto = new OtpCrypto(HMAC_KEY);
		var env = new MockEnvironment()
				.withProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED", "true")
				.withProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE", testCode)
				.withProperty("OVERLOAD_LOCAL_ENV_FILE", ".env.catalog-dev")
				.withProperty("server.address", ip)
				.withProperty("spring.datasource.url", "jdbc:postgresql://127.0.0.1:16484/overload_catalog_dev");
		var databaseCheck = mock(JdbcTemplate.class);
		when(databaseCheck.queryForObject("select current_database()", String.class)).thenReturn("overload_catalog_dev");
		env.setActiveProfiles("local", "integration");
		assertThat(LocalCatalogLogin.configure(env, databaseCheck, crypto).codeFor(email, ip)).isNull();
		env.setActiveProfiles("local");
		var policy = LocalCatalogLogin.configure(env, databaseCheck, crypto);
		assertThat(policy.codeFor("other@overload.test", ip)).isNull();
		assertThat(policy.codeFor(email, "192.0.2.10")).isNull();
		assertThat(LocalCatalogLogin.configure(env.withProperty("server.address", "0.0.0.0"), databaseCheck, crypto)
				.codeFor(email, ip)).isNull();
		env.withProperty("server.address", ip);
		assertThat(LocalCatalogLogin.configure(env.withProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED", "false"), databaseCheck, crypto)
				.codeFor(email, ip)).isNull();

		var accounts = application.getBean(AccountProvisioningService.class);
		var existing = accounts.provision(VerifiedIdentity.email(email), null);
		var manager = application.getBean(PlatformTransactionManager.class);
		jdbc.update("UPDATE auth_identities SET local_test=true WHERE user_id=?",existing.id());
		var local = new EmailOtpService(jdbc, manager, crypto, sender, accounts, CLOCK, new LocalCatalogLogin(testCode, existing.id()), protection());
		var emailBucket = protection().digest("request-email", protection().lookup(email));
		var ipBucket = OtpCrypto.identifier("request-ip", ip);
		var start = java.sql.Timestamp.from(CLOCK.instant());
		jdbc.update("""
				INSERT INTO email_otp_rate_limits (bucket_key, purpose, window_started_at, hits)
				VALUES (?, 'LOGIN', ?, 5), (?, 'LOGIN', ?, 20)
				""", emailBucket, start, ipBucket, start);
		var old = local.request(email, ip, nonce);
		var issued = local.requestLogin(email, new AuthEmailRequest(ip, null), nonce);
		assertThat(issued.localCode()).isTrue();
		var issuance = issued.challengeId();
		assertThat(issuance).isNotEqualTo(old);
		assertThat(sender.messages).isEmpty();
		assertThatThrownBy(() -> local.verifyLogin(email, old, testCode, ip, nonce)).isInstanceOf(OtpFailure.class);
		assertThatThrownBy(() -> service.verifyLogin(email, issuance, testCode, ip, nonce)).isInstanceOf(OtpFailure.class);
		assertThatThrownBy(() -> local.verifyLogin(email, issuance, "001028", ip, nonce)).isInstanceOf(OtpFailure.class);
		assertThatThrownBy(() -> local.verifyLogin(email, issuance, testCode, ip, UUID.randomUUID().toString()))
				.isInstanceOf(OtpFailure.class);
		var verified = local.verifyLogin(email, issuance, testCode, ip, nonce);
		assertThat(verified.proof()).isNull();
		assertThat(verified.account().id()).isEqualTo(existing.id());
		assertThat(jdbc.queryForObject("select local_test from auth_identities where user_id = ?", String.class,
				verified.account().id())).isEqualTo("t");
		assertThat(new ReauthenticationEmails(jdbc, manager, CLOCK, LocalCatalogLogin.disabled(), protection()).contact(existing.id())).isEmpty();
		var nextNonce = UUID.randomUUID().toString();
		var next = local.request(email, ip, nextNonce);
		assertThat(local.verifyLogin(email, next, testCode, ip, nextNonce).account().id()).isEqualTo(verified.account().id());
		assertThat(sender.messages).isEmpty();
		assertThat(jdbc.queryForList("""
				select hits from email_otp_rate_limits where bucket_key in (?, ?) order by hits
				""", Integer.class, emailBucket, ipBucket)).containsExactly(5, 20);
		assertThatThrownBy(() -> local.request("ordinary@example.test", ip, UUID.randomUUID().toString()))
				.isInstanceOfSatisfying(OtpFailure.class, failure -> assertThat(failure.status).isEqualTo(429));
		local.request("ordinary@example.test", "192.0.2.1", UUID.randomUUID().toString());
		assertThat(sender.messages).hasSize(1);
	}

	@Test
	void csrfRequiredForBothPublicOtpOperationsAndPrivateApisRemainProtected() throws Exception {
		for (var path : List.of("request", "verify")) {
			assertThat(post(path, Map.of("email", "a@example.com"), null).statusCode()).isEqualTo(401);
		}
		assertThat(sender.messages).isEmpty(); assertCounts(0, 0, 0, 0);
		assertThat(get("/__otp_test__/me").statusCode()).isEqualTo(401);
		assertThat(get("/api/v1/health").body()).isEqualTo("{\"status\":\"UP\"}");
		assertThat(send("POST", "/api/v1/health", Map.of(), null, null).statusCode()).isEqualTo(405);
	}

	@Test
	void realOtpCreatesAccountOnlyAfterVerificationAndRestoresJdbcSession() throws Exception {
		var csrf = token(); var anonymousId = cookie();
		var request = post("request", Map.of("email", "First.Last+tag@EXAMPLE.COM", "signupDocuments",
				Map.of("termsVersion", "1.0", "privacyNoticeVersion", "1.0")), csrf);
		assertThat(request.statusCode()).isEqualTo(202);
		assertCounts(0, 0, 0, 0);
		var id = UUID.fromString(JSON.readTree(request.body()).get("challengeId").asString());
		var message = sender.messages.get(id);
		assertThat(message.recipient()).isEqualTo("First.Last+tag@example.com");
		assertThat(request.body().contains(message.code())).isFalse();
		assertThat(jdbc.queryForObject("SELECT octet_length(verifier) FROM email_otp_challenges", Integer.class)).isEqualTo(32);
		var deviceId = UUID.randomUUID();
		assertThat(post("verify", Map.of("email", message.recipient(), "challengeId", id, "code", message.code()), csrf)
				.statusCode()).isEqualTo(400);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions", Integer.class)).isZero();
		var verified = post("verify", Map.of("email", message.recipient(), "challengeId", id, "code", message.code(), "deviceId", deviceId), csrf);
		assertThat(verified.statusCode()).isEqualTo(204);
		assertThat(jdbc.queryForObject("SELECT device_id FROM auth_device_sessions", UUID.class)).isEqualTo(deviceId);
		assertThat(cookie()).isNotEqualTo(anonymousId);
		assertCounts(1, 1, 0, 1);
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM account_signup_documents d JOIN users u ON u.id = d.user_id
				WHERE terms_version = '1.0' AND privacy_notice_version = '1.0'
				    AND terms_agreed_at = privacy_notified_at
				""", Integer.class)).isEqualTo(1);
		assertThat(get("/__otp_test__/me").statusCode()).isEqualTo(200);
		assertThat(jdbc.queryForObject("SELECT principal_name IS NOT NULL FROM spring_session", Boolean.class)).isTrue();
		assertThat(send("POST", "/__otp_test__/mutate", Map.of(), csrf, null).statusCode()).isEqualTo(403);
		assertThat(send("POST", "/__otp_test__/mutate", Map.of(), token(), null).statusCode()).isEqualTo(204);
		assertThat(post("request", EmailOtpFixtures.signupRequest("other@example.com"), token()).statusCode()).isEqualTo(409);
		assertThat(post("verify", verification(message), token()).statusCode()).isEqualTo(409);
		assertThat(post("verify", verification(message), token()).body()).contains("LOGOUT_REQUIRED");
		assertThat(jdbc.queryForObject("SELECT state FROM email_otp_challenges", String.class)).isEqualTo("CONSUMED");
		assertThat(jdbc.queryForObject("SELECT verifier = decode(repeat('00', 32), 'hex') FROM email_otp_challenges",
				Boolean.class)).isTrue();
	}

	@Test
	void reloginPreservesAccountGenerationEditsAndNeverMergesGoogleByEmail() throws Exception {
		var accounts = application.getBean(AccountProvisioningService.class);
		var google = accounts.provision(VerifiedIdentity.email("google@example.test"), null);
        jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES(?,?,'google',?,?)",
                UUID.randomUUID(),google.id(),VerifiedIdentity.GOOGLE_ISSUER,"a@example.com");
		var email = accounts.provision(VerifiedIdentity.email("a@example.com"), "보존할 닉네임");

		jdbc.update("DELETE FROM user_workout_settings WHERE user_id = ?", email.id());
		WeeklyPresetFixtures.clear(jdbc, email.id());
		jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id=?", email.id()); jdbc.update("UPDATE users SET data_generation = 7 WHERE id = ?", email.id());
		var routine = UUID.randomUUID();
		jdbc.update("INSERT INTO routines (id, user_id, data_generation, name, created_at, updated_at) VALUES (?, ?, 7, '개인 루틴', now(), now())",
				routine, email.id());
		jdbc.update("""
				INSERT INTO user_workout_settings (user_id, data_generation, rest_intervals)
				VALUES (?, 7, '[{"minReps":1,"maxReps":5,"seconds":77},{"minReps":6,"maxReps":10,"seconds":150},{"minReps":11,"maxReps":12,"seconds":66},{"minReps":13,"maxReps":null,"seconds":55}]')
				""", email.id());
		var csrf = token();
		var response = post("request", EmailOtpFixtures.signupRequest("a@EXAMPLE.COM"), csrf);
		var id = UUID.fromString(JSON.readTree(response.body()).get("challengeId").asString());
		assertThat(post("verify", verification(sender.messages.get(id)), csrf).statusCode()).isEqualTo(204);
		var me = JSON.readTree(get("/__otp_test__/me?userId=" + google.id()).body());
		assertThat(me.get("id").asString()).isEqualTo(email.id().toString());
		assertThat(me.get("data_generation").asLong()).isEqualTo(7);
		assertThat(jdbc.queryForObject("SELECT nickname FROM users WHERE id = ?", String.class, email.id())).isEqualTo("보존할 닉네임");
		assertThat(jdbc.queryForObject("SELECT id FROM routines WHERE user_id = ?", UUID.class, email.id())).isEqualTo(routine);
		assertThat(jdbc.queryForObject("SELECT (rest_intervals #>> '{0,seconds}')::int FROM user_workout_settings WHERE user_id = ?", Integer.class, email.id()))
				.isEqualTo(77);
		assertCounts(2, 3, 1, 2);
	}

	@Test
	void fiveMinuteExpiryAndSuccessfulConsumptionAreExactAndIrreversible() {
		var first = issue("a@example.com", "ip", "browser-a");
		CLOCK.advance(Duration.ofMinutes(5).minusNanos(1));
		assertThat(verify(first, "ip", "browser-a").id()).isNotNull();
		assertInvalid(() -> verify(first, "ip", "browser-a"));
		var second = issue("b@example.com", "ip", "browser-b");
		CLOCK.advance(Duration.ofMinutes(5));
		assertInvalid(() -> verify(second, "ip", "browser-b"));
		assertInvalid(() -> verify(second, "ip", "browser-b"));
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void sixtySecondResendRevokesOldCodeAndKeepsTheFailureBudget() {
		var first = issue("a@example.com", "ip", "browser");
		for (int index = 0; index < 3; index++) { assertInvalid(() -> wrong(first, "ip", "browser")); }
		CLOCK.advance(Duration.ofSeconds(60).minusMillis(1));
		assertLimited(() -> issue("a@example.com", "ip", "browser"));
		CLOCK.advance(Duration.ofMillis(1));
		var second = issue("a@example.com", "ip", "browser");
		assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_otp_limits", Integer.class)).isEqualTo(3);
		assertInvalid(() -> verify(first, "ip", "browser"));
		assertThat(verify(second, "ip", "browser").id()).isNotNull();
	}

	@Test
	void fifthWrongAttemptExhaustsTheBudgetAndResendCannotResetIt() {
		var message = issue("a@example.com", "ip", "browser");
		for (int index = 0; index < 5; index++) { assertInvalid(() -> wrong(message, "ip", "browser")); }
		assertLimited(() -> verify(message, "ip", "browser"));
		CLOCK.advance(Duration.ofSeconds(60));
		assertLimited(() -> issue("a@example.com", "ip", "browser"));
		CLOCK.advance(Duration.ofMinutes(29));
		var newMessage = issue("a@example.com", "ip", "browser");
		assertThat(verify(newMessage, "ip", "browser").id()).isNotNull();
	}

	@Test
	void oneIssuanceNeverGetsMoreThanFiveGuessesAcrossTheObservationWindowBoundary() {
		issue("a@example.com", "ip", "browser");
		CLOCK.advance(Duration.ofMinutes(29).plusSeconds(30));
		var message = issue("a@example.com", "ip", "browser");
		for (int index = 0; index < 4; index++) { assertInvalid(() -> wrong(message, "ip", "browser")); }
		CLOCK.advance(Duration.ofSeconds(30));
		assertInvalid(() -> wrong(message, "ip", "browser"));
		assertLimited(() -> verify(message, "ip", "browser"));
		assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_otp_challenges WHERE id = ?", Integer.class,
				message.issuanceId())).isEqualTo(5);
	}

	@Test
	void wrongMissingAndForeignBrowserChallengesHaveTheSameGenericRejection() throws Exception {
		var csrf = token();
		var response = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var message = sender.messages.get(UUID.fromString(JSON.readTree(response.body()).get("challengeId").asString()));
		var wrong = post("verify", Map.of("email", message.recipient(), "challengeId", message.issuanceId(), "code", different(message.code()), "deviceId", java.util.UUID.randomUUID()), csrf);
		var missing = post("verify", Map.of("email", message.recipient(), "challengeId", UUID.randomUUID(), "code", message.code(), "deviceId", java.util.UUID.randomUUID()), csrf);
		assertThat(wrong.statusCode()).isEqualTo(401);
		assertThat(missing.statusCode()).isEqualTo(401);
		assertThat(wrong.body()).isEqualTo(missing.body()).isEqualTo("{\"code\":\"OTP_INVALID\"}");
		assertThat(wrong.body().contains(message.code()) || wrong.body().contains(message.recipient())).isFalse();
		assertInvalid(() -> verify(message, "other-ip", "different-browser"));
		assertCounts(0, 0, 0, 0);
	}

	@Test
	void keyRotationInvalidatesIssuedCodesWithoutResettingFailureCounters() {
		var message = issue("a@example.com", "ip", "browser");
		assertInvalid(() -> wrong(message, "ip", "browser"));
		var rotated = new EmailOtpService(jdbc, application.getBean(PlatformTransactionManager.class),
				new OtpCrypto(OtpCryptoTests.randomKey()), sender, application.getBean(AccountProvisioningService.class), CLOCK, protection());
		assertInvalid(() -> rotated.verify(message.recipient(), message.issuanceId(), message.code(), "ip", "browser"));
		assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_otp_limits", Integer.class)).isEqualTo(2);
	}

	@Test
	void emailRequestLimitPersistsAcrossServerRestartAndRecoversAtTheWindowBoundary() {
		for (int index = 0; index < 5; index++) {
			issue("a@example.com", "ip", "browser"); CLOCK.advance(Duration.ofSeconds(60));
		}
		assertLimited(() -> issue("a@example.com", "ip", "browser"));
		application.close(); startApplication();
		assertLimited(() -> issue("a@example.com", "ip", "browser"));
		CLOCK.advance(Duration.ofHours(1).minusSeconds(300));
		assertThat(issue("a@example.com", "ip", "browser").issuanceId()).isNotNull();
	}

	@Test
	void requestWaitDistinguishesCooldownAndUsesTheLatestActiveLimit() throws Exception {
		var csrf = token();
		var email = "timing@example.test";
		var body = Map.of("email", email);
		var first = post("request", body, csrf);
		assertThat(first.statusCode()).isEqualTo(202);
		var issued = JSON.readTree(first.body()).get("requestWait");
		assertThat(issued.get("kind").asString()).isEqualTo("RESEND_COOLDOWN");
		assertThat(issued.get("checkedAt").asString()).isEqualTo(CLOCK.instant().toString());
		assertThat(issued.get("retryAt").asString()).isEqualTo(CLOCK.instant().plusSeconds(60).toString());
		var cooldown = post("request", body, csrf);
		assertThat(cooldown.statusCode()).isEqualTo(429);
		assertThat(JSON.readTree(cooldown.body()).get("requestWait")).isEqualTo(issued);

		var emailKey = protection().digest("request-email", protection().lookup(email));
		assertThat(jdbc.update("UPDATE email_otp_rate_limits SET window_started_at = ?, hits = 20 WHERE bucket_key <> ?",
				Timestamp.from(CLOCK.instant().minusSeconds(3570)), emailKey)).isOne();
		assertThat(jdbc.update("UPDATE email_otp_rate_limits SET window_started_at = ?, hits = 5 WHERE bucket_key = ?",
				Timestamp.from(CLOCK.instant().minusSeconds(2728)), emailKey)).isOne();
		var limited = post("request", body, csrf);
		assertThat(limited.statusCode()).isEqualTo(429);
		assertThat(limited.headers().firstValue("Retry-After")).contains("872");
		var wait = JSON.readTree(limited.body()).get("requestWait");
		assertThat(wait.get("kind").asString()).isEqualTo("REQUEST_LIMIT");
		assertThat(wait.get("retryAt").asString()).isEqualTo(CLOCK.instant().plusSeconds(872).toString());
		assertThat(sender.messages).hasSize(1);
		CLOCK.advance(Duration.ofSeconds(872));
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(202);
		assertThat(sender.messages).hasSize(2);
	}

	@Test
	void forwardedHeadersDoNotBypassThePersistentRequestIpLimit() throws Exception {
		var csrf = token();
		for (int index = 0; index < 20; index++) {
			var response = send("POST", "/api/v1/auth/email-otp/request", Map.of("email", "user" + index + "@example.com"),
					csrf, "198.51.100." + index);
			assertThat(response.statusCode()).isEqualTo(202);
		}
		var limited = send("POST", "/api/v1/auth/email-otp/request", EmailOtpFixtures.signupRequest("another@example.com"), csrf, "203.0.113.7");
		assertThat(limited.statusCode()).isEqualTo(429);
		assertThat(limited.headers().firstValue("Retry-After")).isPresent();
		assertThat(sender.messages.size()).isEqualTo(20);
	}

	@Test
	void deliveryFailuresAndCooldownRequestsConsumeIssuanceBudgetButLatestCodeStillVerifies() throws Exception {
		var csrf = token();
		var body = EmailOtpFixtures.signupRequest("timing-review@example.test");
		var started = CLOCK.instant();
		sender.mode = "FAIL";
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(503);
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(429);
		CLOCK.advance(Duration.ofSeconds(60));
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(503);
		sender.mode = "ACCEPT";
		CLOCK.advance(Duration.ofMinutes(14));
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(202);
		CLOCK.advance(Duration.ofMinutes(8).plusSeconds(9));
		var fifth = post("request", body, csrf);
		assertThat(fifth.statusCode()).isEqualTo(202);
		var response = JSON.readTree(fifth.body());
		assertThat(response.at("/requestWait/kind").asString()).isEqualTo("REQUEST_LIMIT");
		assertThat(response.at("/requestWait/retryAt").asString()).isEqualTo(started.plusSeconds(3600).toString());
		var id = UUID.fromString(response.get("challengeId").asString());
		assertThat(post("request", body, csrf).statusCode()).isEqualTo(429);
		assertThat(post("verify", verification(sender.messages.get(id)), csrf).statusCode()).isEqualTo(204);
	}

	@Test
	void verificationIpLimitIsIndependentOfEmailAndPurposeIsLoginOnly() {
		for (int index = 0; index < 100; index++) {
			var email = "user" + index + "@example.com";
			assertInvalid(() -> service.verify(email, UUID.randomUUID(), "000000", "same-ip", "browser"));
		}
		assertLimited(() -> service.verify("next@example.com", UUID.randomUUID(), "000000", "same-ip", "browser"));
		CLOCK.advance(Duration.ofMinutes(15));
		assertInvalid(() -> service.verify("recovered@example.com", UUID.randomUUID(), "000000", "same-ip", "browser"));
		assertThat(jdbc.queryForList("SELECT DISTINCT purpose FROM email_otp_rate_limits", String.class)).containsExactly("LOGIN");
	}

	@Test
	void parallelVerifyProducesOnlyOneAuthenticatedSessionAndNoOldIdAuthentication() throws Exception {
		var csrf = token(); var anonymous = cookie();
		var response = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var message = sender.messages.get(UUID.fromString(JSON.readTree(response.body()).get("challengeId").asString()));
		try (var executor = Executors.newFixedThreadPool(4)) {
			var gate = new CountDownLatch(1);
			var futures = new ArrayList<Future<HttpResponse<String>>>();
			for (int index = 0; index < 4; index++) {
				futures.add(executor.submit(() -> { gate.await(); return post("verify", verification(message), csrf); }));
			}
			gate.countDown();
			var responses = new ArrayList<HttpResponse<String>>();
			for (var future : futures) { responses.add(future.get(20, TimeUnit.SECONDS)); }
			assertThat(responses.stream().filter(value -> value.statusCode() == 204).count()).isEqualTo(1);
			var winner = responses.stream().filter(value -> value.statusCode() == 204).findFirst().orElseThrow();
			var cookie = winner.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("SESSION=") && !value.startsWith("SESSION=;"))
					.reduce((first, second) -> second).orElseThrow().split(";", 2)[0];
			try (var browser = HttpClient.newHttpClient()) {
				assertThat(browser.send(HttpRequest.newBuilder(uri("/__otp_test__/me")).header("Cookie", cookie).GET().build(),
						HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
				assertThat(browser.send(HttpRequest.newBuilder(uri("/__otp_test__/me")).header("Cookie", "SESSION=" + anonymous).GET().build(),
						HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
			}
			assertCounts(1, 1, 0, 1);
		}
	}

	@Test
	void concurrentRequestsReserveOneIntentAndVerifyResendRaceNeverReactivatesOldCode() throws Exception {
		try (var executor = Executors.newFixedThreadPool(4)) {
			var gate = new CountDownLatch(1); var accepted = new AtomicInteger();
			var futures = new ArrayList<Future<?>>();
			for (int index = 0; index < 4; index++) {
				futures.add(executor.submit(() -> {
					await(gate);
					try { issue("a@example.com", "ip", "browser"); accepted.incrementAndGet(); }
					catch (OtpFailure failure) { assertThat(failure.status).isEqualTo(429); }
				}));
			}
			gate.countDown(); for (var future : futures) { future.get(15, TimeUnit.SECONDS); }
			assertThat(accepted.get()).isEqualTo(1); assertThat(sender.messages.size()).isEqualTo(1);
			var old = sender.messages.values().iterator().next();
			CLOCK.advance(Duration.ofSeconds(60));
			var race = new CountDownLatch(1);
			var verify = executor.submit(() -> {
				await(race); try { verify(old, "ip", "browser"); } catch (OtpFailure failure) { assertThat(failure.status).isEqualTo(401); }
			});
			var resend = executor.submit(() -> { await(race); issue("a@example.com", "ip", "browser"); });
			race.countDown(); verify.get(15, TimeUnit.SECONDS); resend.get(15, TimeUnit.SECONDS);
			assertInvalid(() -> verify(old, "ip", "browser"));
			assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isLessThanOrEqualTo(1);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges WHERE state = 'ACTIVE'", Integer.class)).isEqualTo(1);
		}
	}

	@Test
	void lateAcceptedSendCannotActivateASupersededPendingIntent() throws Exception {
		var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var calls = new AtomicInteger();
		sender.action = message -> { if (calls.incrementAndGet() == 1) { entered.countDown(); await(release); } };
		try (var executor = Executors.newSingleThreadExecutor()) {
			var first = executor.submit(() -> service.request("a@example.com", "ip", "browser"));
			try {
				assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
				var pending = sender.messages.values().iterator().next();
				assertInvalid(() -> verify(pending, "ip", "browser"));
				CLOCK.advance(Duration.ofSeconds(60));
				var second = issue("a@example.com", "ip", "browser");
				release.countDown();
				assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(OtpFailure.class);
				assertInvalid(() -> verify(pending, "ip", "browser"));
				assertThat(verify(second, "ip", "browser").id()).isNotNull();
			} finally { release.countDown(); }
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"FAIL", "TIMEOUT", "CRASH"})
	void failedOrUncertainMailIntentsNeverAuthenticateAndRecoverWithANewIssuance(String mode) {
		sender.mode = mode;
		assertThatThrownBy(() -> service.request("a@example.com", "ip", "browser")).isInstanceOf(
				"CRASH".equals(mode) ? EmailOtpFixtures.SimulatedCrash.class : OtpFailure.class);
		var old = sender.messages.values().iterator().next();
		assertInvalid(() -> verify(old, "ip", "browser"));
		assertCounts(0, 0, 0, 0);
		sender.mode = "ACCEPT"; CLOCK.advance(Duration.ofSeconds(60));
		var fresh = issue("a@example.com", "ip", "browser");
		assertThat(verify(fresh, "ip", "browser").id()).isNotNull();
	}

	@Test
	void acceptedMailWithDatabaseActivationFailureRemainsPendingAndRecoversSafely() {
		trigger("email_otp_challenges", "NEW.state = 'ACTIVE'");
		try {
			assertThatThrownBy(() -> service.request("a@example.com", "ip", "browser"))
					.isInstanceOf(org.springframework.dao.DataAccessException.class);
			var message = sender.messages.values().iterator().next();
			assertThat(jdbc.queryForObject("SELECT state FROM email_otp_challenges", String.class)).isEqualTo("PENDING");
			assertInvalid(() -> verify(message, "ip", "browser"));
		} finally { jdbc.execute("DROP TRIGGER otp_test_fail ON email_otp_challenges"); }
		CLOCK.advance(Duration.ofSeconds(60));
		assertThat(verify(issue("a@example.com", "ip", "browser"), "ip", "browser").id()).isNotNull();
	}

	@Test
	void consumeDatabaseFailureRollsBackAndAccountFailureConsumesWithoutGrantingSession() throws Exception {
		var csrf = token();
		var request = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var message = sender.messages.get(UUID.fromString(JSON.readTree(request.body()).get("challengeId").asString()));
		trigger("email_otp_challenges", "NEW.state = 'CONSUMED'");
		try { assertThat(post("verify", verification(message), csrf).statusCode()).isEqualTo(503); }
		finally { jdbc.execute("DROP TRIGGER otp_test_fail ON email_otp_challenges"); }
		assertCounts(0, 0, 0, 0);
		trigger("user_workout_settings", "TRUE");
		try { assertThat(post("verify", verification(message), csrf).statusCode()).isEqualTo(503); }
		finally { jdbc.execute("DROP TRIGGER otp_test_fail ON user_workout_settings"); }
		assertCounts(0, 0, 0, 0);
		assertThat(get("/__otp_test__/me").statusCode()).isEqualTo(401);
		assertThat(post("verify", verification(message), csrf).statusCode()).isEqualTo(401);
		CLOCK.advance(Duration.ofSeconds(60));
		var retry = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var fresh = sender.messages.get(UUID.fromString(JSON.readTree(retry.body()).get("challengeId").asString()));
		assertThat(post("verify", verification(fresh), csrf).statusCode()).isEqualTo(204);
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void sessionDatabaseFailureCannotCreateAReusableAuthenticatedCookie() throws Exception {
		var csrf = token(); var requested = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var message = sender.messages.get(UUID.fromString(JSON.readTree(requested.body()).get("challengeId").asString()));
		trigger("spring_session_attributes", "NEW.attribute_name = 'SPRING_SECURITY_CONTEXT'");
		try {
			var response = post("verify", verification(message), csrf);
			assertThat(response.statusCode()).withFailMessage("Session failure response status %s; attribute names %s",
					response.statusCode(), jdbc.queryForList("SELECT attribute_name FROM spring_session_attributes", String.class))
					.isGreaterThanOrEqualTo(500);
		}
		finally { jdbc.execute("DROP TRIGGER otp_test_fail ON spring_session_attributes"); }
		assertCounts(1, 1, 0, 1);
		assertThat(get("/__otp_test__/me").statusCode()).isEqualTo(401);
		CLOCK.advance(Duration.ofSeconds(60));
		var newCsrf = token(); var retry = post("request", EmailOtpFixtures.signupRequest("a@example.com"), newCsrf);
		var fresh = sender.messages.get(UUID.fromString(JSON.readTree(retry.body()).get("challengeId").asString()));
		assertThat(post("verify", verification(fresh), newCsrf).statusCode()).isEqualTo(204);
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void missingConfigurationAndAmbientTransactionsFailClosed() {
		sender.available = false;
		assertThatThrownBy(() -> issue("a@example.com", "ip", "browser")).isInstanceOf(OtpFailure.class).hasMessage("OTP_UNAVAILABLE");
		assertThat(sender.messages).isEmpty();
		var weak = new EmailOtpService(jdbc, application.getBean(PlatformTransactionManager.class), new OtpCrypto(""), sender,
				application.getBean(AccountProvisioningService.class), CLOCK, protection());
		assertThatThrownBy(() -> weak.verify("a@example.com", UUID.randomUUID(), "000000", "ip", "browser"))
				.isInstanceOf(OtpFailure.class).hasMessage("OTP_UNAVAILABLE");
		assertThatThrownBy(() -> new TransactionTemplate(application.getBean(PlatformTransactionManager.class))
				.execute(status -> service.request("a@example.com", "ip", "browser")))
				.isInstanceOf(IllegalStateException.class);
		assertCounts(0, 0, 0, 0);
	}

	@Test
	void leadingZeroCodeIsPreservedThroughHmacDatabaseAndVerification() {
		var crypto = new OtpCrypto(HMAC_KEY, new java.security.SecureRandom() {
			@Override public int nextInt(int bound) { return 7; }
		});
		var leading = new EmailOtpService(jdbc, application.getBean(PlatformTransactionManager.class), crypto,
				sender, application.getBean(AccountProvisioningService.class), CLOCK, protection());
		var id = leading.request("a@example.com", "ip", "browser");
		var message = sender.messages.get(id);
		assertThat(message.code().length()).isEqualTo(6);
		assertThat(message.code().startsWith("00000")).isTrue();
		assertThat(verifyWithDocuments(leading, message, "ip", "browser").id()).isNotNull();
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void emailVerificationRateCapsEvenAlreadyProvenButPreviouslyClaimedBrowserRetries() {
		var first = issue("a@example.com", "ip", "browser");
		verify(first, "ip", "browser");
		CLOCK.advance(Duration.ofSeconds(60));
		var another = issue("a@example.com", "ip", "browser");
		for (int index = 0; index < 19; index++) { assertInvalid(() -> verify(another, "ip", "browser")); }
		assertLimited(() -> verify(another, "ip", "browser"));
		CLOCK.advance(Duration.ofMinutes(14));
		assertInvalid(() -> verify(another, "ip", "browser"));
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void interruptionAfterConsumptionRequiresNewBrowserProofAndNeverReplaysTheCode() throws Exception {
		var csrf = token(); var requested = post("request", EmailOtpFixtures.signupRequest("a@example.com"), csrf);
		var message = sender.messages.get(UUID.fromString(JSON.readTree(requested.body()).get("challengeId").asString()));
		var stored = application.getBean(org.springframework.session.SessionRepository.class).findById(cookie());
		String nonce = stored.getAttribute(EmailOtpController.class.getName() + ".browserNonce");
		var interruptedAccounts = org.mockito.Mockito.spy(application.getBean(AccountProvisioningService.class));
		org.mockito.Mockito.doThrow(new EmailOtpFixtures.SimulatedCrash()).when(interruptedAccounts)
				.provisionForLogin(org.mockito.ArgumentMatchers.any(VerifiedIdentity.class), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.nullable(com.overload.overload_server.account.SignupDocuments.Presented.class));
		var interrupted = new EmailOtpService(jdbc, application.getBean(PlatformTransactionManager.class),
				new OtpCrypto(HMAC_KEY), sender, interruptedAccounts, CLOCK, protection());
		assertThatThrownBy(() -> interrupted.verify(message.recipient(), message.issuanceId(), message.code(), "ip", nonce))
				.isInstanceOf(EmailOtpFixtures.SimulatedCrash.class);
		assertCounts(0, 0, 0, 0);
		assertThat(jdbc.queryForObject("SELECT state FROM email_otp_challenges", String.class)).isEqualTo("CONSUMED");
		assertThat(get("/__otp_test__/me").statusCode()).isEqualTo(401);
		assertThat(post("verify", verification(message), csrf).statusCode()).isEqualTo(401);
		CLOCK.advance(Duration.ofMinutes(5));
		cleanup();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_login_claims", Integer.class)).isOne();
		var blocked = post("request", EmailOtpFixtures.signupRequest("b@example.com"), csrf);
		var blockedMessage = sender.messages.get(UUID.fromString(JSON.readTree(blocked.body()).get("challengeId").asString()));
		assertThat(post("verify", verification(blockedMessage), csrf).statusCode()).isEqualTo(401);
		assertThat(send("POST", "/api/v1/auth/logout", Map.of(), csrf, null).statusCode()).isEqualTo(204);
		cleanup();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_login_claims", Integer.class)).isZero();
		assertThat(jdbc.queryForList("SELECT id FROM email_otp_challenges", UUID.class)).containsExactly(blockedMessage.issuanceId());
		CLOCK.advance(Duration.ofSeconds(60));
		var freshCsrf = token(); var retry = post("request", EmailOtpFixtures.signupRequest("a@example.com"), freshCsrf);
		var fresh = sender.messages.get(UUID.fromString(JSON.readTree(retry.body()).get("challengeId").asString()));
		assertThat(post("verify", verification(fresh), freshCsrf).statusCode()).isEqualTo(204);
		assertCounts(1, 1, 0, 1);
	}

	@Test
	void cleanupAtExpiryKeepsLiveOtpAndAuthenticatedSessionAndIsRepeatable() throws Exception {
		var expired = issue("expired@example.com", "expired-ip", "expired-browser");
		var csrf = token();
		var requested = post("request", EmailOtpFixtures.signupRequest("consumed@example.com"), csrf);
		var consumed = sender.messages.get(UUID.fromString(JSON.readTree(requested.body()).get("challengeId").asString()));
		assertThat(post("verify", verification(consumed), csrf).statusCode()).isEqualTo(204);
		CLOCK.advance(Duration.ofMinutes(5).minusMillis(1));
		var live = issue("live@example.com", "live-ip", "live-browser");
		cleanup();
		assertThat(jdbc.queryForList("SELECT id FROM email_otp_challenges", UUID.class))
				.containsExactlyInAnyOrder(expired.issuanceId(), consumed.issuanceId(), live.issuanceId());
		CLOCK.advance(Duration.ofMillis(1));
		cleanup();
		cleanup();
		assertThat(jdbc.queryForList("SELECT id FROM email_otp_challenges", UUID.class)).containsExactly(live.issuanceId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_login_claims", Integer.class)).isZero();
		assertThat(jdbc.queryForList("SELECT active_challenge_id FROM email_otp_limits WHERE active_challenge_id IS NOT NULL", UUID.class))
				.containsExactly(live.issuanceId());
		assertThat(get("/api/v1/auth/session").statusCode()).isEqualTo(200);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities WHERE provider='email'", Integer.class)).isOne();
		verify(live, "live-ip", "live-browser");
	}

	@Test
	void cleanupPreservesLiveRateAndFailureBudgetsUntilTheirWindowsEnd() {
		cleanup();
		var expiredIp = seedRate("request-ip", "old-ip", 20, Duration.ofHours(1));
		var expiredEmail = seedRate("request-email", "old@example.com", 5, Duration.ofHours(1));
		var activeIp = seedRate("request-ip", "blocked-ip", 20, Duration.ofHours(1).minusMillis(1));
		var activeEmail = seedRate("request-email", "blocked@example.com", 5, Duration.ofHours(1).minusMillis(1));
		var recentVerify = seedRate("verify-ip", "verify-ip", 100, Duration.ofMinutes(15));
		var failureKey = protection().lookup("failed@example.com");
		var cooldownKey = protection().lookup("cooldown@example.com");
		jdbc.update("INSERT INTO email_otp_limits (email_key, purpose, failed_attempts, failure_window_end) VALUES (?, 'LOGIN', 5, ?)",
				failureKey, Timestamp.from(CLOCK.instant().plusMillis(1)));
		jdbc.update("""
				INSERT INTO email_otp_limits (email_key, purpose, last_issued_at, failure_window_end)
				VALUES (?, 'LOGIN', ?, ?)
				""", cooldownKey, Timestamp.from(CLOCK.instant().minus(OtpChallenges.RESEND_DELAY).plusMillis(1)),
				Timestamp.from(CLOCK.instant()));

		cleanup();
		assertThat(jdbc.queryForList("SELECT bucket_key FROM email_otp_rate_limits", String.class))
				.containsExactlyInAnyOrder(activeIp, activeEmail, recentVerify).doesNotContain(expiredIp, expiredEmail);
		assertThat(jdbc.queryForList("SELECT email_key FROM email_otp_limits", String.class)).containsExactlyInAnyOrder(failureKey, cooldownKey);
		assertLimited(() -> issue("new@example.com", "blocked-ip", "browser"));
		assertLimited(() -> issue("blocked@example.com", "fresh-ip", "browser"));
		assertLimited(() -> issue("failed@example.com", "fresh-ip", "browser"));
		CLOCK.advance(Duration.ofMillis(1));
		cleanup();
		assertThat(jdbc.queryForList("SELECT bucket_key FROM email_otp_rate_limits", String.class)).doesNotContain(activeIp, activeEmail);
		assertThat(jdbc.queryForList("SELECT email_key FROM email_otp_limits", String.class)).doesNotContain(failureKey, cooldownKey);
	}

	@Test
	void productionProfileSchedulesCleanupWithoutTheWorkoutJobs() throws Exception {
		var expiredIp = seedRate("request-ip", "schedule-fixture", 20, Duration.ofDays(2));
		try (var production = new SpringApplicationBuilder(OverloadServerApplication.class)
				.web(WebApplicationType.SERVLET).run("--spring.profiles.active=production",
						"--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
						"--spring.datasource.username=" + POSTGRES.getUsername(),
						"--spring.datasource.password=" + POSTGRES.getPassword(),
						"--server.address=127.0.0.1", "--server.port=0", "--spring.session.jdbc.cleanup-cron=-",
						"--overload.workout.review.enabled=false", "--overload.workout.expiry.enabled=false",
						"--overload.auth.cleanup.cron=*/1 * * * * *", "--OTP_EMAIL_ENABLED=false", "--GOOGLE_OIDC_ENABLED=false")) {
			assertThat(production.getBean(TemporaryAuthCleanupJob.class)).isNotNull();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (jdbc.queryForList("SELECT bucket_key FROM email_otp_rate_limits", String.class).contains(expiredIp)
					&& System.nanoTime() < deadline) {
				Thread.sleep(100);
			}
			assertThat(jdbc.queryForList("SELECT bucket_key FROM email_otp_rate_limits", String.class)).doesNotContain(expiredIp);
		}
	}

	@Test
	void cleanupSkipsLockedOtpAndRollsBackOnFailureWithoutBlockingLogin() throws Exception {
		var expired = issue("locked@example.com", "locked-ip", "locked-browser");
		CLOCK.advance(Duration.ofMinutes(5));
		var transaction = new TransactionTemplate(application.getBean(PlatformTransactionManager.class));
		var acquired = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var locked = executor.submit(() -> transaction.executeWithoutResult(status -> {
				jdbc.queryForObject("SELECT id FROM email_otp_challenges WHERE id = ? FOR UPDATE", UUID.class, expired.issuanceId());
				acquired.countDown();
				await(release);
			}));
			try {
				await(acquired);
				cleanup();
				assertThat(jdbc.queryForList("SELECT id FROM email_otp_challenges", UUID.class)).containsExactly(expired.issuanceId());
			} finally { release.countDown(); }
			locked.get(15, TimeUnit.SECONDS);
		}
		jdbc.execute("""
				CREATE FUNCTION otp_cleanup_test_fail() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'private cleanup failure details'; END $$
				""");
		jdbc.execute("CREATE TRIGGER otp_cleanup_test_fail BEFORE DELETE ON email_otp_challenges FOR EACH ROW EXECUTE FUNCTION otp_cleanup_test_fail()");
		try {
			cleanup();
			assertThat(jdbc.queryForList("SELECT active_challenge_id FROM email_otp_limits", UUID.class)).containsExactly(expired.issuanceId());
			var csrf = token();
			var requested = post("request", EmailOtpFixtures.signupRequest("separate@example.com"), csrf);
			assertThat(requested.statusCode()).isEqualTo(202);
			var valid = sender.messages.get(UUID.fromString(JSON.readTree(requested.body()).get("challengeId").asString()));
			assertThat(post("verify", verification(valid), csrf).statusCode()).isEqualTo(204);
		} finally {
			jdbc.execute("DROP TRIGGER otp_cleanup_test_fail ON email_otp_challenges");
			jdbc.execute("DROP FUNCTION otp_cleanup_test_fail()");
		}
		cleanup();
		assertThat(jdbc.queryForList("SELECT id FROM email_otp_challenges", UUID.class)).doesNotContain(expired.issuanceId());
	}

	private static void cleanup() {
		application.getBean(TemporaryAuthCleanupJob.class).cleanExpired();
	}

	private static EmailProtection protection() { return application.getBean(EmailProtection.class); }

	private static String seedRate(String scope, String value, int hits, Duration age) {
		var key = scope.endsWith("-email") ? protection().digest(scope, protection().lookup(value)) : OtpCrypto.identifier(scope, value);
		jdbc.update("INSERT INTO email_otp_rate_limits VALUES (?, 'LOGIN', ?, ?)", key, Timestamp.from(CLOCK.instant().minus(age)), hits);
		return key;
	}

	@Test
	void twoDifferentEmailsInTheSameAnonymousBrowserCannotRaceIntoTwoAccounts() throws Exception {
		var first = issue("a@example.com", "ip", "browser");
		var second = issue("b@example.com", "ip", "browser");
		try (var executor = Executors.newFixedThreadPool(2)) {
			var gate = new CountDownLatch(1); var successes = new AtomicInteger();
			var futures = new ArrayList<Future<?>>();
			for (var message : List.of(first, second)) {
				futures.add(executor.submit(() -> {
					await(gate);
					try { verify(message, "ip", "browser"); successes.incrementAndGet(); }
					catch (OtpFailure failure) { assertThat(failure.status).isEqualTo(401); }
				}));
			}
			gate.countDown(); for (var future : futures) { future.get(15, TimeUnit.SECONDS); }
			assertThat(successes.get()).isEqualTo(1); assertCounts(1, 1, 0, 1);
		}
	}

	@Test
	void schemaHasDurableConstraintsAndIndexesAndMigrationIsNotRepeated() {
		var flyway = application.getBean(Flyway.class);
		assertThat(flyway.info().applied()).anySatisfy(migration ->
				assertThat(migration.getScript()).isEqualTo("V4__create_email_otp.sql"));
		assertThat(flyway.migrate().migrationsExecuted).isZero();
		assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE tablename = 'email_otp_challenges'", String.class))
				.contains("email_otp_challenges_pkey", "email_otp_challenges_expiry_index")
				.doesNotContain("email_otp_challenges_login_recipient_index");
		assertThat(jdbc.queryForList("""
				SELECT column_name FROM information_schema.columns
				WHERE table_name IN ('email_otp_challenges', 'google_signup_attempts', 'auth_identities')
				AND column_name IN ('recipient', 'email')
				""", String.class)).isEmpty();
		assertThatThrownBy(() -> jdbc.update("INSERT INTO email_otp_rate_limits VALUES (?, 'LINK', CURRENT_TIMESTAMP, 0)", "0".repeat(64)))
				.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
	}

	@Test
	void exhaustedIpDoesNotTouchAnEmailGuardOrBudget() {
		var ip = "192.0.2.20";
		seedRate("request-ip", ip, 20, Duration.ZERO);
		assertLimited(() -> service.request("new@example.test", ip, "new-browser"));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_limits", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_rate_limits", Integer.class)).isOne();
		assertThat(sender.messages).isEmpty();

		var message = issue("active@example.test", "192.0.2.21", "active-browser");
		seedRate("verify-ip", ip, 100, Duration.ZERO);
		assertLimited(() -> verify(message, ip, "active-browser"));
		assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_otp_challenges WHERE id = ?",
				Integer.class, message.issuanceId())).isZero();
		assertThat(jdbc.queryForList("SELECT bucket_key FROM email_otp_rate_limits", String.class))
				.doesNotContain(protection().digest("verify-email", protection().lookup(message.recipient())));
		verify(message, "192.0.2.21", "active-browser");
	}

	@Test
	void rotatesSearchAndAesKeysOnlyAfterLiveAuthenticationWindowsClose() {
		var email = "protected@example.test";
		var message = issue(email, "rotation-ip", "rotation-browser");
		var user = verify(message, "rotation-ip", "rotation-browser").id();
		var original = protection();
		var replacement = new EmailProtection(OtpCryptoTests.randomKey(), OtpCryptoTests.randomKey(), 2, HMAC_KEY);
		var manager = application.getBean(PlatformTransactionManager.class);
		var oldCheck = jdbc.queryForObject("SELECT key_check FROM email_key_configuration", byte[].class);
		assertThatThrownBy(() -> EmailKeyConfiguration.verify(replacement, oldCheck)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> EmailKeyRotation.rotate(jdbc, manager, original, replacement, CLOCK.instant()))
				.isInstanceOf(IllegalStateException.class);
		var oldLookup = original.lookup(email);
		assertThat(jdbc.queryForObject("SELECT subject FROM auth_identities WHERE user_id = ?", String.class, user)).isEqualTo(oldLookup);
		var before = jdbc.queryForObject("SELECT email_ciphertext FROM auth_identities WHERE user_id = ?", byte[].class, user);
		assertThat(original.decrypt(before, oldLookup)).isEqualTo(email);
		CLOCK.advance(Duration.ofHours(1));
		try {
			assertThat(EmailKeyRotation.rotate(jdbc, manager, original, replacement, CLOCK.instant())).isEqualTo(1);
			var reindexed = replacement.lookup(email);
			assertThat(reindexed).isNotEqualTo(oldLookup);
			assertThat(jdbc.queryForObject("SELECT subject FROM auth_identities WHERE user_id = ?", String.class, user)).isEqualTo(reindexed);
			var updated = jdbc.queryForObject("SELECT email_ciphertext FROM auth_identities WHERE user_id = ?", byte[].class, user);
			assertThat(replacement.decrypt(updated, reindexed)).isEqualTo(email);
			var check = jdbc.queryForObject("SELECT key_check FROM email_key_configuration", byte[].class);
			assertThatThrownBy(() -> EmailKeyConfiguration.verify(original, check)).isInstanceOf(IllegalStateException.class);
			EmailKeyConfiguration.verify(replacement, check);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM email_otp_challenges", Integer.class)).isZero();
		} finally {
			// Restore the fixture's key validation row for the following isolated cases.
			jdbc.update("UPDATE email_key_configuration SET key_check = ? WHERE singleton", oldCheck);
		}
	}

	private OtpEmailSender.Message issue(String email, String ip, String browser) {
		return sender.messages.get(service.request(email, ip, browser));
	}
	private com.overload.overload_server.account.Account verify(OtpEmailSender.Message message, String ip, String browser) {
		return verifyWithDocuments(service, message, ip, browser);
	}
	private static com.overload.overload_server.account.Account verifyWithDocuments(EmailOtpService target,
			OtpEmailSender.Message message, String ip, String browser) {
		var documents = new com.overload.overload_server.account.SignupDocuments("1.0", "1.0").presentedNow();
		return target.verifyLogin(message.recipient(), message.issuanceId(), message.code(), ip, browser, () -> {}, documents).account();
	}
	private void wrong(OtpEmailSender.Message message, String ip, String browser) {
		service.verify(message.recipient(), message.issuanceId(), different(message.code()), ip, browser);
	}
	private static String different(String code) { return (code.charAt(0) == '0' ? "1" : "0") + code.substring(1); }
	private static void assertInvalid(Runnable operation) {
		assertThatThrownBy(operation::run).isInstanceOfSatisfying(OtpFailure.class, error -> assertThat(error.status).isEqualTo(401));
	}
	private static void assertLimited(Runnable operation) {
		assertThatThrownBy(operation::run).isInstanceOfSatisfying(OtpFailure.class, error -> {
			assertThat(error.status).isEqualTo(429); assertThat(error.retryAfter).isPositive();
		});
	}
	private static void await(CountDownLatch latch) {
		try { if (!latch.await(15, TimeUnit.SECONDS)) { throw new AssertionError("Test coordination timeout"); } }
		catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError("Test interrupted"); }
	}
	private static void assertCounts(int users, int identities, int routines, int settings) {
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(users);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities", Integer.class)).isEqualTo(identities);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM routines", Integer.class)).isEqualTo(routines);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_workout_settings", Integer.class)).isEqualTo(settings);
	}
	private static void trigger(String table, String condition) {
		jdbc.execute("""
				CREATE OR REPLACE FUNCTION otp_test_fail() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'otp test SQL failure' USING ERRCODE = '23514'; END $$
				""");
		jdbc.execute("CREATE TRIGGER otp_test_fail BEFORE INSERT OR UPDATE ON " + table
				+ " FOR EACH ROW WHEN (" + condition + ") EXECUTE FUNCTION otp_test_fail()");
	}
	private static Map<String, Object> verification(OtpEmailSender.Message message) {
		return Map.of("email", message.recipient(), "challengeId", message.issuanceId(), "code", message.code(), "deviceId", java.util.UUID.randomUUID());
	}
	private String token() throws Exception { return JSON.readTree(get("/api/v1/auth/csrf").body()).get("token").asString(); }
	private String cookie() {
		return cookies.getCookieStore().getCookies().stream().filter(value -> value.getName().equals("SESSION"))
				.findFirst().orElseThrow().getValue();
	}
	private HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null, null); }
	private HttpResponse<String> post(String suffix, Object body, String csrf) throws Exception {
		return send("POST", "/api/v1/auth/email-otp/" + suffix, body, csrf, null);
	}
	private HttpResponse<String> send(String method, String path, Object body, String csrf, String forwarded) throws Exception {
		var builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20));
		if (csrf != null) { builder.header("X-CSRF-TOKEN", csrf); }
		if (forwarded != null) { builder.header("X-Forwarded-For", forwarded); }
		if (body != null) { builder.header("Content-Type", "application/json"); }
		return client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
	}
	private static URI uri(String path) {
		return URI.create("http://127.0.0.1:" + ((WebServerApplicationContext) application).getWebServer().getPort() + path);
	}

}
