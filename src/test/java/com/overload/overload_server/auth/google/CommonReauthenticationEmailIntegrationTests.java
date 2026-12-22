package com.overload.overload_server.auth.google;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.auth.email.OtpEmailSender;
import com.overload.overload_server.auth.email.OtpPurpose;
import com.overload.overload_server.security.SessionMetadata;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.GoogleOidcFixtures;
import com.overload.testfixture.GoogleReauthenticationFixtures;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static com.overload.testfixture.EmailOtpFixtures.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres") @Testcontainers
class CommonReauthenticationEmailIntegrationTests {
	@Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine")
			.withDatabaseName("overload_common_reauth_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString()).withLabel("overload.task","common-reauth-email");
	static final JsonMapper JSON=JsonMapper.builder().build();
	static ConfigurableApplicationContext app;
	static JdbcTemplate jdbc;
	static GoogleOidcFixtures.MockProvider provider;
	static EmailOtpFixtures.FakeSender sender;
	static String base;
	Browser browser;
	static final String CONTACT="/api/v1/auth/reauth/email/contact";
	static final String REAUTH="/api/v1/auth/reauth/email/";
	static final String ENROLL=REAUTH+"registration/";

	@BeforeAll static void start() throws Exception {
		provider=new GoogleOidcFixtures.MockProvider();GoogleOidcFixtures.provider=provider;CLOCK.reset();
		byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
		app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,GoogleOidcFixtures.class,GoogleReauthenticationFixtures.class)
				.web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration","--spring.datasource.url="+POSTGRES.getJdbcUrl(),
						"--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),
						"--GOOGLE_OIDC_ENABLED=true","--AUTH_FRONTEND_RETURN_URI=","--AUTH_LINK_FRONTEND_RETURN_URI=","--GOOGLE_REAUTH_ENABLED=false","--OTP_EMAIL_ENABLED=false","--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(bytes),
						"--GOOGLE_CLIENT_ID="+provider.clientId,"--GOOGLE_CLIENT_SECRET="+provider.clientSecret,"--server.address=127.0.0.1","--server.port=0",
						"--spring.session.jdbc.cleanup-cron=-","--logging.level.root=WARN","--spring.main.banner-mode=off");
		jdbc=app.getBean(JdbcTemplate.class);sender=app.getBean(EmailOtpFixtures.FakeSender.class);
		com.overload.testfixture.MixedPersistenceAssertions.verify(app);
		base="http://127.0.0.1:"+((WebServerApplicationContext)app).getWebServer().getPort();
	}
	@BeforeEach void isolate(){
		CLOCK.reset();provider.reset();sender.reset();GoogleReauthenticationFixtures.reset();GoogleOidcFixtures.corruptMetadataRead=false;
		jdbc.execute("DROP TRIGGER IF EXISTS contact_fail ON spring_session_attributes");
		jdbc.update("DELETE FROM spring_session");jdbc.update("DELETE FROM email_otp_login_claims");jdbc.update("UPDATE email_otp_limits SET active_challenge_id=NULL");
		jdbc.execute("TRUNCATE " + String.join(",", List.of("email_otp_challenges","email_otp_limits","email_otp_rate_limits","deload_weekly_assessments", "deload_analysis_versions", "user_workout_settings", "weekly_schedule_state", "weekly_schedule_presets", "auth_identities", "users")) + " CASCADE");
		browser=new Browser();
	}
	@AfterEach void close(){GoogleReauthenticationFixtures.reset();browser.close();}
	@AfterAll static void stop(){if(app!=null)app.close();if(provider!=null)provider.close();}

	@Test void emailLoginOwnershipProofRegistersContactWithoutDuplicateSendingAndCommonReauthPreservesDeadline() throws Exception {
		String email="email-owner@example.test";emailLogin(browser,email);
		assertThat(sender.messages).hasSize(1);assertThat(status(browser).get("status").asString()).isEqualTo("VERIFIED");
		assertThat(get(browser,CONTACT).body()).doesNotContain(email);
		var before=metadata(browser);var old=browser.cookie();CLOCK.advance(Duration.ofMinutes(11));var csrf=csrf(browser);
		var message=issue(browser,REAUTH+"request",Map.of());assertThat(message.recipient().equals(email)).isTrue();
		assertThat(verify(browser,REAUTH+"verify",Map.of("challengeId",message.issuanceId(),"code",message.code())).statusCode()).isEqualTo(204);
		var after=metadata(browser);assertThat(after.userId().equals(before.userId())).isTrue();assertThat(after.loginStartedAt()).isEqualTo(before.loginStartedAt());
		assertThat(after.absoluteExpiresAt()).isEqualTo(before.absoluteExpiresAt());assertThat(after.reauthenticatedAt()).isEqualTo(CLOCK.instant());assertThat(browser.cookie().equals(old)).isFalse();
		var proof = status(browser).path("emailProof");
		assertThat(proof.path("valid").asBoolean()).isTrue();
		assertThat(java.time.Instant.parse(proof.path("verifiedAt").asString())).isEqualTo(CLOCK.instant());
		assertThat(post(browser,"/__otp_test__/mutate",Map.of(),csrf).statusCode()).isEqualTo(403);
		assertThat(post(browser,"/__otp_test__/mutate",Map.of(),csrf(browser)).statusCode()).isEqualTo(204);
		CLOCK.advance(Duration.ofMinutes(10));assertThat(get(browser,"/__google_reauth_test__/recent").statusCode()).isEqualTo(204);
		assertThat(status(browser).path("emailProof").path("valid").asBoolean()).isTrue();
		CLOCK.advance(Duration.ofNanos(1));assertThat(get(browser,"/__google_reauth_test__/recent").statusCode()).isEqualTo(403);
		var expired = status(browser).path("emailProof");
		assertThat(expired.path("valid").asBoolean()).isFalse();
		assertThat(expired.path("verifiedAt")).isEqualTo(proof.path("verifiedAt"));
		assertThat(expired.path("expiresAt")).isEqualTo(proof.path("expiresAt"));
	}

	@Test void concurrentCommonRequestsShareOnePurposeAndSendExactlyOneEmail() throws Exception {
		emailLogin(browser,"owner@example.test");var csrf=csrf(browser);var cookie=browser.cookie();
		try(var one=new Browser(cookie);var two=new Browser(cookie);var executor=Executors.newFixedThreadPool(2)){
			var a=executor.submit(()->post(one,REAUTH+"request",Map.of(),csrf).statusCode());var b=executor.submit(()->post(two,REAUTH+"request",Map.of(),csrf).statusCode());
			assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(202,429);
			assertThat(sender.messages.values().stream().filter(m->m.purpose()==OtpPurpose.REAUTH).count()).isEqualTo(1);
		}
	}

	private void emailLogin(Browser current,String email)throws Exception{var csrf=csrf(current);var issued=post(current,"/api/v1/auth/email-otp/request",EmailOtpFixtures.signupRequest(email),csrf);assertThat(issued.statusCode()).isEqualTo(202);var message=sender.messages.get(UUID.fromString(JSON.readTree(issued.body()).get("challengeId").asString()));assertThat(post(current,"/api/v1/auth/email-otp/verify",Map.of("email",email,"challengeId",message.issuanceId(),"code",message.code(), "deviceId", java.util.UUID.randomUUID()),csrf).statusCode()).isEqualTo(204);}
	private OtpEmailSender.Message issue(Browser current,String path,Object body)throws Exception{var result=post(current,path,body,csrf(current));assertThat(result.statusCode()).isEqualTo(202);return sender.messages.get(UUID.fromString(JSON.readTree(result.body()).get("challengeId").asString()));}
	private HttpResponse<String> verify(Browser current,String path,Object body)throws Exception{return post(current,path,body,csrf(current));}
	private tools.jackson.databind.JsonNode status(Browser current)throws Exception{return JSON.readTree(get(current,CONTACT).body());}
	private String csrf(Browser current)throws Exception{return JSON.readTree(get(current,"/api/v1/auth/csrf").body()).get("token").asString();}
	private static SessionMetadata metadata(Browser current){Session session=app.getBean(SessionRepository.class).findById(current.cookie());assertThat(session!=null).isTrue();return session.getAttribute(SessionMetadata.ATTRIBUTE);}
	private long count(String sql){return jdbc.queryForObject(sql,Long.class);}
	private static String wrong(String code){return(code.startsWith("0")?"1":"0")+code.substring(1);}
	private HttpResponse<String> complete(Browser current,URI uri)throws Exception{return current.client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET().build(),HttpResponse.BodyHandlers.ofString());}
	private HttpResponse<String> get(Browser current,String path)throws Exception{return complete(current,URI.create(base+path));}
	private HttpResponse<String> post(Browser current,String path,Object body,String csrf)throws Exception{var request=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json");if(csrf!=null)request.header("X-CSRF-TOKEN",csrf);return current.client.send(request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());}
	static final class Browser implements AutoCloseable{final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);final HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).build();Browser(){}Browser(String id){var cookie=new HttpCookie("SESSION",id);cookie.setPath("/");cookie.setVersion(0);cookies.getCookieStore().add(URI.create(base),cookie);}String cookie(){return cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("SESSION")).findFirst().orElseThrow().getValue();}@Override public void close(){client.close();}}
}
