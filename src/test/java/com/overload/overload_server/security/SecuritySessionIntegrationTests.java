package com.overload.overload_server.security;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.testfixture.SecurityFixtures;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.overload.testfixture.SecurityFixtures.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("postgres")
@Testcontainers
class SecuritySessionIntegrationTests {

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_security_test").withUsername("overload_test")
			.withPassword(UUID.randomUUID().toString());

	@TempDir
	static Path temporaryDirectory;
	static ConfigurableApplicationContext application;
	static JdbcTemplate jdbc;
	static final JsonMapper JSON = JsonMapper.builder().build();
	CookieManager cookies;
	HttpClient client;

	@BeforeAll
	static void start() {
		CLOCK.reset();
		application = startApplication(true, false);
		jdbc = application.getBean(JdbcTemplate.class);
		com.overload.testfixture.EmailOtpFixtures.insertMember(application,SecurityFixtures.USER_ID);
	}

	@BeforeEach
	void isolateSessionState() {
		CLOCK.reset();
		// This container belongs solely to this test class; never the Compose development database.
		jdbc.update("DELETE FROM spring_session");
		cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
		client = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
	}

	@AfterAll
	static void stop() {
		if (application != null) {
			application.close();
		}
	}

	@AfterEach
	void closeClient() {
		if (client != null) {
			client.close();
		}
	}

	@Test
	void unauthenticatedPrivateApiReturnsJson401WithoutRedirectOrCredentialLogin() throws Exception {
		var response = request("GET", "/api/v1/private", null);
		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(response.body()).isEqualTo("{\"code\":\"AUTHENTICATION_REQUIRED\"}");
		assertThat(response.headers().firstValue("Location")).isEmpty();
		assertThat(request("GET", "/login", null).statusCode()).isEqualTo(401);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
		assertThat(request("POST", "/api/v1/private", null).statusCode()).isEqualTo(401);
		// CSRF may create an anonymous session for unsafe requests; it must not become a long-lived login.
		assertThat(jdbc.queryForObject("SELECT principal_name IS NULL AND max_inactive_interval = 1800 FROM spring_session",
				Boolean.class)).isTrue();
	}

	@Test
	void healthContractPreservedWithSecurityAndCsrfEnabled() throws Exception {
		assertThat(request("GET", "/api/v1/health", null).body()).isEqualTo("{\"status\":\"UP\"}");
		assertThat(request("GET", "/api/v1/health", null).statusCode()).isEqualTo(200);
		assertThat(request("POST", "/api/v1/health", null).statusCode()).isEqualTo(405);
	}

	@Test
	void sessionSavedInPostgresReusedAndSessionFixationPrevented() throws Exception {
		var token = token();
		var anonymousId = sessionId();
		assertThat(jdbc.queryForObject("SELECT max_inactive_interval FROM spring_session WHERE session_id = ?",
				Integer.class, anonymousId)).isEqualTo(1800);
		var login = request("POST", "/__test__/login", token);
		assertThat(login.statusCode()).isEqualTo(204);
		assertThat(sessionId()).isNotEqualTo(anonymousId);
		assertThat(jdbc.queryForObject("SELECT principal_name FROM spring_session WHERE session_id = ?",
				String.class, sessionId())).isEqualTo(SecurityFixtures.USER_ID.toString());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session_attributes", Integer.class)).isGreaterThanOrEqualTo(2);
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		assertThat(requestWithCookie("GET", "/__test__/me", anonymousId).statusCode()).isEqualTo(401);
		assertPersistentCookie(login, 90 * 24 * 60 * 60, false);
	}

