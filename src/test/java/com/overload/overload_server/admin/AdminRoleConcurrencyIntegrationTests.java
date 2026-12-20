package com.overload.overload_server.admin;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.testfixture.EmailOtpFixtures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.*;
import java.net.http.*;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
@Testcontainers
class AdminRoleConcurrencyIntegrationTests {
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_admin_role").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());
    private static final JsonMapper JSON=JsonMapper.builder().build();

    @Test
    void concurrentMutualDemotionPreservesOneActiveSuperAdminAndRejectsReservedAndSelf() throws Exception {
        int port;
        try(var socket=new ServerSocket(0,0,InetAddress.getLoopbackAddress())){port=socket.getLocalPort();}
        String origin="http://127.0.0.1:"+port;
        byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        EmailOtpFixtures.CLOCK.reset();
        try(var app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class)
            .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                "--spring.datasource.url="+db.getJdbcUrl(),"--spring.datasource.username="+db.getUsername(),"--spring.datasource.password="+db.getPassword(),
                "--server.address=127.0.0.1","--server.port="+port,"--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),
                "--OVERLOAD_ADMIN_ORIGIN="+origin,"--overload.session.cookie.secure=false")) {
            var jdbc=app.getBean(JdbcTemplate.class);
            var accounts=app.getBean(AccountProvisioningService.class);
            var mail=app.getBean(EmailOtpFixtures.FakeSender.class);
            var first=accounts.provision(VerifiedIdentity.email("first@fixture.invalid"),"first");
            var second=accounts.provision(VerifiedIdentity.email("second@fixture.invalid"),"second");
            jdbc.update("UPDATE users SET admin_role='SUPER_ADMIN' WHERE id IN (?,?)",first.id(),second.id());
            var staff=accounts.provision(VerifiedIdentity.email("staff@fixture.invalid"),"staff");
            jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",staff.id());
            jdbc.update("INSERT INTO users(id) VALUES (?)",InternalTestAccount.ID);
            try(var a=new OperatorClient(origin);var b=new OperatorClient(origin);var c=new OperatorClient(origin);var threads=Executors.newFixedThreadPool(2)) {
                a.login("first@fixture.invalid",mail);b.login("second@fixture.invalid",mail);c.login("staff@fixture.invalid",mail);
                assertThat(c.change(first.id(),"tier","PLUS","FREE").statusCode()).isEqualTo(403);
                assertThat(c.send("/dashboard","GET",null).statusCode()).isEqualTo(200);
                var scoped=JSON.readTree(c.send("/audit-logs","GET",null).body()).path("items");
                assertThat(scoped.size()).isPositive();
                scoped.forEach(row->assertThat(row.path("actorId").asString()).isEqualTo(staff.id().toString()));
                jdbc.execute("ALTER TABLE admin_activity ADD CONSTRAINT audit_fixture_failure CHECK (action <> 'USER_READ')");
                try { assertThat(a.send("/users/"+second.id(),"GET",null).statusCode()).isEqualTo(503); }
                finally { jdbc.execute("ALTER TABLE admin_activity DROP CONSTRAINT audit_fixture_failure"); }
                assertThat(a.change(first.id(),"role","USER","SUPER_ADMIN").statusCode()).isEqualTo(403);
                assertThat(a.change(InternalTestAccount.ID,"tier","PLUS","TEST").statusCode()).isEqualTo(403);
                var start=new CountDownLatch(1);
                var fromA=threads.submit(()->{start.await();return a.change(second.id(),"role","ADMIN","SUPER_ADMIN").statusCode();});
                var fromB=threads.submit(()->{start.await();return b.change(first.id(),"role","ADMIN","SUPER_ADMIN").statusCode();});
                start.countDown();
                int x=fromA.get(),y=fromB.get();
                assertThat(java.util.List.of(x,y)).contains(200).anyMatch(s->s==401||s==403);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE admin_role='SUPER_ADMIN' AND NOT suspended AND NOT recovery_auth_locked",Long.class)).isEqualTo(1L);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE admin_role='ADMIN'",Long.class)).isEqualTo(2L);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_activity WHERE action='USER_ROLE' AND result='SUCCESS'",Long.class)).isEqualTo(1L);
            }
        }
    }

    private static final class OperatorClient implements AutoCloseable {
        private final HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        private final String origin;
        private String token,header;
        OperatorClient(String origin){this.origin=origin;}
        void login(String email,EmailOtpFixtures.FakeSender mail) throws Exception {
            csrf();
            var challenge=send("/auth/email-otp/request","POST",EmailOtpFixtures.signupRequest(email));
            assertThat(challenge.statusCode()).isEqualTo(202);
            UUID id=UUID.fromString(JSON.readTree(challenge.body()).path("challengeId").asString());
            assertThat(send("/auth/email-otp/verify","POST",Map.of("email",email,"challengeId",id,"code",mail.messages.get(id).code(),"deviceId",UUID.randomUUID())).statusCode()).isEqualTo(204);
            csrf();
        }
        void csrf() throws Exception {
            var res=send("/auth/csrf","GET",null);
            assertThat(res.statusCode()).isEqualTo(200);
            var json=JSON.readTree(res.body());token=json.path("token").asString();header=json.path("headerName").asString();
        }
        HttpResponse<String> change(UUID id,String field,String value,String expected) throws Exception {
            return send("/users/"+id+"/"+field,"PUT",Map.of("value",value,"expected",expected,"expectedVersion",0,"reason","OPERATIONS"));
        }
        HttpResponse<String> send(String path,String method,Object payload) throws Exception {
            var request=HttpRequest.newBuilder(URI.create(origin+AdminScope.PREFIX+path));
            if(payload==null)request.GET();
            else request.header("Origin",origin).header(header,token).header("Content-Type","application/json")
                .method(method,HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload)));
            return client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        }
        @Override public void close(){client.close();}
    }
}
