package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.PublicDemoAccount;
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
    private final String demoCode;

    LocalCatalogLogin(String code, UUID owner) {
        this(code, owner, null);
    }

    private LocalCatalogLogin(String code, UUID owner, String demoCode) {
        this.code = code;
        this.owner = owner;
        this.demoCode = demoCode;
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
            throw new IllegalStateException("Fixed OTP requires direct local address handling");
        }
        var code = internal ? env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE", "") : null;
        var demoCode = demo ? env.getProperty("OVERLOAD_PUBLIC_DEMO_LOGIN_CODE", "") : null;
        if ((internal && !code.matches("[0-9]{6}")) || (demo && (!demoCode.matches("[0-9]{6}")
                || demoCode.equals(env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE")))) || !crypto.ready()) {
            throw new IllegalStateException("Local catalog login requires a six-digit code and a valid OTP HMAC key");
        }
        if (!DATABASE.equals(jdbc.queryForObject("select current_database()", String.class))) {
            throw new IllegalStateException("Local catalog login requires the dedicated catalog database");
        }
        return new LocalCatalogLogin(code, ID, demoCode);
    }

    String codeFor(String email, String remoteIp) {
        if (PublicDemoAccount.EMAIL.equals(email)) {
            if (demoCode == null || !"127.0.0.1".equals(remoteIp)) throw new OtpFailure(503, "EMAIL_LOGIN_UNAVAILABLE");
            return demoCode;
        }
        return EMAIL.equals(email) && "127.0.0.1".equals(remoteIp) ? code : null;
    }

    UUID owner(String email) { return PublicDemoAccount.EMAIL.equals(email) ? PublicDemoAccount.ID : owner; }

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
