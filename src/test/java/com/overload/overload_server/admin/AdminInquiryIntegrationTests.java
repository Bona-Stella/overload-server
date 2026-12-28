package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.support.SupportInquiries;
import com.overload.testfixture.EmailOtpFixtures;
import org.junit.jupiter.api.*;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("postgres")
@Testcontainers
class AdminInquiryIntegrationTests {
    private static final String PATH="/support/inquiries";
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_admin_inquiry").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());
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
    void submissionsRepeatSafelyAndStopAtEveryLimit() throws Exception {
        var member=account("limits@fixture.invalid");
        try(var client=new OperatorClient(origin,"/api/v1")) {
            client.login("limits@fixture.invalid",mail);
            startOfSeoulDay();
            var first=submission(member,"GENERAL","첫 문의");
            var accepted=client.send(PATH,"POST",first);
            assertThat(accepted.statusCode()).isEqualTo(201);
            assertThat(client.send(PATH,"POST",first).body()).isEqualTo(accepted.body());
            var changed=new HashMap<>(first);
            changed.put("body","다른 내용");
            assertFailure(client.send(PATH,"POST",changed),409,"REQUEST_CONFLICT");
            assertThat(rows(member)).isEqualTo(1);

            var early=client.send(PATH,"POST",submission(member,"GENERAL","너무 빠른 문의"));
            assertFailure(early,429,"INQUIRY_TOO_SOON");
            assertThat(early.headers().firstValue("Retry-After")).contains("60");
            advance(Duration.ofMinutes(1));
            try(var pool=Executors.newFixedThreadPool(2)) {
                var parallel=Stream.of("동시 1","동시 2").map(text->pool.submit(()->client.send(PATH,"POST",submission(member,"FEATURE",text)))).toList();
                assertThat(List.of(parallel.get(0).get().statusCode(),parallel.get(1).get().statusCode())).containsExactlyInAnyOrder(201,429);
            }
            advance(Duration.ofMinutes(1));
            assertThat(client.send(PATH,"POST",submission(member,"BUG","세 번째")).statusCode()).isEqualTo(201);
            advance(Duration.ofMinutes(1));
            var open=client.send(PATH,"POST",submission(member,"BUG","네 번째"));
            assertFailure(open,429,"INQUIRY_OPEN_LIMIT");
            assertThat(open.headers().firstValue("Retry-After")).isEmpty();

            complete(member);
            for(int sent=0;sent<2;sent++) {
                assertThat(client.send(PATH,"POST",submission(member,"GENERAL","추가 "+sent)).statusCode()).isEqualTo(201);
                advance(Duration.ofMinutes(1));
            }
            complete(member);
            var daily=client.send(PATH,"POST",submission(member,"GENERAL","여섯 번째"));
            assertFailure(daily,429,"INQUIRY_DAILY_LIMIT");
            advance(Duration.ofSeconds(Long.parseLong(daily.headers().firstValue("Retry-After").orElseThrow())));
            assertThat(client.send(PATH,"POST",submission(member,"GENERAL","다음 날")).statusCode()).isEqualTo(201);
        }
    }

    @Test
    void invalidOrMisdirectedSubmissionsAreNeverStored() throws Exception {
        var member=account("invalid@fixture.invalid");
        try(var client=new OperatorClient(origin,"/api/v1")) {
            client.csrf();
            assertThat(client.send(PATH,"POST",submission(member,"GENERAL","로그인 전")).statusCode()).isEqualTo(401);
            client.login("invalid@fixture.invalid",mail);
            assertFailure(client.send(PATH,"POST",submission(UUID.randomUUID(),"GENERAL","다른 계정")),409,"ACCOUNT_CHANGED");
            for(var change : List.<Map<String,Object>>of(Map.of("kind","OTHER"),Map.of("body"," \n "),Map.of("body","가".repeat(2001)),
                    Map.of("body","a\u0000b"),Map.of("requestId","not-a-uuid"),Map.of("execution","desktop"),
                    Map.of("kind","GENERAL","error",Map.of("title","오류","occurredAt","2026-12-26T00:00:00Z")),
                    Map.of("error",Map.of("title","오류")),
                    Map.of("error",Map.of("title","오류","occurredAt","2026-12-26T00:00:00Z","requestId","x")))) {
                var body=submission(member,"BUG","내용");
                body.putAll(change);
                assertFailure(client.send(PATH,"POST",body),400,"INVALID_REQUEST");
            }
            assertThat(rows(member)).isZero();
            assertThat(client.send(PATH,"POST",submission(member,"GENERAL","가".repeat(2000))).statusCode()).isEqualTo(201);
        }
    }

