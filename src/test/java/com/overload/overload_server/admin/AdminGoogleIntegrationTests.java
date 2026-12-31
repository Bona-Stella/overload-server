package com.overload.overload_server.admin;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.testfixture.EmailOtpFixtures;
import com.overload.testfixture.GoogleOidcFixtures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.*;
import java.net.http.*;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
@Testcontainers
class AdminGoogleIntegrationTests {
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_admin_google").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());

    @Test
    void existingOperatorAuthenticatesOnSeparateGoogleCallbackButUnknownIdentityCannotJoin() throws Exception {
        int port;
        try(var socket=new ServerSocket(0,0,InetAddress.getLoopbackAddress())){port=socket.getLocalPort();}
        String origin="http://127.0.0.1:"+port;
        try(var provider=new GoogleOidcFixtures.MockProvider()) {
            GoogleOidcFixtures.provider=provider;
            byte[] key=new byte[32];new SecureRandom().nextBytes(key);
            EmailOtpFixtures.CLOCK.reset();
            try(var app=new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class,GoogleOidcFixtures.class)
                .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                    "--spring.datasource.url="+db.getJdbcUrl(),"--spring.datasource.username="+db.getUsername(),"--spring.datasource.password="+db.getPassword(),
                    "--server.address=127.0.0.1","--server.port="+port,"--GOOGLE_OIDC_ENABLED=true","--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),
                    "--GOOGLE_CLIENT_ID="+provider.clientId,"--GOOGLE_CLIENT_SECRET="+provider.clientSecret,
                    "--OVERLOAD_ADMIN_ORIGIN="+origin,"--OVERLOAD_ADMIN_GOOGLE_ENABLED=true","--overload.session.cookie.secure=false")) {
                var jdbc=app.getBean(JdbcTemplate.class);
                var owner=app.getBean(AccountProvisioningService.class)
                    .provision(VerifiedIdentity.email("admin@example.test"),"fixture");
                jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject) VALUES(?,?,'google',?,?)",
                    UUID.randomUUID(),owner.id(),VerifiedIdentity.GOOGLE_ISSUER,provider.subject);
                jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",owner.id());
                try(var client=client()) {
                    var callback=flow(client,origin);
                    assertThat(callback.statusCode()).isEqualTo(302);
                    assertThat(callback.headers().firstValue("Location")).contains(origin+"/");
                    assertThat(get(client,origin+"/api/v1/admin/me").body()).contains(owner.id().toString(),"ADMIN");
                    assertThat(get(client,origin+"/api/v1/auth/session").statusCode()).isEqualTo(401);
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_device_sessions WHERE user_id=? AND admin_scope",Long.class,owner.id())).isEqualTo(1L);
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_activity WHERE actor_id=? AND action='ADMIN_LOGIN' AND result='SUCCESS' AND after_value='GOOGLE'",Long.class,owner.id())).isEqualTo(1L);
                    jdbc.update("UPDATE users SET admin_role='USER' WHERE id=?",owner.id());
                    assertThat(get(client,origin+"/api/v1/admin/me").statusCode()).isEqualTo(403);
                }
                jdbc.update("UPDATE users SET suspended=true WHERE id=?",owner.id());
                try(var suspended=client();var operatorPage=client()) {
                    assertThat(flow(suspended,origin,"/oauth2/authorization/google").headers().firstValue("Location"))
                        .contains("/auth/google/failure?google=suspended&reason=OPERATIONS");
                    assertThat(get(suspended,origin+"/api/v1/auth/session").statusCode()).isEqualTo(401);
                    assertThat(flow(operatorPage,origin).headers().firstValue("Location")).contains(origin+"/?login=failed");
                }
                provider.subject="unregistered-google-subject";
                try(var outsider=client()) {
                    assertThat(flow(outsider,origin).headers().firstValue("Location")).contains(origin+"/?login=failed");
                    assertThat(get(outsider,origin+"/api/v1/admin/me").statusCode()).isEqualTo(401);
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM users",Long.class)).isEqualTo(1L);
                }
            }
        } finally { GoogleOidcFixtures.provider=null; }
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static HttpResponse<String> flow(HttpClient client,String origin) throws Exception {
        return flow(client,origin,"/api/v1/admin/auth/google/admin-google");
    }

    private static HttpResponse<String> flow(HttpClient client,String origin,String path) throws Exception {
        var start=get(client,origin+path+"?deviceId="+UUID.randomUUID());
        assertThat(start.statusCode()).isEqualTo(302);
        var provider=get(client,start.headers().firstValue("Location").orElseThrow());
        assertThat(provider.statusCode()).isEqualTo(302);
        return get(client,provider.headers().firstValue("Location").orElseThrow());
    }

    private static HttpResponse<String> get(HttpClient client,String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),HttpResponse.BodyHandlers.ofString());
    }
}
