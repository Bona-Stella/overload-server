package com.overload.overload_server.security;

import jakarta.servlet.FilterChain;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.admin.AdminScope;
import com.overload.overload_server.workoutsession.WorkoutSessionService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

final class SessionExpiryFilter extends OncePerRequestFilter {

	private final SessionPolicy policy;

	private final AuthDeviceSessions devices;
	private final WorkoutSessionService workouts;

	SessionExpiryFilter(SessionPolicy policy, AuthDeviceSessions devices, WorkoutSessionService workouts) {
		this.policy = policy;
		this.devices = devices;
		this.workouts = workouts;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated()
				&& !(authentication instanceof AnonymousAuthenticationToken)) {
			var session = request.getSession(false);
			var metadata = policy.activeMetadata(session);
			var access = authentication.getPrincipal() instanceof SessionPrincipal principal && metadata.isPresent()
					&& metadata.get().userId().equals(principal.userId())
					? devices.access(session.getId(), principal.userId(), AdminScope.isAdmin(request)) : AuthDeviceSessions.Access.DENIED;
			if (access == AuthDeviceSessions.Access.DENIED) {
				endLogin(request);
			} else if (access == AuthDeviceSessions.Access.OTHER_SCOPE) {
                SecurityContextHolder.clearContext();
                SecurityConfiguration.writeError(response,401,"AUTHENTICATION_REQUIRED");
                return;
            } else {
				// Store cleanup TTL is bounded by the original deadline, never a new 90-day idle window.
				int remaining = Math.max(1, policy.remainingSeconds(metadata.get()));
				if (Math.abs(session.getMaxInactiveInterval() - remaining) >= SessionStoreConfiguration.STORED_WITHIN_SECONDS) {
					session.setMaxInactiveInterval(remaining);
				}
			}
		}
		chain.doFilter(request, response);
	}

	void endLogin(HttpServletRequest request) {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		var session = request.getSession(false);
		if (session != null) {
			if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal demo
					&& PublicDemoAccount.is(demo.userId())) {
				workouts.expireDemoDevice(devices.currentDevice(demo.userId(), session.getId()));
			}
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
	}

}
