package com.overload.overload_server.admin;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.testfixture.EmailOtpFixtures;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

/** One browser against the administrator scope, or the user scope when its prefix is given. */
final class OperatorClient implements AutoCloseable {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
    private final String origin;
    private final String prefix;
    private String token,header;

    /** The administrator origin must match the listening port, so the port is chosen first. */
    static ConfigurableApplicationContext serve(PostgreSQLContainer db) throws Exception {
        int port;
        try(var socket=new ServerSocket(0,0,InetAddress.getLoopbackAddress())){port=socket.getLocalPort();}
        byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        EmailOtpFixtures.CLOCK.reset();
        return new SpringApplicationBuilder(OverloadServerApplication.class,EmailOtpFixtures.class)
            .web(WebApplicationType.SERVLET).run("--spring.profiles.active=local,integration",
                "--spring.datasource.url="+db.getJdbcUrl(),"--spring.datasource.username="+db.getUsername(),"--spring.datasource.password="+db.getPassword(),
                "--server.address=127.0.0.1","--server.port="+port,"--OTP_HMAC_KEY="+Base64.getEncoder().encodeToString(key),
                "--OVERLOAD_ADMIN_ORIGIN=http://127.0.0.1:"+port,"--overload.session.cookie.secure=false");
    }

    OperatorClient(String origin){this(origin,AdminScope.PREFIX);}
    OperatorClient(String origin,String prefix){this.origin=origin;this.prefix=prefix;}

    HttpResponse<String> login(String email,EmailOtpFixtures.FakeSender mail) throws Exception {
        var challenge=requestCode(email);
        assertThat(challenge.statusCode()).isEqualTo(202);
        UUID id=UUID.fromString(json(challenge).path("challengeId").asString());
        var verified=verify(email,id,mail.messages.get(id).code());
        assertThat(verified.statusCode()).isEqualTo(204);
        csrf();
        return verified;
    }
    HttpResponse<String> requestCode(String email) throws Exception {
        csrf();
        return send("/auth/email-otp/request","POST",Map.of("email",email));
    }
    HttpResponse<String> verify(String email,UUID id,String code) throws Exception {
        return send("/auth/email-otp/verify","POST",Map.of("email",email,"challengeId",id,"code",code,"deviceId",UUID.randomUUID()));
    }
    void csrf() throws Exception {
        var res=send("/auth/csrf","GET",null);
        assertThat(res.statusCode()).isEqualTo(200);
        var json=json(res);token=json.path("token").asString();header=json.path("headerName").asString();
    }
    HttpResponse<String> change(UUID id,String field,String value,String expected) throws Exception {
        return send("/users/"+id+"/"+field,"PUT",Map.of("value",value,"expected",expected,"expectedVersion",0,"reason","OPERATIONS"));
    }
    HttpResponse<String> send(String path,String method,Object payload) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(origin+prefix+path));
        if(payload==null&&"GET".equals(method))request.GET();
        else request.header("Origin",origin).header(header,token).header("Content-Type","application/json")
            .method(method,payload==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload)));
        return client.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
    static JsonNode json(HttpResponse<String> response){return JSON.readTree(response.body());}
    @Override public void close(){client.close();}
}
