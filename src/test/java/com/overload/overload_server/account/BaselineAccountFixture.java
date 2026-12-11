package com.overload.overload_server.account;

import com.overload.overload_server.auth.email.EmailProtection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

public final class BaselineAccountFixture {
    private BaselineAccountFixture() { }

    public static Account provisionInternal(ApplicationContext app) {
        var repository = app.getBean(AccountRepository.class);
        long generation = repository.lockLoginGeneration();
        var account = repository.createUser(InternalTestAccount.ID, "내부 검수");
        if (!repository.claimIdentity(account, VerifiedIdentity.email(InternalTestAccount.EMAIL), generation)) {
            throw new IllegalStateException("Internal review identity is already assigned");
        }
        repository.insertInitialWorkoutData(account.id(), account.dataGeneration());
        return account;
    }

    public static Account lock(ApplicationContext app, String email, UUID id) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var account = app.getBean(AccountRepository.class).findByIdentity(VerifiedIdentity.email(email), null).orElseThrow();
        if (!account.id().equals(id) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM user_reauthentication_emails
                    WHERE user_id=? AND email_lookup=? AND verification_source='LOCAL_TEST')
                """, Boolean.class, id, app.getBean(EmailProtection.class).lookup(email)))) {
            throw new IllegalArgumentException("The selected account does not match the designated local test identity");
        }
        return account;
    }

    public static Account reset(ApplicationContext app, Account locked) {
        long next = app.getBean(WorkoutDataDeletion.class).resetLockedGeneration(app.getBean(AccountRepository.class),
                locked.id(), locked.dataGeneration());
        return new Account(locked.id(), next, locked.nickname());
    }

    public static Account lockPublicDemo(ApplicationContext app, long expected) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var repository = app.getBean(AccountRepository.class);
        var loginGeneration = repository.lockLoginGeneration();
        var identity = VerifiedIdentity.email(PublicDemoAccount.EMAIL);
        var existing = repository.findByIdentity(identity, null);
        if (existing.isEmpty()) {
            if (expected != 0) throw new IllegalArgumentException("Creating the public demo requires expected generation 0");
            var created = repository.createUser(PublicDemoAccount.ID, "공개 체험");
            if (!repository.claimIdentity(created, identity, loginGeneration)) {
                throw new IllegalStateException("Public demo identity is already assigned");
            }
            repository.insertInitialWorkoutData(created.id(), created.dataGeneration());
            return created;
        }
        var account = existing.orElseThrow();
        if (!PublicDemoAccount.is(account.id()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM auth_identities WHERE user_id=?)=1
                    AND NOT EXISTS (SELECT 1 FROM user_reauthentication_emails WHERE user_id=?)
                    AND NOT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id=?)
                """, Boolean.class, account.id(), account.id(), account.id()))) {
            throw new IllegalArgumentException("Public demo identity or permissions differ from policy");
        }
        return account;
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
