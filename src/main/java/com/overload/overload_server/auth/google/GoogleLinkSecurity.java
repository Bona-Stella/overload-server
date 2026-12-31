package com.overload.overload_server.auth.google;

import com.overload.overload_server.auth.identity.IdentityChangeFailure;
import com.overload.overload_server.observability.OperationalLog;
import com.overload.overload_server.security.ReauthenticationSessionRepository;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.security.SessionReauthentication;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.event.Level;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;

/** Links Google to the signed-in account. It never signs in, provisions or replaces the current session. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "GOOGLE_OIDC_ENABLED", havingValue = "true")
final class GoogleLinkSecurity {
	static final String START = "/oauth2/link/google";
	static final String CALLBACK = "/login/oauth2/code/google-link";
	static final String SNAPSHOT = GoogleLinkSecurity.class.getName() + ".snapshot";
	private static final String ORIGINAL_CONTEXT = GoogleLinkSecurity.class.getName() + ".context";
	private static final String REGISTRATION = "google-link";
	private static final JsonMapper JSON = new JsonMapper();
	private final ClientRegistrationRepository clients;
	private final GoogleLinkRequests pending;
	private final SessionReauthentication sessions;
	private final GoogleFrontendReturn frontend;

	GoogleLinkSecurity(ClientRegistrationRepository clients, GoogleLinkRequests pending, SessionReauthentication sessions,
			GoogleFrontendReturn frontend) {
		this.clients = clients;
		this.pending = pending;
		this.sessions = sessions;
		this.frontend = frontend;
	}

	void configure(HttpSecurity http, OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokens, OidcUserService users) {
		ClientRegistrationRepository linkClients = id -> {
			var login = clients.findByRegistrationId("google");
			return !REGISTRATION.equals(id) || login == null ? null : ClientRegistration.withClientRegistration(login)
					.registrationId(REGISTRATION).redirectUri(login.getRedirectUri().substring(0,
							login.getRedirectUri().lastIndexOf(GoogleOidcSecurity.CALLBACK)) + CALLBACK).build();
		};
		var delegate = new DefaultOAuth2AuthorizationRequestResolver(linkClients, "/oauth2/link");
		delegate.setAuthorizationRequestCustomizer(builder -> {
			OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
			builder.additionalParameters(parameters -> parameters.put("prompt", "select_account"));
		});
		var resolver = new OAuth2AuthorizationRequestResolver() {
			@Override public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
				return exact(request, "POST", START) ? delegate.resolve(request, REGISTRATION) : null;
			}
			@Override public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String id) { return resolve(request); }
		};
		var redirect = new LinkRedirectFilter(resolver);
		redirect.setAuthorizationRequestRepository(pending);
		// Never send an external redirect in the response to a form submission.
		redirect.setAuthorizationRedirectStrategy((request, response, url) -> {
			response.setContentType("application/json");
			response.getWriter().write(JSON.writeValueAsString(Map.of("authorizationUrl", url)));
		});
		redirect.setRequestCache(new NullRequestCache());
		redirect.setAuthenticationFailureHandler(this::fail);
		var provider = new OidcAuthorizationCodeAuthenticationProvider(grant -> {
			try { return tokens.getTokenResponse(grant); }
			catch (RuntimeException failure) {
				OperationalLog.failure("auth-oidc", "auth.oidc.exchange_failed", "TOKEN_EXCHANGE", failure, Level.WARN);
				throw new OAuth2AuthorizationException(new OAuth2Error("google_exchange_failed"));
			}
		}, users);
		provider.setJwtDecoderFactory(new OidcIdTokenDecoderFactory());
		var callback = new LinkCallbackFilter(linkClients);
		callback.setAuthenticationManager(new ProviderManager(provider));
		callback.setAuthorizationRequestRepository(pending);
		callback.setSecurityContextRepository(new NullSecurityContextRepository());
		callback.setSessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy());
		callback.setAllowSessionCreation(false);
		callback.setRequiresAuthenticationRequestMatcher(request -> exact(request, "GET", CALLBACK));
		callback.setAuthenticationSuccessHandler((request, response, authentication) -> {
			try {
				restore(request);
				if (!(authentication instanceof OAuth2AuthenticationToken token) || !REGISTRATION.equals(token.getAuthorizedClientRegistrationId())
						|| !(token.getPrincipal() instanceof OidcUser user)) { throw new SessionReauthentication.SessionChanged(); }
				pending.verified(request, user);
				redirect(request, response, frontend.linkSuccess());
			} catch (RuntimeException failure) { fail(request, response, failure); }
		});
		callback.setAuthenticationFailureHandler(this::fail);
		http.addFilterBefore(redirect, OAuth2AuthorizationRequestRedirectFilter.class);
		http.addFilterBefore(new Boundary(), LinkRedirectFilter.class);
		http.addFilterBefore(callback, OAuth2LoginAuthenticationFilter.class);
	}

	// The login chain also contains the superclass filter, so this one needs its own once-per-request marker.
	private static final class LinkRedirectFilter extends OAuth2AuthorizationRequestRedirectFilter {
		LinkRedirectFilter(OAuth2AuthorizationRequestResolver resolver) { super(resolver); }
		@Override protected String getAlreadyFilteredAttributeName() { return LinkRedirectFilter.class.getName() + ".FILTERED"; }
	}

	private static final class LinkCallbackFilter extends OAuth2LoginAuthenticationFilter {
		LinkCallbackFilter(ClientRegistrationRepository clients) { super(clients, new DiscardingAuthorizedClients(), CALLBACK); }
	}

	private final class Boundary extends OncePerRequestFilter {
		@Override protected boolean shouldNotFilter(HttpServletRequest request) {
			return !exact(request, "POST", START) && !exact(request, "GET", CALLBACK);
		}
		@Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer");
			var original = SecurityContextHolder.getContext().getAuthentication();
			if (original == null || !original.isAuthenticated() || !(original.getPrincipal() instanceof SessionPrincipal principal)) {
				error(response, 401, "AUTHENTICATION_REQUIRED"); return;
			}
			request.setAttribute(ORIGINAL_CONTEXT, new SecurityContextImpl(original));
			try {
				var snapshot = sessions.capture(request, principal.userId()); request.setAttribute(SNAPSHOT, snapshot);
				if (exact(request, "POST", START)) {
					if (hasUnexpectedInput(request)) { error(response, 400, "INVALID_REQUEST"); return; }
					pending.begin(request, snapshot);
				}
				chain.doFilter(request, response);
			} catch (RuntimeException failure) { fail(request, response, failure); }
		}
	}

	private static boolean hasUnexpectedInput(HttpServletRequest request) {
		return request.getParameterMap().keySet().stream().anyMatch(name -> !name.equals("_csrf"))
				|| request.getContentLengthLong() > 0 && (request.getContentType() == null
						|| !request.getContentType().startsWith("application/x-www-form-urlencoded"));
	}

	private static boolean exact(HttpServletRequest request, String method, String path) {
		return method.equals(request.getMethod()) && (request.getContextPath() + path).equals(request.getRequestURI());
	}

	private static void restore(HttpServletRequest request) {
		if (request.getAttribute(ORIGINAL_CONTEXT) instanceof SecurityContext original) { SecurityContextHolder.setContext(original); }
		else { SecurityContextHolder.clearContext(); }
	}

	private void fail(HttpServletRequest request, HttpServletResponse response, RuntimeException failure) throws IOException {
		GoogleOidcSecurity.recordCallbackFailure(failure);
		restore(request);
		if (exact(request, "POST", START)) {
			if (failure instanceof IdentityChangeFailure change) { error(response, change.status, change.code); }
			else if (failure instanceof ReauthenticationSessionRepository.EmailProofRequired) { error(response, 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED"); }
			else { error(response, 409, "GOOGLE_LINK_FAILED"); }
			return;
		}
		// A configured browser return carries no reason or identity data. Without it the callback answers with JSON.
		if (!frontend.linkConfigured()) {
			if (failure instanceof IdentityChangeFailure change) { error(response, change.status, change.code); return; }
			if (failure instanceof ReauthenticationSessionRepository.EmailProofRequired) { error(response, 403, "EMAIL_OWNERSHIP_PROOF_REQUIRED"); return; }
			if (failure instanceof SessionReauthentication.SessionChanged) { error(response, 401, "AUTHENTICATION_REQUIRED"); return; }
			if (failure instanceof DataAccessException) { error(response, 503, "IDENTITY_CHANGE_UNAVAILABLE"); return; }
		}
		redirect(request, response, frontend.linkFailure());
	}

	private static void redirect(HttpServletRequest request, HttpServletResponse response, String path) {
		response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer");
		response.setStatus(302); response.setHeader("Location", path.startsWith("/") ? request.getContextPath() + path : path);
	}

	private static void error(HttpServletResponse response, int status, String code) throws IOException {
		response.setStatus(status); response.setContentType("application/json"); response.getWriter().write("{\"code\":\"" + code + "\"}");
	}
}
