package com.overload.overload_server.notice;

import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class NoticeService {
    private static final String VISIBLE = """
            n.status = 'PUBLISHED' AND (? OR n.published_at <= statement_timestamp())
            """;
    private static final String FIELDS = """
            n.id, n.title, n.type, n.importance, n.published_at, n.updated_at, n.effective_on,
                n.terms_version, n.privacy_version, n.revision,
                COALESCE(r.read_revision = n.revision, false) AS read
            """;
    private static final String FROM_VISIBLE = """
            FROM notices n
            LEFT JOIN account_notice_reads r ON r.notice_id = n.id AND r.user_id = ?
            WHERE
            """ + VISIBLE;

    private final JdbcTemplate jdbc;
    private final boolean preview;

    NoticeService(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        preview = environment.getProperty("OVERLOAD_NOTICES_PREVIEW", Boolean.class, false)
                && environment.acceptsProfiles(Profiles.of("(local | common-review) & !production & !prod"))
                && "127.0.0.1".equals(environment.getProperty("server.address"));
    }

    public long visibleCount() {
        return jdbc.queryForObject("SELECT count(*) FROM notices n WHERE "+VISIBLE,Long.class,preview);
    }

    ListView list(UUID owner) {
        return new ListView(owner, jdbc.query("SELECT " + FIELDS + FROM_VISIBLE + " ORDER BY n.published_at DESC, n.id DESC",
                (row, index) -> summary(row), reader(owner), preview));
    }

    Optional<Detail> detail(UUID owner, UUID id) {
        return jdbc.query("SELECT n.body, " + FIELDS + FROM_VISIBLE + " AND n.id = ?",
                (row, index) -> new Detail(owner, summary(row), row.getString("body")),
                reader(owner), preview, id).stream().findFirst();
    }

    @Transactional
    public ReadResult markRead(UUID owner, UUID id, int revision) {
        var current = jdbc.query("SELECT n.revision FROM notices n WHERE " + VISIBLE + " AND n.id = ? FOR SHARE",
                (row, index) -> row.getInt("revision"), preview, id);
        if (current.isEmpty()) return ReadResult.NOT_FOUND;
        if (current.getFirst() != revision) return ReadResult.REVISION_CHANGED;
        jdbc.update("""
                INSERT INTO account_notice_reads (user_id, notice_id, read_revision)
                VALUES (?, ?, ?)
                ON CONFLICT (user_id, notice_id) DO UPDATE
                    SET read_revision = EXCLUDED.read_revision, read_at = EXCLUDED.read_at
                    WHERE account_notice_reads.read_revision < EXCLUDED.read_revision
                """, owner, id, revision);
        return ReadResult.CONFIRMED;
    }

    private static UUID reader(UUID owner) {
        return PublicDemoAccount.is(owner) ? null : owner;
    }

    private static Summary summary(ResultSet row) throws SQLException {
        return new Summary(row.getObject("id", UUID.class), row.getString("title"),
                row.getString("type"), row.getString("importance"),
                row.getObject("published_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant(),
                row.getObject("effective_on", LocalDate.class),
                row.getString("terms_version"), row.getString("privacy_version"),
                row.getInt("revision"), row.getBoolean("read"));
    }

    enum ReadResult { CONFIRMED, NOT_FOUND, REVISION_CHANGED }

    record Summary(UUID id, String title, String type, String importance, Instant publishedAt,
                   Instant updatedAt, LocalDate effectiveOn, String termsVersion, String privacyVersion,
                   int revision, boolean read) {}

    record ListView(UUID userId, List<Summary> items) {}

    record Detail(UUID userId, Summary notice, String body) {}
}
