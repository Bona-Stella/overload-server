package com.overload.overload_server.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;

import java.util.List;
import java.util.UUID;

/** Internal post-verification boundary. This service never verifies credentials or accepts request DTOs. */
class AuthenticationSessionService {

	private final SessionPolicy policy;
	private final SessionAuthenticationStrategy strategy;
	private final SecurityContextRepository contexts;

	public AuthenticationSessionService(SessionPolicy policy, SessionAuthenticationStrategy strategy,
			SecurityContextRepository contexts) {
		this.policy = policy;
		this.strategy = strategy;
		this.contexts = contexts;
	}

	void establishAfterVerification(HttpServletRequest request, HttpServletResponse response, UUID userId) {
		var now = policy.now();
		var lifetime = com.overload.overload_server.admin.AdminScope.isAdmin(request)
				? SessionPolicy.ADMIN_LIFETIME : SessionPolicy.lifetime(userId);
		var metadata = new SessionMetadata(userId, now, now.plus(lifetime), now);
		var authentication = UsernamePasswordAuthenticationToken.authenticated(new SessionPrincipal(userId), null,
				List.of(new SimpleGrantedAuthority("ROLE_USER")));
		request.getSession();
		strategy.onAuthentication(authentication, request, response);
		var session = request.getSession();
		session.setAttribute(SessionMetadata.ATTRIBUTE, metadata);
		session.setMaxInactiveInterval(Math.max(1, policy.remainingSeconds(metadata)));
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
	}

}
