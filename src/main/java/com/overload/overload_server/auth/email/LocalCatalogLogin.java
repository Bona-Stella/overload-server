package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.UUID;

public final class LocalCatalogLogin {
    private static final String EMAIL = "developer@overload.test";
    private static final String DATABASE = "overload_catalog_dev";
    private static final UUID OWNER = UUID.fromString("3c395d21-a451-47af-88fe-6951aaa4c5d7");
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
        return new LocalCatalogLogin(null, OWNER);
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
        var code = internal ? env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE", "") : null;
        var demoCode = demo ? env.getProperty("OVERLOAD_PUBLIC_DEMO_LOGIN_CODE", "") : null;
        if ((internal && !code.matches("[0-9]{6}")) || (demo && (!demoCode.matches("[0-9]{6}")
                || demoCode.equals(env.getProperty("OVERLOAD_LOCAL_CATALOG_LOGIN_CODE")))) || !crypto.ready()) {
            throw new IllegalStateException("Local catalog login requires a six-digit code and a valid OTP HMAC key");
        }
        if (!DATABASE.equals(jdbc.queryForObject("select current_database()", String.class))) {
            throw new IllegalStateException("Local catalog login requires the dedicated catalog database");
        }
        return new LocalCatalogLogin(code, OWNER, demoCode);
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

    String codeFor(UUID user, String email, String remoteIp) {
        return allowsProof(user, email) ? codeFor(email, remoteIp) : null;
    }
}