	@Test
	void csrfRequiredAndRotatedAfterAuthenticationAndLogout() throws Exception {
		var before = token();
		assertThat(request("POST", "/__test__/login", before).statusCode()).isEqualTo(204);
		assertThat(request("POST", "/__test__/mutate", null).statusCode()).isEqualTo(403);
		assertThat(request("POST", "/__test__/mutate", "invalid").body()).contains("CSRF_INVALID");
		assertThat(request("POST", "/__test__/mutate", before).statusCode()).isEqualTo(403);
		var after = token();
		assertThat(request("POST", "/__test__/mutate", after).statusCode()).isEqualTo(204);
		assertThat(request("GET", "/__test__/denied", null).body()).contains("ACCESS_DENIED");
		var oldId = sessionId();
		var logout = request("POST", "/api/v1/auth/logout", after);
		assertThat(logout.statusCode()).isEqualTo(204);
		assertThat(logout.headers().allValues("Set-Cookie").toString()).contains("Max-Age=0");
		assertThat(requestWithCookie("GET", "/__test__/me", oldId).statusCode()).isEqualTo(401);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
		var fresh = token();
		assertThat(request("POST", "/__test__/login", after).statusCode()).isEqualTo(401);
		assertThat(request("POST", "/__test__/login", fresh).statusCode()).isEqualTo(204);
	}

	@Test
	void absoluteExpiryIsNotSlidingAcrossActivityRotationOrReauthentication() throws Exception {
		login();
		var original = JSON.readTree(request("GET", "/__test__/me", null).body());
		CLOCK.advance(Duration.ofDays(89));
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		var rotated = request("POST", "/__test__/rotate", token());
		assertThat(rotated.statusCode()).isEqualTo(204);
		assertPersistentCookie(rotated, 24 * 60 * 60, false);
		var reauthenticated = request("POST", "/__test__/reauthenticate", token());
		assertThat(reauthenticated.statusCode()).isEqualTo(204);
		assertPersistentCookie(reauthenticated, 24 * 60 * 60, false);
		var current = JSON.readTree(request("GET", "/__test__/me", null).body());
		assertThat(current.get("loginStartedAt")).isEqualTo(original.get("loginStartedAt"));
		assertThat(current.get("absoluteExpiresAt")).isEqualTo(original.get("absoluteExpiresAt"));
		assertThat(jdbc.queryForObject("SELECT max_inactive_interval FROM spring_session WHERE session_id = ?",
				Integer.class, sessionId())).isLessThanOrEqualTo(24 * 60 * 60);
		CLOCK.advance(Duration.ofDays(1).minusMillis(1));
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		CLOCK.advance(Duration.ofMillis(1));
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(401);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
	}

