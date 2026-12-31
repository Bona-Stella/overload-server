package com.overload.overload_server.auth.google;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.UUID;

@Component @ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class GooglePendingInvalidation {
    private final JdbcTemplate jdbc;
    public GooglePendingInvalidation(JdbcTemplate jdbc){this.jdbc=jdbc;}
    /** Drops every unfinished link attempt of this user, on all of the user's devices. */
    public void retire(UUID user) {
        jdbc.update("""
                DELETE FROM spring_session_attributes a USING spring_session s
                WHERE s.primary_id = a.session_primary_id AND s.principal_name = ? AND a.attribute_name = ?
                """, user.toString(), GoogleLinkRequests.ATTRIBUTE);
    }

    public int deleteExpired(Instant now) {
        var attempts = jdbc.query("""
                SELECT session_primary_id, attribute_bytes FROM spring_session_attributes
                WHERE attribute_name = ? FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Attribute(row.getString(1), row.getBytes(2)), GoogleLinkRequests.ATTRIBUTE);
        var deserializer = new DeserializingConverter();
        int deleted = 0;
        for (var attempt : attempts) {
            if (deserializer.convert(attempt.bytes()) instanceof GoogleLinkRequests.Pending pending
                    && pending.expired(now)) {
                deleted += jdbc.update("""
                        DELETE FROM spring_session_attributes
                        WHERE session_primary_id = ? AND attribute_name = ?
                        """, attempt.primary(), GoogleLinkRequests.ATTRIBUTE);
            }
        }
        return deleted;
    }
    private record Attribute(String primary, byte[] bytes) { }
}
