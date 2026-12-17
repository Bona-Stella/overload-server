package com.overload.overload_server.account;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.auth.email.EmailKeyConfiguration;
import com.overload.overload_server.auth.email.EmailProtection;
import com.overload.overload_server.catalog.PrivateReviewCatalog;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

/** Operator-only bootstrap for the empty review database. Account creation is absent from the HTTP flow. */
public final class PrivateReviewAccounts {
    private PrivateReviewAccounts() { }

    public static void main(String[] args) {
        if (args.length != 0 || !"private-review".equals(System.getenv("SPRING_PROFILES_ACTIVE"))) {
            throw new IllegalArgumentException("Explicit private-review bootstrap required");
        }
        try (var app = new SpringApplicationBuilder(OverloadServerApplication.class)
                .web(WebApplicationType.NONE).run()) {
            var env = app.getEnvironment();
            var jdbc = app.getBean(JdbcTemplate.class);
            var url = env.getProperty("spring.datasource.url", "");
            if (!Arrays.equals(env.getActiveProfiles(), new String[]{"private-review"})
                    || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/overload_catalog_dev")
                    || !"overload_catalog_dev".equals(jdbc.queryForObject("select current_database()", String.class))) {
                throw new IllegalStateException("Unexpected private review database");
            }
            var accounts = app.getBean(AccountRepository.class);
            new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(transaction -> {
                long generation = accounts.lockLoginGeneration();
                jdbc.execute("lock table users in share row exclusive mode");
                EmailKeyConfiguration.initializeAndVerify(jdbc, app.getBean(EmailProtection.class));
                try {
                    PrivateReviewCatalog.ensure(jdbc, url);
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
                var present = Set.copyOf(jdbc.queryForList("select id from users", UUID.class));
                if (present.isEmpty()) {
                    create(accounts, InternalTestAccount.ID, InternalTestAccount.EMAIL, "Developer", generation);
                    create(accounts, PublicDemoAccount.ID, PublicDemoAccount.EMAIL, "공동 데모", generation);
                } else if (!present.equals(Set.of(InternalTestAccount.ID, PublicDemoAccount.ID))
                        || !matches(accounts, InternalTestAccount.ID, InternalTestAccount.EMAIL)
                        || !matches(accounts, PublicDemoAccount.ID, PublicDemoAccount.EMAIL)) {
                    throw new IllegalStateException("Review database contains unexpected accounts or credentials");
                }
            });
            System.out.println("Private review accounts are ready.");
        }
    }

    private static void create(AccountRepository accounts, UUID id, String email, String name, long generation) {
        var account = accounts.createUser(id, name);
        if (!accounts.claimIdentity(account, VerifiedIdentity.email(email), generation)) {
            throw new IllegalStateException("Reserved review identity is already in use");
        }
        accounts.insertInitialWorkoutData(id, account.dataGeneration());
    }

    private static boolean matches(AccountRepository accounts, UUID id, String email) {
        return accounts.findByIdentity(VerifiedIdentity.email(email), null).filter(account -> id.equals(account.id())).isPresent();
    }
}


