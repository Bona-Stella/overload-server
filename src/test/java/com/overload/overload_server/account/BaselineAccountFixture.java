package com.overload.overload_server.account;

import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

public final class BaselineAccountFixture {
    private BaselineAccountFixture() { }

    public static Account lock(ApplicationContext app, String email, UUID id) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var account = app.getBean(AccountRepository.class).findByIdentity(VerifiedIdentity.email(email), null).orElseThrow();
        if (!account.id().equals(id) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM user_reauthentication_emails
                    WHERE user_id=? AND email=? AND verification_source='LOCAL_TEST')
                """, Boolean.class, id, email))) {
            throw new IllegalArgumentException("The selected account does not match the designated local test identity");
        }
        return account;
    }

    public static Account reset(ApplicationContext app, Account locked) {
        long next = app.getBean(WorkoutDataDeletion.class).resetLockedGeneration(app.getBean(AccountRepository.class),
                locked.id(), locked.dataGeneration());
        return new Account(locked.id(), next, locked.nickname());
    }

    public static List<String> protectedRows(JdbcTemplate jdbc, UUID id) {
        return jdbc.queryForList("""
                SELECT to_jsonb(a)::text AS value FROM auth_identities a WHERE user_id=?
                UNION ALL SELECT to_jsonb(e)::text FROM user_reauthentication_emails e WHERE user_id=?
                UNION ALL SELECT to_jsonb(v)::text FROM exercise_video_access v WHERE user_id=?
                ORDER BY value
                """, String.class, id, id, id);
    }
}