    @Test
    void operatorsReadAnswerAndCompleteInquiriesWithoutLeavingPersonalDataInTheAudit() throws Exception {
        var member=account("asker@fixture.invalid");
        var operator=account("reader@fixture.invalid");
        jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",operator);
        try(var user=new OperatorClient(origin,"/api/v1");var admin=new OperatorClient(origin)) {
            user.login("asker@fixture.invalid",mail);
            var sent=submission(member,"BUG","저장 버튼이\r\n동작하지 않아요");
            sent.put("appVersion","0.15.76");
            sent.put("execution","standalone");
            sent.put("error",Map.of("title","운동을 저장하지 못했어요.","errorCode","HTTP","occurredAt","2026-12-26T01:02:03Z",
                "status",500,"requestId",UUID.randomUUID().toString(),"unexpected","dropped"));
            assertThat(user.send(PATH,"POST",sent).statusCode()).isEqualTo(201);
            var id=sent.get("requestId");
            assertThat(admin.send("/inquiries?kind=BUG","GET",null).statusCode()).isEqualTo(401);

            admin.login("reader@fixture.invalid",mail);
            var listed=OperatorClient.json(admin.send("/inquiries?kind=BUG&status=OPEN","GET",null)).path("items");
            assertThat(listed).anySatisfy(item->{
                assertThat(item.path("id").asString()).isEqualTo(id.toString());
                assertThat(item.path("hasError").asBoolean()).isTrue();
            });
            assertThat(admin.send("/inquiries?kind=FEATURE","GET",null).body()).doesNotContain(id.toString());
            assertThat(OperatorClient.json(admin.send("/inquiries?kind=&status=","GET",null)).path("items")).anySatisfy(item->{
                assertThat(item.path("id").asString()).isEqualTo(id.toString());
                assertThat(item.path("kind").asString()).isEqualTo("BUG");
            });
            assertThat(admin.send("/inquiries?kind=OTHER","GET",null).statusCode()).isEqualTo(400);
            var detail=OperatorClient.json(admin.send("/inquiries/"+id,"GET",null));
            assertThat(detail.path("body").asString()).isEqualTo("저장 버튼이\n동작하지 않아요");
            assertThat(detail.path("error").path("status").asInt()).isEqualTo(500);
            assertThat(detail.path("error").has("unexpected")).isFalse();
            assertThat(detail.toString()).doesNotContain("asker@");
            assertThat(OperatorClient.json(admin.send("/inquiries/"+id+"/contact","GET",null)).path("email").asString())
                .isEqualTo("asker@fixture.invalid");

            assertThat(admin.send("/inquiries/"+id+"/status","PUT",Map.of("expected","RECEIVED","value","IN_PROGRESS")).statusCode()).isEqualTo(200);
            assertFailure(admin.send("/inquiries/"+id+"/status","PUT",Map.of("expected","RECEIVED","value","DONE")),409,"STATE_CHANGED");
            var done=admin.send("/inquiries/"+id+"/status","PUT",Map.of("expected","IN_PROGRESS","value","DONE"));
            assertThat(OperatorClient.json(done).path("completedAt").asString()).isNotBlank();
            assertThat(admin.send("/inquiries?kind=BUG&status=OPEN","GET",null).body()).doesNotContain(id.toString());

            assertThat(jdbc.queryForList("SELECT action FROM admin_activity WHERE actor_id=? AND target_id=? AND result='SUCCESS' ORDER BY occurred_at",String.class,operator,member))
                .containsExactly("INQUIRY_LIST_ACCESS","INQUIRY_LIST_ACCESS","INQUIRY_READ","INQUIRY_CONTACT_READ","INQUIRY_STATUS","INQUIRY_STATUS");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_activity a WHERE a::text LIKE '%asker@%' OR a::text LIKE '%저장 버튼%'",Long.class)).isZero();

            var inquiries=app.getBean(SupportInquiries.class);
            jdbc.update("UPDATE support_inquiries SET completed_at=? WHERE id=?",java.sql.Timestamp.from(EmailOtpFixtures.CLOCK.instant().minus(Duration.ofDays(30)).plusSeconds(1)),id);
            inquiries.deleteExpired();
            assertThat(rows(member)).isEqualTo(1);
            advance(Duration.ofSeconds(1));
            inquiries.deleteExpired();
            assertThat(rows(member)).isZero();
        }
    }

