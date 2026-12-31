package com.overload.overload_server.auth.email;

import static com.overload.overload_server.account.InternalTestAccount.EMAIL;
import static com.overload.overload_server.account.InternalTestAccount.ID;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.observability.OperationalLog;
import org.slf4j.event.Level;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class LocalCatalogLogin {
    /** UNKNOWN is a temporary failure to read the state, which must not end a login. */
    public enum DemoState { READY, CLOSED, UNKNOWN }

    private static final String DATABASE = "overload_catalog_dev";
    private final String code;
    private final UUID owner;
    private final boolean publicDemo;
    private final JdbcTemplate productionDemo;
    private final AtomicReference<String> reportedDemo = new AtomicReference<>("READY");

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

    public boolean demoReady() { return demoState() == DemoState.READY; }

    public DemoState demoState() {
        if (productionDemo == null) return publicDemo ? DemoState.READY : DemoState.CLOSED;
        String reason;
        try {
            reason = productionDemo.queryForObject("""
                    SELECT CASE
                        WHEN recovery_service_open(true) IS NOT TRUE THEN 'RECOVERY_CLOSED'
                        WHEN b.user_id IS NULL THEN 'BASELINE_MISSING'
                        WHEN u.recovery_auth_locked THEN 'ACCOUNT_LOCKED'
                        WHEN b.seeded_generation<>u.data_generation THEN 'GENERATION_MISMATCH'
                        WHEN b.baseline_date<>(statement_timestamp() AT TIME ZONE 'Asia/Seoul')::date THEN 'BASELINE_OUTDATED'
                        ELSE 'READY' END
                    FROM (SELECT 1) one LEFT JOIN users u ON u.id=? LEFT JOIN public_demo_baseline b ON b.user_id=u.id
                    """, String.class, PublicDemoAccount.ID);
        } catch (DataAccessException unavailable) {
            reason = "STATE_UNREADABLE";
        }
        // Every DEMO request reads this state, so record only a change of reason.
        if (!reason.equals(reportedDemo.getAndSet(reason))) {
            OperationalLog.event("READY".equals(reason) ? Level.INFO : Level.WARN, "auth", "auth-demo",
                    "public_demo.availability", "READY".equals(reason) ? "OPEN" : "CLOSED")
                    .addKeyValue("reason", reason).log("Public demo availability changed");
        }
        return switch (reason) {
            case "READY" -> DemoState.READY;
            case "RECOVERY_CLOSED", "STATE_UNREADABLE" -> DemoState.UNKNOWN;
            default -> DemoState.CLOSED;
        };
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
