package com.overload.overload_server.security;

import jakarta.servlet.http.HttpSession;
import com.overload.overload_server.account.PublicDemoAccount;
import java.util.UUID;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public class SessionPolicy {

	public static final Duration ABSOLUTE_LIFETIME = Duration.ofDays(90);
	public static final Duration RECENT_REAUTHENTICATION = Duration.ofMinutes(10);
	public static final Duration ADMIN_LIFETIME = Duration.ofHours(12);
	public static final Duration ADMIN_IDLE_TIMEOUT = Duration.ofMinutes(30);

	private final Clock clock;

	public SessionPolicy(Clock clock) {
		this.clock = clock;
	}

	public Instant now() {
		return clock.instant();
	}

	public Optional<SessionMetadata> activeMetadata(HttpSession session) {
		if (session == null || !(session.getAttribute(SessionMetadata.ATTRIBUTE) instanceof SessionMetadata metadata)) {
			return Optional.empty();
		}
		return isActive(metadata) ? Optional.of(metadata) : Optional.empty();
	}

	public boolean isActive(SessionMetadata metadata) {
		var now = now();
		if (metadata.userId() == null || metadata.loginStartedAt() == null || metadata.absoluteExpiresAt() == null
				|| metadata.reauthenticatedAt() == null
				|| metadata.loginStartedAt().isAfter(now)
				|| !permittedLifetime(metadata)
				|| !now.isBefore(metadata.absoluteExpiresAt())
				|| metadata.reauthenticatedAt().isBefore(metadata.loginStartedAt())
				|| metadata.reauthenticatedAt().isAfter(now)) {
			return false;
		}
		return true;
	}

	public boolean hasRecentReauthentication(HttpSession session) {
		return activeMetadata(session).map(metadata ->
				!metadata.reauthenticatedAt().isBefore(now().minus(RECENT_REAUTHENTICATION))).orElse(false);
	}

	public static Duration lifetime(UUID owner) {
		return PublicDemoAccount.is(owner) ? PublicDemoAccount.LOGIN_LIFETIME : ABSOLUTE_LIFETIME;
	}

	// The device membership records which scope a session belongs to and enforces the administrator limits.
	private static boolean permittedLifetime(SessionMetadata metadata) {
		var lifetime = Duration.between(metadata.loginStartedAt(), metadata.absoluteExpiresAt());
		return lifetime.equals(lifetime(metadata.userId()))
				|| !PublicDemoAccount.is(metadata.userId()) && lifetime.equals(ADMIN_LIFETIME);
	}

	public int remainingSeconds(SessionMetadata metadata) {
		return (int) Math.max(0, Duration.between(now(), metadata.absoluteExpiresAt()).getSeconds());
	}

}