    @Test
    void operatorsChangeAndDeleteASelectionTogetherOrNotAtAll() throws Exception {
        var member=account("selected@fixture.invalid");
        var operator=account("selector@fixture.invalid");
        jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",operator);
        var first=stored(member);
        var second=stored(member);
        var untouched=stored(member);
        try(var admin=new OperatorClient(origin)) {
            admin.csrf();
            assertThat(admin.send("/inquiries","DELETE",selection(null,first,"RECEIVED")).statusCode()).isEqualTo(401);
            admin.login("selector@fixture.invalid",mail);
            assertThat(admin.send("/inquiries/"+first+"/status","PUT",Map.of("expected","RECEIVED","value","IN_PROGRESS")).statusCode()).isEqualTo(200);

            assertFailure(admin.send("/inquiries/status","PUT",selection("DONE",first,"RECEIVED",second,"RECEIVED")),409,"STATE_CHANGED");
            assertFailure(admin.send("/inquiries","DELETE",selection(null,first,"RECEIVED",second,"RECEIVED")),409,"STATE_CHANGED");
            assertFailure(admin.send("/inquiries","DELETE",selection(null,second,"RECEIVED",UUID.randomUUID(),"RECEIVED")),409,"STATE_CHANGED");
            for(var invalid : List.of(selection("DONE"),selection("OPEN",second,"RECEIVED"),selection("DONE",second,"RECEIVED",second,"RECEIVED")))
                assertFailure(admin.send("/inquiries/status","PUT",invalid),400,"INVALID_REQUEST");
            assertFailure(admin.send("/inquiries","DELETE",selection(null)),400,"INVALID_REQUEST");
            assertThat(statuses(member)).containsExactlyInAnyOrder("IN_PROGRESS","RECEIVED","RECEIVED");

            var changed=admin.send("/inquiries/status","PUT",selection("IN_PROGRESS",first,"IN_PROGRESS",second,"RECEIVED"));
            assertThat(OperatorClient.json(changed).path("count").asInt()).as("already in progress is left alone").isEqualTo(1);
            assertThat(admin.send("/inquiries/status","PUT",selection("DONE",first,"IN_PROGRESS",second,"IN_PROGRESS")).statusCode()).isEqualTo(200);
            assertThat(statuses(member)).containsExactlyInAnyOrder("DONE","DONE","RECEIVED");
            var deleted=admin.send("/inquiries","DELETE",selection(null,first,"DONE",second,"DONE"));
            assertThat(OperatorClient.json(deleted).path("count").asInt()).isEqualTo(2);
            assertThat(jdbc.queryForList("SELECT id FROM support_inquiries WHERE user_id=?",UUID.class,member)).containsExactly(untouched);

            assertThat(jdbc.queryForList("SELECT action||':'||before_value||':'||coalesce(after_value,'') FROM admin_activity WHERE actor_id=? AND target_id=? AND result='SUCCESS'",String.class,operator,member))
                .containsExactlyInAnyOrder("INQUIRY_STATUS:RECEIVED:IN_PROGRESS","INQUIRY_STATUS:RECEIVED:IN_PROGRESS",
                    "INQUIRY_STATUS:IN_PROGRESS:DONE","INQUIRY_STATUS:IN_PROGRESS:DONE","INQUIRY_DELETE:DONE:","INQUIRY_DELETE:DONE:");
        }
    }

    private static UUID stored(UUID member) {
        var id=UUID.randomUUID();
        jdbc.update("INSERT INTO support_inquiries(id,user_id,kind,body,created_at) VALUES (?,?,'GENERAL','선택할 문의',clock_timestamp())",id,member);
        return id;
    }

    private static Map<String,Object> selection(String value,Object... idsAndStatuses) {
        var items=new java.util.ArrayList<Map<String,Object>>();
        for(int i=0;i<idsAndStatuses.length;i+=2) items.add(Map.of("id",idsAndStatuses[i],"expected",idsAndStatuses[i+1]));
        var body=new HashMap<String,Object>(Map.of("items",items));
        body.put("value",value);
        return body;
    }

    private static List<String> statuses(UUID member) {
        return jdbc.queryForList("SELECT status FROM support_inquiries WHERE user_id=?",String.class,member);
    }

    private static UUID account(String email) {
        return app.getBean(AccountProvisioningService.class).provision(VerifiedIdentity.email(email),"fixture").id();
    }

    private static Map<String,Object> submission(UUID owner,String kind,String body) {
        return new HashMap<>(Map.of("requestId",UUID.randomUUID(),"expectedUserId",owner,"kind",kind,"body",body));
    }

    private static void complete(UUID member) {
        jdbc.update("UPDATE support_inquiries SET status='DONE',completed_at=created_at WHERE user_id=? AND status<>'DONE'",member);
    }

    private static long rows(UUID member) {
        return jdbc.queryForObject("SELECT count(*) FROM support_inquiries WHERE user_id=?",Long.class,member);
    }

    private static void assertFailure(HttpResponse<String> response,int status,String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(OperatorClient.json(response).path("code").asString()).isEqualTo(code);
    }

    private static void startOfSeoulDay() {
        var now=EmailOtpFixtures.CLOCK.instant();
        var zone=ZoneId.of("Asia/Seoul");
        advance(Duration.between(now,now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()));
    }

    private static void advance(Duration duration) { EmailOtpFixtures.CLOCK.advance(duration); }
}
