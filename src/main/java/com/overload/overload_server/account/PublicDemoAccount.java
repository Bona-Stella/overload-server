package com.overload.overload_server.account;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** The single shared account is identified by its reserved server-side identity. */
public final class PublicDemoAccount {
    public static final String EMAIL = "demo@overload.test";
    public static final UUID ID = UUID.fromString("19ba717d-5187-4386-bdaa-89945b66be68");
    public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    public static final Duration LOGIN_LIFETIME = Duration.ofHours(2);
    public static final Duration NORMAL_IDLE_TIMEOUT = Duration.ofHours(24);

    private PublicDemoAccount() { }

    public static boolean is(UUID owner) { return ID.equals(owner); }

    public static Instant expiresAt(Instant started, Instant activity) {
        var absolute = started.plus(LOGIN_LIFETIME);
        var idle = activity.plus(IDLE_TIMEOUT);
        return idle.isBefore(absolute) ? idle : absolute;
    }

    public static Duration idleTimeout(UUID owner) { return is(owner) ? IDLE_TIMEOUT : NORMAL_IDLE_TIMEOUT; }
}
