package com.overload.overload_server.auth.email;

import static com.overload.overload_server.account.InternalTestAccount.EMAIL;
import static com.overload.overload_server.account.InternalTestAccount.ID;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.UUID;

public final class LocalCatalogLogin {
    private static final String DATABASE = "overload_catalog_dev";
    private final String code;
    private final UUID owner;
    private final boolean publicDemo;

    LocalCatalogLogin(String code, UUID owner) {
        this(code, owner, false);
    }

    private LocalCatalogLogin(String code, UUID owner, boolean publicDemo) {
        this.code = code;
        this.owner = owner;
        this.publicDemo = publicDemo;
    }

    static LocalCatalogLogin disabled() {
        return new LocalCatalogLogin(null, ID);
    }

    static LocalCatalogLogin configure(Environment env, JdbcTemplate jdbc, OtpCrypto crypto) {
        boolean internal = env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED", Boolean.class, false);
        boolean demo = env.getProperty("OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED", Boolean.class, false);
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

    boolean supportsPublicDemo(String remoteIp) {
        return publicDemo && "127.0.0.1".equals(remoteIp);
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
