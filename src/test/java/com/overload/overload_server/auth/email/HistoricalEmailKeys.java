package com.overload.overload_server.auth.email;

import org.springframework.jdbc.core.JdbcTemplate;

/** Only for isolated pre-V87 migration fixtures, before starting the Spring application. */
public final class HistoricalEmailKeys {
    private HistoricalEmailKeys() {}

    public static EmailProtection initialize(JdbcTemplate jdbc) {
        var protection = new EmailProtection(
                System.getProperty("EMAIL_AES_KEY"), System.getProperty("EMAIL_SEARCH_HMAC_KEY"), 1, "");
        var check = protection.keyCheck();
        jdbc.update("INSERT INTO email_key_configuration (key_check) VALUES (?)",protection.encrypt(check,check));
        return protection;
    }
}
