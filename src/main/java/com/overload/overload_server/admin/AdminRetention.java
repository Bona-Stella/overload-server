package com.overload.overload_server.admin;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Enabled only after the operational retention schedule and independent audit copy are established. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name="OVERLOAD_ADMIN_RETENTION_ENABLED",havingValue="true")
class AdminRetention {
    private final JdbcTemplate jdbc;

    AdminRetention(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Scheduled(cron="0 15 4 * * *",zone="UTC")
    @Transactional
    public void expire() {
        jdbc.update("""
            DELETE FROM admin_activity WHERE
                (action IN ('ADMIN_BOOTSTRAP','USER_ROLE') AND occurred_at < statement_timestamp()-interval '3 years')
                OR (action NOT IN ('ADMIN_BOOTSTRAP','USER_ROLE') AND occurred_at < statement_timestamp()-interval '2 years')
            """);
        jdbc.update("DELETE FROM admin_invitation WHERE created_at < statement_timestamp()-interval '30 days'");
        jdbc.update("DELETE FROM admin_delete_receipt WHERE created_at < statement_timestamp()-interval '1 year'");
    }
}
