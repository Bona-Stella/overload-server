package com.overload.overload_server.auth.email;

import static com.overload.overload_server.account.InternalTestAccount.EMAIL;
import static com.overload.overload_server.account.InternalTestAccount.ID;
import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.UUID;

public final class LocalCatalogLogin {
    private static final String DATABASE = "overload_catalog_dev";
    private final String code;
    private final UUID owner;
    private final boolean publicDemo;
    private final JdbcTemplate productionDemo;

    LocalCatalogLogin(String code, UUID owner) {
        this(code, owner, false);
    }

    private LocalCatalogLogin(String code, UUID owner, boolean publicDemo) {
        this(code, owner, publicDemo, null);
    }

    private LocalCatalogLogin(String code, UUID owner, boolean publicDemo, JdbcTemplate productionDemo) {
        this.code = code;
        this.owner = owner;
        this.publicDemo = publicDemo;
        this.productionDemo = productionDemo;
    }

    static LocalCatalogLogin disabled() {
        return new LocalCatalogLogin(null, ID);
    }

    static LocalCatalogLogin configure(Environment env, JdbcTemplate jdbc, OtpCrypto crypto) {
        boolean internal = env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED", Boolean.class, false);
        boolean demo = env.getProperty("OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED", Boolean.class, false);
        if (demo && env.acceptsProfiles(Profiles.of("production", "prod"))) {
            var database = env.getProperty("OVERLOAD_PUBLIC_DEMO_DATABASE", "");
            if (internal || env.acceptsProfiles(Profiles.of("local", "common-review", "integration")) || !crypto.ready()
                    || database.isBlank() || DATABASE.equals(database)
                    || env.getProperty("AUTH_TRUSTED_PROXY_IPS", "").isBlank()
                    || !database.equals(jdbc.queryForObject("SELECT current_database()", String.class))) {
                throw new IllegalStateException("Public demo requires its declared production database, trusted proxy, and OTP rate-limit key");
            }
            return new LocalCatalogLogin(null, ID, true, jdbc);
        }
        if ((!internal && !demo) || !Arrays.equals(env.getActiveProfiles(), new String[]{"local"})
                || !"127.0.0.1".equals(env.getProperty("server.address"))
                || !".env.catalog-dev".equals(env.getProperty("OVERLOAD_LOCAL_ENV_FILE"))
                || !env.getProperty("spring.datasource.url", "").matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/" + DATABASE)) {
            return disabled();
        }
        if (!env.getProperty("AUTH_TRUSTED_PROXY_IPS", "").isBlank()) {
            throw new IllegalStateException("Local catalog login requires direct local address handling");
        }
        var code = internal ? env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE", "") : null;
        if (internal && (!code.matches("[0-9]{6}") || !crypto.ready())) {
            throw new IllegalStateException("Local catalog OTP requires a six-digit code and a valid OTP HMAC key");
        }
        if (!DATABASE.equals(jdbc.queryForObject("select current_database()", String.class))) {
            throw new IllegalStateException("Local catalog login requires the dedicated catalog database");
        }
        return new LocalCatalogLogin(code, ID, demo);
    }

    boolean supportsPublicDemo(String remoteIp, boolean fromTrustedProxy) {
        return publicDemo && (productionDemo == null ? "127.0.0.1".equals(remoteIp) : fromTrustedProxy && demoReady());
    }

    public boolean demoReady() {
        if (productionDemo == null) return publicDemo;
        try {
            return Boolean.TRUE.equals(productionDemo.queryForObject("""
                    SELECT recovery_service_open(true) AND EXISTS (
                        SELECT 1 FROM public_demo_baseline b JOIN users u ON u.id=b.user_id
                        WHERE u.id=? AND b.seeded_generation=u.data_generation AND NOT u.recovery_auth_locked
                          AND b.baseline_date=(statement_timestamp() AT TIME ZONE 'Asia/Seoul')::date)
                    """, Boolean.class, PublicDemoAccount.ID));
        } catch (DataAccessException unavailable) {
            return false;
        }
    }

    String codeFor(String email, String remoteIp) {
        return EMAIL.equals(email) && "127.0.0.1".equals(remoteIp) ? code : null;
    }

    UUID owner() { return owner; }

    public boolean allowsProof(UUID user, String email) {
        return code != null && owner.equals(user) && EMAIL.equals(email);
    }

    public boolean allowsProof(UUID user, String lookup, EmailProtection protection) {
        return code != null && owner.equals(user) && protection.lookup(EMAIL).equals(lookup);
    }

    String codeFor(UUID user, String lookup, String remoteIp, EmailProtection protection) {
        return allowsProof(user, lookup, protection) ? codeFor(EMAIL, remoteIp) : null;
    }
}
