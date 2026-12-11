package com.overload.overload_server.account;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AccountTiers {
    public enum Tier { TEST, FREE, PLUS }

    private final JdbcTemplate jdbc;

    public AccountTiers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean isTest(UUID userId) {
        return InternalTestAccount.is(userId) || PublicDemoAccount.is(userId);
    }

    public Tier forUser(UUID userId) {
        if (isTest(userId)) return Tier.TEST;
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id = ?)", Boolean.class, userId))
                ? Tier.PLUS : Tier.FREE;
    }
}
