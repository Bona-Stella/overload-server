package com.overload.overload_server.auth.google;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.auth.email.OtpEmailSender;
import com.overload.overload_server.auth.email.OtpPurpose;
import com.overload.overload_server.security.EmailOwnershipProof;
import com.overload.overload_server.security.SessionMetadata;
import com.overload.testfixture.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.testcontainers.junit.jupiter.*;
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
class EmailIdentityIntegrationTests {
    @Container static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("overload_email_identity_test").withUsername("overload_test").withPassword(UUID.randomUUID().toString()).withLabel("overload.task","email-identity-3b-3a");
    static final JsonMapper JSON=JsonMapper.builder().build();
    static ConfigurableApplicationContext app;
    static GoogleOidcFixtures.MockProvider provider;
    static JdbcTemplate jdbc;
    static EmailOtpFixtures.FakeSender sender;
    static String base,key;
    static final String REAUTH="/api/v1/auth/reauth/email/";
    Browser browser;
    @BeforeAll static void start() throws Exception {
        provider=new GoogleOidcFixtures.MockProvider();GoogleOidcFixtures.provider=provider;CLOCK.reset();
        byte[] secret=new byte[32];new java.security.SecureRandom().nextBytes(secret);key=Base64.getEncoder().encodeToString(secret);boot(true);
    }
    static void boot(boolean google){
        app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,GoogleOidcFixtures.class,EmailIdentityFixtures.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration","--spring.datasource.url="+POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username="+POSTGRES.getUsername(),"--spring.datasource.password="+POSTGRES.getPassword(),"--GOOGLE_OIDC_ENABLED="+google,"--AUTH_FRONTEND_RETURN_URI=","--AUTH_LINK_FRONTEND_RETURN_URI=",
                        "--GOOGLE_REAUTH_ENABLED=false","--OTP_EMAIL_ENABLED=false","--OTP_HMAC_KEY="+key,"--GOOGLE_CLIENT_ID="+provider.clientId,
                        "--GOOGLE_CLIENT_SECRET="+provider.clientSecret,"--server.address=127.0.0.1","--server.port=0","--spring.session.jdbc.cleanup-cron=-",
                        "--logging.level.root=WARN","--spring.main.banner-mode=off");
        jdbc=app.getBean(JdbcTemplate.class);sender=app.getBean(EmailOtpFixtures.FakeSender.class);
        com.overload.testfixture.MixedPersistenceAssertions.verify(app);
        base="http://127.0.0.1:"+((WebServerApplicationContext)app).getWebServer().getPort();
    }
    @BeforeEach void isolate(){
        CLOCK.reset();provider.reset();sender.reset();ReauthenticationFixtures.reset();GoogleOidcFixtures.onSessionRead=null;GoogleOidcFixtures.corruptMetadataRead=false;
        jdbc.execute("DROP TRIGGER IF EXISTS identity_fail ON auth_identities");
        jdbc.execute("DROP TRIGGER IF EXISTS proof_fail ON spring_session_attributes");
        jdbc.update("DELETE FROM spring_session");jdbc.update("DELETE FROM email_otp_login_claims");jdbc.update("UPDATE email_otp_limits SET active_challenge_id=NULL");
        jdbc.execute("TRUNCATE " + String.join(",", List.of("email_otp_challenges","email_otp_limits","email_otp_rate_limits","deload_weekly_assessments", "deload_analysis_versions", "user_workout_settings", "weekly_schedule_state", "weekly_schedule_presets", "auth_identities", "users")) + " CASCADE");
        browser=new Browser();
    }
    @AfterEach void close(){ReauthenticationFixtures.reset();GoogleOidcFixtures.onSessionRead=null;browser.close();}
    @AfterAll static void stop(){if(app!=null)app.close();if(provider!=null)provider.close();}

    @Test void failedAddressWriteRollsBackChallengeAndProofBeforeRetry() throws Exception {
        emailLogin(browser, "first@example.test");
        String target = "new@example.test";
        var message = issue(browser, REAUTH + "change/request", Map.of("email", target));
        var original = get(browser, REAUTH + "contact").body();
        var cookie = browser.cookie();
        long boundary = count("SELECT generation FROM account_login_boundary");
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION reject_email_write() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'injected write failure'; END $$;
                CREATE TRIGGER identity_fail BEFORE UPDATE ON auth_identities
                FOR EACH ROW EXECUTE FUNCTION reject_email_write()
                """);
        try {
            assertError(verifyChange(browser, target, message, message.code()), 503, "OTP_UNAVAILABLE");
            assertThat(browser.cookie()).isEqualTo(cookie);
            assertThat(get(browser, REAUTH + "contact").body()).isEqualTo(original);
            assertThat(count("SELECT generation FROM account_login_boundary")).isEqualTo(boundary);
            assertThat(sender.contactNotices).isEmpty();
        } finally {
            jdbc.execute("DROP TRIGGER identity_fail ON auth_identities");
        }
        assertThat(verifyChange(browser, target, message, message.code()).statusCode()).isEqualTo(204);
        assertThat(sender.contactNotices).hasSize(1);
    }

    @Test void emailChangeKeepsGoogleAndOnlyEnablesTheNewAddressForTheOwner() throws Exception {
        emailLogin(browser,"first@example.test");
        var owner = metadata(browser).userId();
        var google = UUID.randomUUID();
        jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES (?,?,'google','https://accounts.google.com','linked')",google,owner);
        try (var other = new Browser(); var fresh = new Browser()) {
            emailLogin(other,"other@example.test");
            assertError(post(browser, REAUTH+"change/request", Map.of("email","other@example.test")),409,"EMAIL_UNAVAILABLE");
            var before = business();
            changeContact(browser,"new@example.test");
            assertThat(business()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT user_id FROM auth_identities WHERE id=?",UUID.class,google)).isEqualTo(owner);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_identities WHERE subject=?",Integer.class,
                    app.getBean(com.overload.overload_server.auth.email.EmailProtection.class).lookup("first@example.test"))).isZero();
            emailLogin(fresh,"new@example.test");
            assertThat(metadata(fresh).userId()).isEqualTo(owner);
        }
    }

    @Test void representativeChangeRotatesOnlyThisSessionAndNeverRestoresAnOldProof() throws Exception {
        String original = "first@example.test", replacement = "second@example.test";
        emailLogin(browser, original);
        String oldCsrf = csrf(browser), oldCookie = browser.cookie();
        var oldSession = metadata(browser);
        var identity = emailIdentity(browser);
        var data = business();
        try (var other = new Browser()) {
            CLOCK.advance(Duration.ofMinutes(1));
            emailLogin(other, original);
            var otherCookie = other.cookie();
            var oldChallenge = issue(other, REAUTH + "request", Map.of());
            changeContact(browser, replacement);
            assertThat(browser.cookie()).isNotEqualTo(oldCookie);
            assertThat(metadata(browser).absoluteExpiresAt()).isEqualTo(oldSession.absoluteExpiresAt());
            assertThat(metadata(browser).loginStartedAt()).isEqualTo(oldSession.loginStartedAt());
            assertThat(proof(browser).source()).isEqualTo(EmailOwnershipProof.Source.CONTACT_CHANGE);
            assertThat(sender.contactNotices).hasSize(1);
            assertThat(emailIdentity(browser)).isEqualTo(identity);
            assertThat(other.cookie()).isEqualTo(otherCookie);
            assertThat(metadata(other).userId()).isEqualTo(oldSession.userId());
            assertThat(get(other, REAUTH + "contact").body()).doesNotContain("emailProof", original, replacement);
            assertError(postWithToken(browser, REAUTH + "change/cancel", Map.of(), oldCsrf), 403, "CSRF_INVALID");
            assertError(post(other, REAUTH+"change/request", Map.of("email","third@example.test")), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
            CLOCK.advance(Duration.ofMinutes(1));
            changeContact(browser, original);
            assertError(post(other, REAUTH+"change/request", Map.of("email","third@example.test")), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
            assertError(post(other, REAUTH + "verify", Map.of("challengeId", oldChallenge.issuanceId(), "code", oldChallenge.code())),
                    401, "OTP_INVALID");
            assertThat(business()).isEqualTo(data);
        }
    }

    @Test void contactChangeRejectsSameAddressAndMissingOrExpiredProofAndKeepsTheOriginalOnFailure() throws Exception {
        String original = "first@example.test", replacement = "second@example.test";
        emailLogin(browser, original);
        assertError(post(browser, REAUTH + "change/request", Map.of("email", "first@EXAMPLE.TEST")), 409, "EMAIL_UNCHANGED");
        dropProof(browser);
        assertError(post(browser, REAUTH + "change/request", Map.of("email", replacement)), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
        reauth(browser);
        var first = issue(browser, REAUTH + "change/request", Map.of("email", replacement));
        String incorrect = "000000".equals(first.code()) ? "000001" : "000000";
        assertError(verifyChange(browser, replacement, first, incorrect), 401, "OTP_INVALID");
        assertThat(post(browser, REAUTH + "change/cancel", Map.of()).statusCode()).isEqualTo(204);
        assertError(verifyChange(browser, replacement, first, first.code()), 401, "OTP_INVALID");
        CLOCK.advance(Duration.ofMinutes(1));
        sender.mode = "ERROR";
        assertError(post(browser, REAUTH + "change/request", Map.of("email", replacement)), 503, "OTP_UNAVAILABLE");
        sender.mode = "ACCEPT";
        CLOCK.advance(Duration.ofMinutes(1));
        var expired = issue(browser, REAUTH + "change/request", Map.of("email", replacement));
        CLOCK.advance(Duration.ofMinutes(5));
        assertError(verifyChange(browser, replacement, expired, expired.code()), 401, "OTP_INVALID");
        var reissued = issue(browser, REAUTH + "change/request", Map.of("email", replacement));
        assertError(verifyChange(browser, replacement, expired, expired.code()), 401, "OTP_INVALID");
        CLOCK.advance(Duration.ofMinutes(4));
        assertError(verifyChange(browser, replacement, reissued, reissued.code()), 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
        assertThat(JSON.readTree(get(browser, REAUTH + "contact").body()).get("status").asString()).isEqualTo("VERIFIED");
        assertThat(sender.contactNotices).isEmpty();
    }

    @Test void otpPurposesCarryServerTimeAndRequestFields() throws Exception {
        emailLogin(browser,"original@example.test");
        issueWithRequestInfo(browser, REAUTH + "request", Map.of(), OtpPurpose.REAUTH);
        issueWithRequestInfo(browser, REAUTH + "change/request", Map.of("email", "next@example.test"), OtpPurpose.CONTACT_CHANGE);
        try (var anonymous = new Browser()) {
            issueWithRequestInfo(anonymous, "/api/v1/auth/email-otp/request", com.overload.testfixture.EmailOtpFixtures.signupRequest("login@example.test"), OtpPurpose.LOGIN);
        }
    }

    private OtpEmailSender.Message issueWithRequestInfo(Browser current, String path, Object body, OtpPurpose purpose) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .header("X-CSRF-TOKEN", csrf(current)).header("X-Overload-Client-IP", "203.0.113.106")
                .header("User-Agent", "Mozilla/5.0 (iPhone) FxiOS/141.0 Mobile")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
        var result = current.client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(202);
        var message = sender.messages.get(UUID.fromString(JSON.readTree(result.body()).path("challengeId").asString()));
        assertThat(message.purpose()).isEqualTo(purpose);
        assertThat(message.requestedAt()).isEqualTo(CLOCK.instant());
        assertThat(message.request().ip()).isEqualTo("127.0.0.1");
        assertThat(message.request().device().os()).isEqualTo("iOS");
        assertThat(message.request().device().type()).isEqualTo("MOBILE");
        assertThat(message.request().device().browser()).isEqualTo("Firefox");
        assertThat(message.request().device().browserMajor()).isEqualTo("141");
        return message;
    }

    @Test void changeNoticeUsesTheVerificationRequestAndDeliveryFailureCannotUndoTheCommittedChange() throws Exception {
        String previous = "previous@example.test", next = "next@example.test";
        emailLogin(browser, previous);
        var owner = metadata(browser).userId();
        var oldCookie = browser.cookie();
        var message = issue(browser, REAUTH + "change/request", Map.of("email", next));
        var incomingAt = CLOCK.instant();
        assertThat(message.requestedAt()).isEqualTo(incomingAt);
        assertThat(message.request().ip()).isEqualTo("127.0.0.1");

        var verifyBody = Map.of("email", next, "challengeId", message.issuanceId(), "code", message.code());
        CLOCK.advance(Duration.ofSeconds(9));
        String csrf = csrf(browser);
        sender.noticeAction = notice -> {
            var stored = jdbc.queryForObject("SELECT masked_email FROM auth_identities WHERE provider='email' AND user_id=?", String.class, owner);
            assertThat(stored).isEqualTo("n•••@e•••.test");
            throw new IllegalStateException("simulated delivery failure");
        };
        var changeRequest = HttpRequest.newBuilder(URI.create(base + REAUTH + "change/verify"))
                .header("Content-Type", "application/json").header("X-CSRF-TOKEN", csrf)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0) Chrome/159.0 Edg/159.0")
                .header("X-Overload-Client-IP", "203.0.113.106")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(verifyBody))).build();
        assertThat(browser.client.send(changeRequest, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
        assertThat(browser.cookie()).isNotEqualTo(oldCookie);
        assertThat(metadata(browser).userId()).isEqualTo(owner);
        var notification = sender.contactNotices.remove();
        assertThat(notification.recipient()).isEqualTo(previous);
        assertThat(notification.previousMaskedEmail()).isEqualTo("p•••@e•••.test");
        assertThat(notification.currentMaskedEmail()).isEqualTo("n•••@e•••.test");
        assertThat(notification.changedAt()).isEqualTo(CLOCK.instant()).isAfter(incomingAt);
        assertThat(notification.request().ip()).isEqualTo("127.0.0.1");
        assertThat(notification.request().device().browser()).isEqualTo("Edge");
        assertThat(notification.request().device().browserMajor()).isEqualTo("159");
        assertThat(notification.request().device().os()).isEqualTo("Windows");
        assertThat(notification.request().device().type()).isEqualTo("DESKTOP");
        assertError(post(browser, REAUTH + "change/verify", verifyBody), 409, "EMAIL_UNCHANGED");
        assertThat(sender.contactNotices).isEmpty();
    }

    private void changeContact(Browser current, String address) throws Exception {
        var change = issue(current, REAUTH + "change/request", Map.of("email", address));
        assertThat(change.purpose()).isEqualTo(OtpPurpose.CONTACT_CHANGE);
        assertThat(verifyChange(current, address, change, change.code()).statusCode()).isEqualTo(204);
    }

    private HttpResponse<String> verifyChange(Browser current, String address, OtpEmailSender.Message message, String code) throws Exception {
        return post(current, REAUTH + "change/verify", Map.of("email", address, "challengeId", message.issuanceId(), "code", code));
    }

    private static Map<String,Object> loginCode(String address, OtpEmailSender.Message message) {
        return Map.of("email", address, "challengeId", message.issuanceId(), "code", message.code(), "deviceId", UUID.randomUUID());
    }

    private Map<String,Object> business(){return Map.of("users",jdbc.queryForList("SELECT to_jsonb(u) - 'recovery_auth_version' AS row FROM users u ORDER BY id"),"routines",jdbc.queryForList("SELECT * FROM routines ORDER BY id"),"settings",jdbc.queryForList("SELECT * FROM user_workout_settings ORDER BY user_id"));}
    private void dropProof(Browser current){setProof(current,null);}
    private static void setProof(Browser current,EmailOwnershipProof value){SessionRepository repository=app.getBean(SessionRepository.class);Session s=(Session)repository.findById(current.cookie());if(value==null)s.removeAttribute(EmailOwnershipProof.ATTRIBUTE);else s.setAttribute(EmailOwnershipProof.ATTRIBUTE,value);repository.save(s);}
    private static EmailOwnershipProof proof(Browser current){Session s=(Session)app.getBean(SessionRepository.class).findById(current.cookie());return s.getAttribute(EmailOwnershipProof.ATTRIBUTE);}
    private static SessionMetadata metadata(Browser current){Session s=(Session)app.getBean(SessionRepository.class).findById(current.cookie());assertThat(s!=null).isTrue();return s.getAttribute(SessionMetadata.ATTRIBUTE);}
    private UUID emailIdentity(Browser current){return jdbc.queryForObject("SELECT id FROM auth_identities WHERE user_id=? AND provider='email'",UUID.class,metadata(current).userId());}
    private long count(String query){return jdbc.queryForObject(query,Long.class);}
    private void emailLogin(Browser current,String email)throws Exception{var message=issue(current,"/api/v1/auth/email-otp/request",com.overload.testfixture.EmailOtpFixtures.signupRequest(email));assertThat(post(current,"/api/v1/auth/email-otp/verify",Map.of("email",email,"challengeId",message.issuanceId(),"code",message.code(), "deviceId", java.util.UUID.randomUUID())).statusCode()).isEqualTo(204);}
    private void reauth(Browser current)throws Exception{var m=issue(current,REAUTH+"request",Map.of());assertThat(post(current,REAUTH+"verify",Map.of("challengeId",m.issuanceId(),"code",m.code())).statusCode()).isEqualTo(204);}
    private OtpEmailSender.Message issue(Browser current,String path,Object body)throws Exception{var r=post(current,path,body);assertThat(r.statusCode()).isEqualTo(202);return sender.messages.get(UUID.fromString(JSON.readTree(r.body()).get("challengeId").asString()));}
    private String csrf(Browser current)throws Exception{return JSON.readTree(get(current,"/api/v1/auth/csrf").body()).get("token").asString();}
    private URI flow(HttpResponse<String> r)throws Exception{assertThat(r.statusCode()).isEqualTo(302);var uri=URI.create(r.headers().firstValue("Location").orElseThrow());assertThat(uri.getHost()).isEqualTo("127.0.0.1");try(var client=HttpClient.newHttpClient()){return URI.create(client.send(HttpRequest.newBuilder(uri).GET().build(),HttpResponse.BodyHandlers.ofString()).headers().firstValue("Location").orElseThrow());}}
    private HttpResponse<String> callback(Browser current,URI uri)throws Exception{return current.client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET().build(),HttpResponse.BodyHandlers.ofString());}
    private HttpResponse<String> get(Browser current,String path)throws Exception{return callback(current,URI.create(base+path));}
    private HttpResponse<String> post(Browser current,String path,Object body)throws Exception{return postWithToken(current,path,body,csrf(current));}
    private HttpResponse<String> postWithToken(Browser current,String path,Object body,String csrf)throws Exception{var request=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json");if(csrf!=null)request.header("X-CSRF-TOKEN",csrf);return current.client.send(request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());}
    private void assertError(HttpResponse<String> r,int status,String code)throws Exception{assertThat(r.statusCode()).isEqualTo(status);assertThat(JSON.readTree(r.body()).get("code").asString()).isEqualTo(code);}
    static class Browser implements AutoCloseable {
        final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);final HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).build();
        Browser(){} Browser(String id){var cookie=new HttpCookie("SESSION",id);cookie.setPath("/");cookie.setVersion(0);cookies.getCookieStore().add(URI.create(base),cookie);}
        String cookie(){return cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("SESSION")).findFirst().orElseThrow().getValue();}
        public void close(){client.close();}
    }
}
