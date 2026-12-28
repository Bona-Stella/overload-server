package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.testfixture.EmailOtpFixtures;
import org.junit.jupiter.api.*;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
@Testcontainers
class AdminLoginSecurityIntegrationTests {
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_admin_login").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());
    static ConfigurableApplicationContext app;
    static String origin;
    static JdbcTemplate jdbc;
    static EmailOtpFixtures.FakeSender mail;

    @BeforeAll
    static void start() throws Exception {
        app=OperatorClient.serve(db);
        origin=app.getEnvironment().getProperty("OVERLOAD_ADMIN_ORIGIN");
        jdbc=app.getBean(JdbcTemplate.class);
        mail=app.getBean(EmailOtpFixtures.FakeSender.class);
    }

    @AfterAll
    static void stop() { if(app!=null) app.close(); }

    @Test
    void loginNeverRevealsOperatorsAndRecordsOperatorOutcomes() throws Exception {
        var operator=operator("audited@fixture.invalid");
        var member=app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email("member@fixture.invalid"),"member").id();
        mail.messages.clear();
        for (String email : List.of("audited@fixture.invalid","member@fixture.invalid","unknown@fixture.invalid")) {
            try(var client=new OperatorClient(origin)) {
                var first=client.requestCode(email);
                assertThat(first.statusCode()).isEqualTo(202);
                var body=OperatorClient.json(first);
                assertThat(body.propertyNames()).containsExactlyInAnyOrder("status","challengeId","requestWait");
                assertThat(body.path("requestWait").path("kind").asString()).isEqualTo("RESEND_COOLDOWN");
                var again=client.requestCode(email);
                assertThat(again.statusCode()).isEqualTo(429);
                assertThat(OperatorClient.json(again).path("code").asString()).isEqualTo("OTP_RATE_LIMITED");

                var id=UUID.fromString(body.path("challengeId").asString());
                var sent=mail.messages.get(id);
                assertThat(sent!=null).isEqualTo(email.startsWith("audited"));
                var wrong=client.verify(email,id,sent!=null&&"000000".equals(sent.code())?"000001":"000000");
                assertThat(wrong.statusCode()).isEqualTo(401);
                assertThat(OperatorClient.json(wrong).path("code").asString()).isEqualTo("OTP_INVALID");
                if (sent!=null) {
                    var verified=client.verify(email,id,sent.code());
                    assertThat(verified.statusCode()).isEqualTo(204);
                    assertThat(verified.headers().allValues("Set-Cookie")).anyMatch(value->
                        value.startsWith("OVERLOAD_ADMIN_SESSION=") && value.contains("Max-Age=43200"));
                    client.csrf();
                    assertThat(client.send("/auth/logout","POST",null).statusCode()).isEqualTo(204);
                }
                assertThat(client.send("/me","GET",null).statusCode()).isEqualTo(401);
            }
        }
        assertThat(mail.messages).hasSize(1);
        assertThat(jdbc.queryForList("SELECT action||':'||result||':'||coalesce(after_value,'-') FROM admin_activity WHERE actor_id=? ORDER BY occurred_at",String.class,operator))
            .containsExactly("ADMIN_LOGIN:FAILED:-","ADMIN_LOGIN:SUCCESS:EMAIL_OTP","ADMIN_LOGOUT:SUCCESS:-");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_activity WHERE actor_id=? OR target_id=?",Long.class,member,member)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id NOT IN (SELECT user_id FROM auth_identities)",Long.class)).isZero();
    }

    @Test
    void adminSessionStopsAtIdleAndAbsoluteLimitsWhileTheUserSessionContinues() throws Exception {
        String email="limits@fixture.invalid";
        operator(email);
        try(var user=new OperatorClient(origin,"/api/v1");var idle=new OperatorClient(origin);var busy=new OperatorClient(origin)) {
            user.login(email,mail);
            advance(Duration.ofMinutes(2));
            idle.login(email,mail);
            advance(Duration.ofMinutes(29));
            assertThat(idle.send("/me","GET",null).statusCode()).isEqualTo(200);
            advance(Duration.ofMinutes(29));
            assertThat(idle.send("/me","GET",null).statusCode()).isEqualTo(200);
            // The limit counts from the last request, even when requests come within the same minute.
            advance(Duration.ofSeconds(59));
            assertThat(idle.send("/me","GET",null).statusCode()).isEqualTo(200);
            advance(Duration.ofMinutes(30).minusSeconds(1));
            assertThat(idle.send("/me","GET",null).statusCode()).isEqualTo(200);
            advance(Duration.ofMinutes(30));
            assertThat(idle.send("/me","GET",null).statusCode()).isEqualTo(401);

            busy.login(email,mail);
            for (int step=0;step<24;step++) {
                advance(Duration.ofMinutes(29));
                assertThat(busy.send("/me","GET",null).statusCode()).isEqualTo(200);
            }
            advance(Duration.ofMinutes(23));
            assertThat(busy.send("/me","GET",null).statusCode()).isEqualTo(200);
            advance(Duration.ofMinutes(1));
            assertThat(busy.send("/me","GET",null).statusCode()).isEqualTo(401);
            assertThat(user.send("/auth/session","GET",null).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void onlyAMemberWhoProvesTheAddressLearnsThatTheAccountIsSuspended() throws Exception {
        String email="stopped@fixture.invalid";
        operator("suspender@fixture.invalid");
        var member=app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email),null).id();
        try(var admin=new OperatorClient(origin);var user=new OperatorClient(origin,"/api/v1")) {
            admin.login("suspender@fixture.invalid",mail);
            jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)",member);
            var before=OperatorClient.json(admin.send("/dashboard","GET",null));
            assertThat(before.path("plusUsers").asLong()).isEqualTo(1);
            assertThat(before.path("openInquiries").asLong()).isZero();
            jdbc.update("INSERT INTO support_inquiries(id,user_id,kind,body,created_at) VALUES (?,?,'GENERAL','question',now())",UUID.randomUUID(),member);
            assertThat(OperatorClient.json(admin.send("/dashboard","GET",null)).path("openInquiries").asLong()).isEqualTo(1);

            long version=0;
            for (var reason : List.of(List.of("POLICY_VIOLATION","POLICY_VIOLATION"),List.of("CORRECTION","OPERATIONS"))) {
                assertThat(admin.send("/users/"+member+"/status","PUT",Map.of("value","SUSPENDED","expected","ACTIVE",
                    "expectedVersion",version++,"reason",reason.getFirst())).statusCode()).isEqualTo(200);
                advance(Duration.ofMinutes(2));
                var requested=user.requestCode(email);
                assertThat(requested.statusCode()).isEqualTo(202);
                assertThat(requested.body()).doesNotContain("SUSPENDED");
                var id=UUID.fromString(OperatorClient.json(requested).path("challengeId").asString());
                var wrong=user.verify(email,id,"000000".equals(mail.messages.get(id).code())?"000001":"000000");
                assertThat(wrong.statusCode()).isEqualTo(401);
                assertThat(OperatorClient.json(wrong).path("code").asString()).isEqualTo("OTP_INVALID");
                var proved=user.verify(email,id,mail.messages.get(id).code());
                assertThat(proved.statusCode()).isEqualTo(403);
                assertThat(OperatorClient.json(proved).path("code").asString()).isEqualTo("ACCOUNT_SUSPENDED");
                assertThat(OperatorClient.json(proved).path("reason").asString()).isEqualTo(reason.getLast());
                assertThat(user.send("/auth/session","GET",null).statusCode()).isEqualTo(401);
                assertThat(admin.send("/users/"+member+"/status","PUT",Map.of("value","ACTIVE","expected","SUSPENDED",
                    "expectedVersion",version++,"reason","CORRECTION")).statusCode()).isEqualTo(200);
            }
            advance(Duration.ofMinutes(2));
            user.login(email,mail);
            assertThat(user.send("/auth/session","GET",null).statusCode()).isEqualTo(200);
        }
    }

    private static UUID operator(String email) {
        var id=app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email),"operator").id();
        jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",id);
        return id;
    }

    private static void advance(Duration duration) { EmailOtpFixtures.CLOCK.advance(duration); }
}