	@Test
	void repeatedReadsStoreTheLoginAtMostOncePerMinute() throws Exception {
		login();
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		var stored = "SELECT s.xmin::text || ' ' || d.xmin::text FROM spring_session s JOIN auth_device_sessions d ON d.spring_session_primary_id = s.primary_id";
		var expiry = "SELECT expiry_time FROM spring_session";
		var before = jdbc.queryForObject(stored, String.class);
		long deadline = jdbc.queryForObject(expiry, Long.class);
		for (int i = 0; i < 3; i++) assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		CLOCK.advance(Duration.ofSeconds(30));
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		assertThat(jdbc.queryForObject(stored, String.class)).isEqualTo(before);

		CLOCK.advance(Duration.ofSeconds(31));
		jdbc.update("UPDATE spring_session SET last_access_time = last_access_time - 61000");
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		assertThat(jdbc.queryForObject("SELECT last_authenticated_at FROM auth_device_sessions", java.sql.Timestamp.class).toInstant())
				.isEqualTo(CLOCK.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
		assertThat(jdbc.queryForObject("SELECT last_access_time FROM spring_session", Long.class))
				.isGreaterThan(System.currentTimeMillis() - 60_000);
		// Activity never moves the stored deadline later.
		assertThat(jdbc.queryForObject(expiry, Long.class)).isBetween(deadline - 65_000, deadline);
	}

	@Test
	void recentReauthenticationUsesTheTenMinuteBoundaryWithoutChangingLoginDeadline() throws Exception {
		login();
		CLOCK.advance(Duration.ofMinutes(10));
		assertThat(request("GET", "/__test__/sensitive", null).statusCode()).isEqualTo(204);
		CLOCK.advance(Duration.ofMillis(1));
		assertThat(request("GET", "/__test__/sensitive", null).statusCode()).isEqualTo(403);
		var before = JSON.readTree(request("GET", "/__test__/me", null).body());
		assertThat(request("POST", "/__test__/reauthenticate", token()).statusCode()).isEqualTo(204);
		assertThat(request("GET", "/__test__/sensitive", null).statusCode()).isEqualTo(204);
		assertThat(JSON.readTree(request("GET", "/__test__/me", null).body()).get("absoluteExpiresAt"))
				.isEqualTo(before.get("absoluteExpiresAt"));
	}

	@Test
	void persistedSessionSurvivesServerRestart() throws Exception {
		login();
		var id = sessionId();
		var migrationHistory = jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history ORDER BY installed_rank");
		application.close();
		application = startApplication(true, false);
		jdbc = application.getBean(JdbcTemplate.class);
		assertThat(request("GET", "/__test__/me", null).statusCode()).isEqualTo(200);
		assertThat(sessionId()).isEqualTo(id);
		assertThat(jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history ORDER BY installed_rank")).isEqualTo(migrationHistory);
	}

	@Test
	void productionHasNoTestLoginProviderAndEnforcesSecureCookieEvenWithLocalOverride() throws Exception {
		try (var production = startApplication(false, false, "--AUTH_TRUSTED_PROXY_IPS=127.0.0.1")) {
			assertThat(production.getBean(RequestMappingHandlerMapping.class).getHandlerMethods().keySet().toString())
					.doesNotContain("__test__");
			assertThat(production.getBeansOfType(UserDetailsService.class)).isEmpty();
			assertThatThrownBy(() -> production.getBean(AuthenticationManager.class).authenticate(
					UsernamePasswordAuthenticationToken.unauthenticated("user", "invalid")))
					.isInstanceOf(ProviderNotFoundException.class);
			try (var browser = HttpClient.newHttpClient()) {
				var csrf = uri(production, false, "/api/v1/auth/csrf");
				assertThat(browser.send(HttpRequest.newBuilder(csrf).GET().build(),
						HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
				var response = browser.send(HttpRequest.newBuilder(csrf)
						.header("X-Overload-Client-IP", "192.0.2.20").GET().build(), HttpResponse.BodyHandlers.ofString());
				assertThat(response.statusCode()).isEqualTo(200);
				assertThat(response.headers().allValues("Set-Cookie").toString()).contains("Secure", "HttpOnly", "SameSite=Lax")
						.doesNotContain("Max-Age=");
			}
		}
	}

	@Test
	void productionRejectsPersistedDeveloperSessionAndForgedReviewLogin() throws Exception {
		com.overload.testfixture.EmailOtpFixtures.insertMember(application,InternalTestAccount.ID);
		assertThat(request("POST", "/__test__/login?userId=" + InternalTestAccount.ID, token()).statusCode()).isEqualTo(204);
		String developerCookie = sessionId();
		assertThat(request("GET", "/api/v1/auth/session", null).statusCode()).isEqualTo(200);
		try (var production = startApplication(false, false, "--AUTH_TRUSTED_PROXY_IPS=127.0.0.1",
				"--OVERLOAD_APP_LATEST_VERSION=0.15.48", "--OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION=0.15.47");
				var browser = HttpClient.newHttpClient()) {
			var version = browser.send(HttpRequest.newBuilder(uri(production, false, "/api/v1/app-version"))
					.header("X-Overload-Client-IP", "192.0.2.20").GET().build(), HttpResponse.BodyHandlers.ofString());
			assertThat(version.statusCode()).isEqualTo(200);
			assertThat(JSON.readTree(version.body()).get("latestVersion").asString()).isEqualTo("0.15.48");
			assertThat(JSON.readTree(version.body()).get("minimumSupportedVersion").asString()).isEqualTo("0.15.47");
			var session = browser.send(HttpRequest.newBuilder(uri(production, false, "/api/v1/auth/session"))
					.header("X-Overload-Client-IP", "192.0.2.20").header("Cookie", "SESSION=" + developerCookie)
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			assertThat(session.statusCode()).isEqualTo(401);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?",
					Integer.class, InternalTestAccount.ID.toString())).isZero();
			var csrf = browser.send(HttpRequest.newBuilder(uri(production, false, "/api/v1/auth/csrf"))
					.header("X-Overload-Client-IP", "192.0.2.20").GET().build(), HttpResponse.BodyHandlers.ofString());
			assertThat(csrf.statusCode()).isEqualTo(200);
			var cookie = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
			var forged = browser.send(HttpRequest.newBuilder(uri(production, false, PrivateReviewAccess.LOGIN_PATH))
					.header("X-Overload-Client-IP", "192.0.2.20").header("Cookie", cookie)
					.header("X-CSRF-TOKEN", JSON.readTree(csrf.body()).get("token").asString())
					.header("X-Overload-Review-Email", InternalTestAccount.EMAIL)
					.header("X-Overload-Review-Key", "a".repeat(64)).header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"developer@overload.test\",\"deviceId\":\"" + UUID.randomUUID() + "\"}"))
					.build(), HttpResponse.BodyHandlers.ofString());
			assertThat(forged.statusCode()).isEqualTo(401);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Integer.class, InternalTestAccount.ID)).isEqualTo(1);
		} finally {
			jdbc.update("WITH removed AS (DELETE FROM auth_identities WHERE user_id=? RETURNING user_id) DELETE FROM users WHERE id IN(SELECT user_id FROM removed)", InternalTestAccount.ID);
		}
	}

	@Test
	void actualHttpsAuthenticationCookieIsSecureHttpOnlyPersistentAndReused() throws Exception {
		var password = UUID.randomUUID().toString();
		var keyStoreFile = temporaryDirectory.resolve("test-server.p12");
		var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool" + (System.getProperty("os.name").startsWith("Windows") ? ".exe" : ""));
		var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "test", "-keyalg", "RSA",
				"-storetype", "PKCS12", "-keystore", keyStoreFile.toString(), "-storepass", password,
				"-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-validity", "2", "-noprompt")
				.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		try {
			assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
			assertThat(process.exitValue()).isZero();
		} finally {
			if (process.isAlive()) {
				process.destroyForcibly().waitFor();
			}
		}
		var keys = KeyStore.getInstance("PKCS12");
		try (var input = Files.newInputStream(keyStoreFile)) {
			keys.load(input, password.toCharArray());
		}
		var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		trust.init(keys);
		var tls = SSLContext.getInstance("TLS");
		tls.init(null, trust.getTrustManagers(), null);
		try (var https = startApplication(true, true, "--server.ssl.key-store=" + keyStoreFile.toUri(),
				"--server.ssl.key-store-password=" + password, "--server.ssl.key-store-type=PKCS12",
				"--AUTH_TRUSTED_PROXY_IPS=127.0.0.1")) {
			var jar = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
			try (var browser = HttpClient.newBuilder().sslContext(tls).cookieHandler(jar).build()) {
				var csrf = browser.send(HttpRequest.newBuilder(uri(https, true, "/api/v1/auth/csrf"))
						.header("X-Overload-Client-IP", "192.0.2.20").GET().build(), HttpResponse.BodyHandlers.ofString());
				assertThat(csrf.statusCode()).isEqualTo(200);
				var response = browser.send(HttpRequest.newBuilder(uri(https, true, "/__test__/login"))
						.header("X-Overload-Client-IP", "192.0.2.20")
						.header("X-CSRF-TOKEN", JSON.readTree(csrf.body()).get("token").asString())
						.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
				assertThat(response.statusCode()).isEqualTo(204);
				assertPersistentCookie(response, 90 * 24 * 60 * 60, true);
				assertThat(browser.send(HttpRequest.newBuilder(uri(https, true, "/__test__/me"))
						.header("X-Overload-Client-IP", "192.0.2.20").GET().build(),
						HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
			}
		}
	}

	@Test
	void flywayUsesTheExactOfficialVersionedPostgresSessionSchema() throws Exception {
		String official;
		String migration;
		try (var input = getClass().getResourceAsStream("/org/springframework/session/jdbc/schema-postgresql.sql")) {
			official = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		}
		try (var input = getClass().getResourceAsStream("/db/migration/V3__create_spring_session.sql")) {
			migration = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		}
		assertThat(migration.replaceAll("(?m)^--.*$", "").replaceAll("\\s", ""))
				.isEqualTo(official.replaceAll("\\s", ""));
		assertThat(application.getEnvironment().getProperty("spring.session.jdbc.initialize-schema")).isEqualTo("never");
	}

	@Test
	void listsAndRevokesValidDevicesAcrossBrowsersWithoutTouchingAnotherAccount() throws Exception {
		var current = UUID.randomUUID();
		var remote = UUID.randomUUID();
		var otherAccount = UUID.randomUUID();
		com.overload.testfixture.EmailOtpFixtures.insertMember(application,otherAccount);
		try (var second = browser(); var third = browser(); var fourth = browser(); var outsider = browser()) {
			loginDevice(client, current, SecurityFixtures.USER_ID);
			CLOCK.advance(Duration.ofSeconds(1));
			loginDevice(second, remote, SecurityFixtures.USER_ID);
			CLOCK.advance(Duration.ofSeconds(2));
			loginDevice(third, remote, SecurityFixtures.USER_ID);
			loginDevice(fourth, current, SecurityFixtures.USER_ID);
			loginDevice(outsider, remote, otherAccount);
			var list = JSON.readTree(deviceRequest(client, "GET", "/api/v1/auth/devices", null, null).body());
			assertThat(list.path("currentDeviceId").asString()).isEqualTo(current.toString());
			assertThat(list.path("devices").size()).isEqualTo(2);
			assertThat(list.path("devices").get(0).path("current").asBoolean()).isTrue();
			var remoteDevice = list.path("devices").get(1);
			assertThat(remoteDevice.path("deviceId").asString()).isEqualTo(remote.toString());
			assertThat(remoteDevice.path("status").asString()).isEqualTo("SIGNED_IN");
			assertThat(remoteDevice.path("os").asString()).isEqualTo("iOS");
			assertThat(remoteDevice.path("browser").asString()).isEqualTo("Safari");
			assertThat(remoteDevice.path("deviceType").asString()).isEqualTo("MOBILE");
			assertThat(java.time.Instant.parse(remoteDevice.path("lastAuthenticatedAt").asString()))
					.isAfter(java.time.Instant.parse(remoteDevice.path("loginStartedAt").asString()));

			var targetBody = JSON.writeValueAsString(java.util.Map.of("scope", "DEVICE", "deviceId", remote));
			assertThat(deviceRequest(client, "POST", "/api/v1/auth/devices/logout", null, targetBody).statusCode()).isEqualTo(403);
			assertThat(revoke(client, "{\"scope\":\"DEVICE\"}").statusCode()).isEqualTo(400);
			var oldId = deviceCookie(second);
			var jdbcSessions = application.getBean(org.springframework.session.jdbc.JdbcIndexedSessionRepository.class);
			org.springframework.session.Session lateRequest = jdbcSessions.findById(oldId);
			assertCounts(revoke(client, targetBody), 1, 2, false);
			lateRequest.setLastAccessedTime(java.time.Instant.now());
			lateRequest.setAttribute("late-authenticated-request", "changed after revocation");
			assertThat(jdbcSessions.findById(oldId)).isNull();
			assertThat(deviceRequest(second, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(401);
			assertThat(deviceRequest(third, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(401);
			assertThat(deviceRequest(outsider, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(200);
			assertCounts(revoke(client, targetBody), 0, 0, false);

			loginDevice(second, remote, SecurityFixtures.USER_ID);
			assertCounts(revoke(client, "{\"scope\":\"OTHERS\"}"), 1, 1, false);
			assertThat(deviceRequest(fourth, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(200);
			var all = revoke(client, "{\"scope\":\"ALL\"}");
			assertCounts(all, 1, 2, true);
			assertThat(all.headers().allValues("Set-Cookie").toString()).contains("Max-Age=0");
			assertThat(deviceRequest(fourth, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(401);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions", Integer.class)).isEqualTo(1);
		}
	}

	@Test
	void observesOnlyTheAuthenticatedDeviceAndPreservesItsEnvironmentThroughSessionRotation() throws Exception {
		var current = UUID.randomUUID();
		var other = UUID.randomUUID();
		var outsideUser = UUID.randomUUID();
		com.overload.testfixture.EmailOtpFixtures.insertMember(application,outsideUser);
		String endpoint = "/api/v1/auth/devices/current";
		String standalone = "{\"executionEnvironment\":\"STANDALONE\"}";
		try (var second = browser(); var outsider = browser()) {
			loginDevice(client, current, SecurityFixtures.USER_ID);
			loginDevice(second, other, SecurityFixtures.USER_ID);
			loginDevice(outsider, current, outsideUser);
			assertThat(deviceRequest(client, "PATCH", endpoint, null, standalone).statusCode()).isEqualTo(403);
			assertThat(deviceRequest(client, "PATCH", endpoint, deviceToken(client), standalone).statusCode()).isEqualTo(204);
			assertThat(deviceRequest(second, "PATCH", endpoint, deviceToken(second), "{\"executionEnvironment\":\"BROWSER\"}")
					.statusCode()).isEqualTo(204);
			assertThat(deviceRequest(second, "PATCH", endpoint + "?deviceId=" + current, deviceToken(second), standalone)
					.statusCode()).isEqualTo(400);
			assertThat(deviceRequest(second, "PATCH", endpoint, deviceToken(second),
					"{\"executionEnvironment\":\"STANDALONE\",\"deviceId\":\"" + current + "\"}").statusCode()).isEqualTo(400);
			var list = JSON.readTree(deviceRequest(client, "GET", "/api/v1/auth/devices", null, null).body()).path("devices");
			assertThat(list.get(0).path("executionEnvironment").asString()).isEqualTo("STANDALONE");
			assertThat(list.get(1).path("executionEnvironment").asString()).isEqualTo("BROWSER");
			assertThat(list.get(0).path("browser").asString()).isEqualTo("Safari");
			assertThat(list.get(1).path("browser").asString()).isEqualTo("Safari");
			var outside = JSON.readTree(deviceRequest(outsider, "GET", "/api/v1/auth/devices", null, null).body());
			assertThat(outside.path("devices").size()).isEqualTo(1);
			assertThat(outside.path("devices").get(0).path("executionEnvironment").isNull()).isTrue();
			var token = deviceToken(second);
			assertCounts(revoke(client, "{\"scope\":\"OTHERS\"}"), 1, 1, false);
			assertThat(deviceRequest(second, "PATCH", endpoint, token, standalone).statusCode()).isEqualTo(401);
			assertThat(request("POST", "/__test__/reauthenticate", token()).statusCode()).isEqualTo(204);
			var rotated = JSON.readTree(deviceRequest(client, "GET", "/api/v1/auth/devices", null, null).body()).path("devices");
			assertThat(rotated.size()).isEqualTo(1);
			assertThat(rotated.get(0).path("deviceId").asString()).isEqualTo(current.toString());
			assertThat(rotated.get(0).path("executionEnvironment").asString()).isEqualTo("STANDALONE");
		}
	}

	@Test
	void rotationCarriesMembershipAndExpiredOrUnregisteredSessionsCannotAuthenticate() throws Exception {
		var device = UUID.randomUUID();
		loginDevice(client, device, SecurityFixtures.USER_ID);
		var oldId = sessionId();
		var member = jdbc.queryForObject("SELECT id FROM auth_device_sessions WHERE device_id = ?", UUID.class, device);
		CLOCK.advance(Duration.ofMinutes(2));
		assertThat(request("POST", "/__test__/reauthenticate", token()).statusCode()).isEqualTo(204);
		assertThat(sessionId()).isNotEqualTo(oldId);
		assertThat(jdbc.queryForObject("SELECT id FROM auth_device_sessions WHERE device_id = ?", UUID.class, device)).isEqualTo(member);
		try (var inactive = browser(); var legacy = browser()) {
			loginDevice(inactive, UUID.randomUUID(), SecurityFixtures.USER_ID);
			jdbc.update("UPDATE spring_session SET expiry_time = 0 WHERE session_id = ?", deviceCookie(inactive));
			loginDevice(legacy, UUID.randomUUID(), SecurityFixtures.USER_ID);
			var legacyId = deviceCookie(legacy);
			jdbc.update("""
					DELETE FROM auth_device_sessions d USING spring_session s
					WHERE d.spring_session_primary_id = s.primary_id AND s.session_id = ?
					""", legacyId);
			assertThat(deviceRequest(legacy, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(401);
			assertThat(JSON.readTree(deviceRequest(client, "GET", "/api/v1/auth/devices", null, null).body())
					.path("devices").size()).isEqualTo(1);
			application.getBean(org.springframework.session.jdbc.JdbcIndexedSessionRepository.class).cleanUpExpiredSessions();
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions", Integer.class)).isEqualTo(1);
		}
	}

	@Test
	void concurrentLoginAndRemoteLogoutHaveAConsistentCommitOrder() throws Exception {
		var remote = UUID.randomUUID();
		loginDevice(client, UUID.randomUUID(), SecurityFixtures.USER_ID);
		try (var second = browser(); var concurrent = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
			var csrf = deviceToken(second);
			var gate = new java.util.concurrent.CountDownLatch(1);
			var entry = concurrent.submit(() -> {
				gate.await();
				return deviceRequest(second, "POST", "/__test__/login?deviceId=" + remote, csrf, null);
			});
			gate.countDown();
			var ended = revoke(client, "{\"scope\":\"OTHERS\"}");
			assertThat(ended.statusCode()).isEqualTo(200);
			assertThat(entry.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
			var count = JSON.readTree(ended.body()).path("revokedSessionCount").asInt();
			assertThat(count).isBetween(0, 1);
			assertThat(deviceRequest(second, "GET", "/api/v1/auth/session", null, null).statusCode())
					.isEqualTo(count == 1 ? 401 : 200);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions WHERE device_id = ?", Integer.class, remote))
					.isEqualTo(1 - count);
		}
	}

	@Test
	void concurrentRotationAndRevocationCannotLeaveAnAuthenticatedSession() throws Exception {
		var remote = UUID.randomUUID();
		loginDevice(client, UUID.randomUUID(), SecurityFixtures.USER_ID);
		try (var second = browser(); var concurrent = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
			loginDevice(second, remote, SecurityFixtures.USER_ID);
			var original = deviceCookie(second);
			var member = jdbc.queryForObject("SELECT id FROM auth_device_sessions WHERE device_id = ?", UUID.class, remote);
			var csrf = deviceToken(second);
			var target = JSON.writeValueAsString(java.util.Map.of("scope", "DEVICE", "deviceId", remote));
			var gate = new java.util.concurrent.CountDownLatch(1);
			var rotation = concurrent.submit(() -> {
				gate.await();
				return deviceRequest(second, "POST", "/__test__/reauthenticate", csrf, null);
			});
			gate.countDown();
			assertCounts(revoke(client, target), 1, 1, false);
			assertThat(rotation.get(10, TimeUnit.SECONDS).statusCode()).isIn(204, 401);
			assertThat(requestWithCookie("GET", "/api/v1/auth/session", original).statusCode()).isEqualTo(401);
			assertThat(deviceRequest(second, "GET", "/api/v1/auth/session", null, null).statusCode()).isEqualTo(401);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions WHERE id = ?", Integer.class, member)).isZero();
		}
	}

	private static HttpClient browser() {
		return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
	}

	private void loginDevice(HttpClient browser, UUID device, UUID user) throws Exception {
		assertThat(deviceRequest(browser, "POST", "/__test__/login?deviceId=" + device + "&userId=" + user,
				deviceToken(browser), null).statusCode()).isEqualTo(204);
	}

	private String deviceToken(HttpClient browser) throws Exception {
		return JSON.readTree(deviceRequest(browser, "GET", "/api/v1/auth/csrf", null, null).body()).path("token").asString();
	}

	private static String deviceCookie(HttpClient browser) {
		return ((CookieManager) browser.cookieHandler().orElseThrow()).getCookieStore().getCookies().stream()
				.filter(cookie -> cookie.getName().equals("SESSION")).findFirst().orElseThrow().getValue();
	}

	private HttpResponse<String> revoke(HttpClient browser, String body) throws Exception {
		return deviceRequest(browser, "POST", "/api/v1/auth/devices/logout", deviceToken(browser), body);
	}

	private static void assertCounts(HttpResponse<String> response, int devices, int sessions, boolean current) throws Exception {
		assertThat(response.statusCode()).isEqualTo(200);
		var result = JSON.readTree(response.body());
		assertThat(result.path("revokedDeviceCount").asInt()).isEqualTo(devices);
		assertThat(result.path("revokedSessionCount").asInt()).isEqualTo(sessions);
		assertThat(result.path("currentSessionRevoked").asBoolean()).isEqualTo(current);
	}

	private static HttpResponse<String> deviceRequest(HttpClient browser, String method, String path, String csrf, String body)
			throws Exception {
		var request = HttpRequest.newBuilder(uri(application, false, path)).timeout(Duration.ofSeconds(10))
				.header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Version/18.0 Mobile Safari/604.1");
		if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
		if (body != null) request.header("Content-Type", "application/json");
		return browser.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
	}


	private void login() throws Exception {
		assertThat(request("POST", "/__test__/login", token()).statusCode()).isEqualTo(204);
	}

	private String token() throws Exception {
		var response = request("GET", "/api/v1/auth/csrf", null);
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
		return JSON.readTree(response.body()).get("token").asString();
	}

	private HttpResponse<String> request(String method, String path, String token) throws Exception {
		var builder = HttpRequest.newBuilder(uri(application, false, path)).timeout(Duration.ofSeconds(10));
		if (token != null) {
			builder.header("X-CSRF-TOKEN", token);
		}
		return client.send(builder.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> requestWithCookie(String method, String path, String id) throws Exception {
		try (var browser = HttpClient.newHttpClient()) {
			return browser.send(HttpRequest.newBuilder(uri(application, false, path)).header("Cookie", "SESSION=" + id)
					.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
		}
	}

	private String sessionId() {
		return cookies.getCookieStore().getCookies().stream().filter(cookie -> "SESSION".equals(cookie.getName()))
				.findFirst().orElseThrow().getValue();
	}

	private static void assertPersistentCookie(HttpResponse<String> response, int maximumSeconds, boolean secure) {
		var value = response.headers().allValues("Set-Cookie").stream().filter(header -> header.startsWith("SESSION="))
				.findFirst().orElseThrow();
		assertThat(value).contains("HttpOnly", "SameSite=Lax", "Path=/", "Expires=");
		assertThat(value.contains("Secure")).isEqualTo(secure);
		var matcher = java.util.regex.Pattern.compile("Max-Age=(\\d+)").matcher(value);
		assertThat(matcher.find()).isTrue();
		assertThat(Integer.parseInt(matcher.group(1))).isPositive().isLessThanOrEqualTo(maximumSeconds);
	}

	private static URI uri(ConfigurableApplicationContext context, boolean https, String path) {
		return URI.create((https ? "https" : "http") + "://127.0.0.1:"
				+ ((WebServerApplicationContext) context).getWebServer().getPort() + path);
	}

	private static ConfigurableApplicationContext startApplication(boolean fixture, boolean https, String... extra) {
		boolean production = !fixture || https;
		var arguments = new ArrayList<>(List.of("--spring.profiles.active=" + (production ? "local,production" : "local,integration"),
				"--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
				"--spring.datasource.password=" + POSTGRES.getPassword(), "--server.address=127.0.0.1", "--server.port=0",
				"--OVERLOAD_LOG_DIRECTORY=build/ci-production-logs/session",
				"--overload.session.cookie.secure=false", "--spring.session.jdbc.cleanup-cron=-"));
		arguments.addAll(Arrays.asList(extra));
		var builder = new SpringApplicationBuilder(OverloadServerApplication.class).web(WebApplicationType.SERVLET);
		if (fixture) {
			builder.sources(SecurityFixtures.class);
		}
		if (production) {
			builder.sources(ProductionSessionFixture.class);
		}
		var context = builder.run(arguments.toArray(String[]::new));
		com.overload.testfixture.MixedPersistenceAssertions.verify(context);
		return context;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ProductionSessionFixture {
		@Bean
		FilterRegistrationBean<Filter> recoveryFixture(@Qualifier("recoveryBoundary") Filter recoveryBoundary) {
			// Session tests use an isolated database with no external recovery ledger.
			var registration = new FilterRegistrationBean<>(recoveryBoundary);
			registration.setEnabled(false);
			return registration;
		}
	}

}
