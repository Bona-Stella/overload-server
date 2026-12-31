package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.testfixture.EmailOtpFixtures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

/** The default configuration never calls the video provider: PLUS gets 204 and every other tier 403. */
@Tag("postgres")
@Testcontainers
class AdminPlusLimitIntegrationTests {
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_plus_limit").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());

    @Test
    void onlySuperAdministratorsGrantPlusToAtMostThreeMembersAndRevocationFreesAPlace() throws Exception {
        try(var app=OperatorClient.serve(db)) {
            String origin=app.getEnvironment().getProperty("OVERLOAD_ADMIN_ORIGIN");
            var jdbc=app.getBean(JdbcTemplate.class);
            var accounts=app.getBean(AccountProvisioningService.class);
            var mail=app.getBean(EmailOtpFixtures.FakeSender.class);
            var owner=accounts.provision(VerifiedIdentity.email("owner@fixture.invalid"),null).id();
            jdbc.update("UPDATE users SET admin_role='SUPER_ADMIN' WHERE id=?",owner);
            var staffId=accounts.provision(VerifiedIdentity.email("staff@fixture.invalid"),null).id();
            jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",staffId);
            var members=new ArrayList<UUID>();
            for(int i=1;i<=4;i++) members.add(accounts.provision(VerifiedIdentity.email("member"+i+"@fixture.invalid"),null).id());
            UUID first=members.getFirst(),fourth=members.getLast();
            try(var admin=new OperatorClient(origin);var staff=new OperatorClient(origin);var one=new OperatorClient(origin,"/api/v1");var four=new OperatorClient(origin,"/api/v1")) {
                admin.login("owner@fixture.invalid",mail);
                staff.login("staff@fixture.invalid",mail);
                one.login("member1@fixture.invalid",mail);
                four.login("member4@fixture.invalid",mail);
                assertAccess(one,"FREE",403);
                assertStaffRefused(jdbc,staff,first,"PLUS","FREE",0);

                for(var member:members.subList(0,3)) assertThat(admin.change(member,"tier","PLUS","FREE").statusCode()).isEqualTo(200);
                assertAccess(one,"PLUS",204);
                assertStaffRefused(jdbc,staff,first,"FREE","PLUS",1);

                // Only the refusal is fixed here. Its status and code may change with the administrator wording.
                assertThat(admin.change(fourth,"tier","PLUS","FREE").statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(granted(jdbc)).containsExactlyInAnyOrderElementsOf(members.subList(0,3));
                assertAccess(four,"FREE",403);

                // The refused change must not raise the member's version, so the same request works after a place opens.
                assertThat(admin.send("/users/"+first+"/tier","PUT",Map.of("value","FREE","expected","PLUS",
                    "expectedVersion",1,"reason","OPERATIONS")).statusCode()).isEqualTo(200);
                assertAccess(one,"FREE",403);
                assertThat(admin.change(fourth,"tier","PLUS","FREE").statusCode()).isEqualTo(200);
                assertAccess(four,"PLUS",204);
                assertThat(granted(jdbc)).containsExactlyInAnyOrderElementsOf(members.subList(1,4));
            }
        }
    }

    /** An ordinary administrator sends the current tier and version, so only the role can refuse the change. */
    private static void assertStaffRefused(JdbcTemplate jdbc,OperatorClient staff,UUID member,String value,String expected,long version) throws Exception {
        var before=granted(jdbc);
        var refused=staff.send("/users/"+member+"/tier","PUT",Map.of("value",value,"expected",expected,
            "expectedVersion",version,"reason","OPERATIONS"));
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(OperatorClient.json(refused).findValue("code").asString()).isEqualTo("ACCESS_DENIED");
        assertThat(granted(jdbc)).containsExactlyInAnyOrderElementsOf(before);
        assertThat(jdbc.queryForObject("SELECT admin_version FROM users WHERE id=?",Long.class,member)).isEqualTo(version);
    }
    private static List<UUID> granted(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT user_id FROM exercise_video_access",UUID.class);
    }
    /** Both answers come from the login made before the tier changed. */
    private static void assertAccess(OperatorClient member,String tier,int video) throws Exception {
        assertThat(OperatorClient.json(member.send("/auth/session","GET",null)).findValue("tier").asString()).isEqualTo(tier);
        assertThat(member.send("/standard-exercises/demo-video","GET",null).statusCode()).isEqualTo(video);
    }
}
