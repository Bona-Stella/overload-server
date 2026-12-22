package com.overload.overload_server.admin;

import com.overload.overload_server.account.PublicDemoAccount;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("postgres")
@Testcontainers
class AdminMigrationIntegrationTests {
    @Container
    static final PostgreSQLContainer db=new PostgreSQLContainer("postgres:18.7-alpine")
        .withDatabaseName("overload_admin_migration").withUsername("overload_fixture").withPassword(UUID.randomUUID().toString());

    @Test
    void upgradePreservesMembersGrantsNoticesAndReadsAndFencesAccessChanges() {
        var source=Flyway.configure().dataSource(db.getJdbcUrl(),db.getUsername(),db.getPassword()).target("83").load();
        source.migrate();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(),db.getUsername(),db.getPassword()));
        UUID member=UUID.randomUUID(),notice=UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,nickname) VALUES (?,?)",member,"fixture");
        jdbc.update("INSERT INTO users(id) VALUES (?)",PublicDemoAccount.ID);
        jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)",member);
        jdbc.update("INSERT INTO notices(id,notice_key,title,body,type,status,published_at) VALUES (?,'fixture','Title','Body','GENERAL','PUBLISHED',statement_timestamp())",notice);
        jdbc.update("INSERT INTO account_notice_reads(user_id,notice_id,read_revision) VALUES (?,?,1)",member,notice);
        jdbc.update("INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext) SELECT gen_random_uuid(),id,'email','overload:email',repeat(md5(id::text),2),decode('00','hex') FROM users");
        var history=jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank");
        var latest=Flyway.configure().dataSource(db.getJdbcUrl(),db.getUsername(),db.getPassword()).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(4);
        assertThat(latest.info().current().getVersion().toString()).isEqualTo("87");
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::int<=83 ORDER BY installed_rank")).isEqualTo(history);
        assertThat(jdbc.queryForMap("SELECT nickname,admin_role,suspended,admin_version FROM users WHERE id=?",member))
            .containsEntry("nickname","fixture").containsEntry("admin_role","USER").containsEntry("suspended",false).containsEntry("admin_version",0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_video_access WHERE user_id=?",Long.class,member)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT read_revision FROM account_notice_reads WHERE user_id=? AND notice_id=?",Integer.class,member,notice)).isEqualTo(1);
        var before=jdbc.queryForObject("SELECT recovery_auth_version FROM users WHERE id=?",UUID.class,member);
        jdbc.update("UPDATE users SET suspended=true WHERE id=?",member);
        assertThat(jdbc.queryForObject("SELECT recovery_auth_version FROM users WHERE id=?",UUID.class,member)).isNotEqualTo(before);
        assertThatThrownBy(()->jdbc.update("UPDATE users SET admin_role='ADMIN' WHERE id=?",PublicDemoAccount.ID))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("UPDATE notices SET status='DRAFT',published_at=NULL WHERE id=?",notice);
        assertThat(jdbc.queryForObject("SELECT ever_published FROM notices WHERE id=?",Boolean.class,notice)).isTrue();
        latest.validate();
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }
}
