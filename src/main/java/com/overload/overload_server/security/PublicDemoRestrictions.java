package com.overload.overload_server.security;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.auth.email.LocalCatalogLogin.DemoState;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The shared demo account only reads its sample. Its trial workout lives in the visitor's browser and never reaches the server.
 * Every write is refused unless it is listed here, so a new write address starts closed.
 */
final class PublicDemoRestrictions extends OncePerRequestFilter {
    private final Supplier<DemoState> state;
    private final Consumer<HttpServletRequest> endLogin;
    private static final String UUID_SEGMENT = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern DELOAD_METHOD_PREVIEW = Pattern.compile("/api/v1/deload-periods/" + UUID_SEGMENT + "/method/preview");
    /** Requests that need a body but store nothing for the account, and the end of the login itself. */
    private static final Set<String> READING_POSTS = Set.of(
            "/api/v1/auth/logout",
            "/api/v1/health",
            "/api/v1/deload-periods/preview",
            "/api/v1/routines/export",
            "/api/v1/workout-sessions/recent-cardio/lookup",
            "/api/v1/workout-sessions/recent-performance/lookup");
    /** Sign-in addresses answer LOGOUT_REQUIRED by themselves while a login exists. */
    private static final Set<String> SIGN_IN_POSTS = Set.of(
            "/api/v1/auth/email-otp/request",
            "/api/v1/auth/email-otp/verify",
            "/api/v1/auth/google/signup/cancel",
            "/api/v1/auth/google/signup/request",
            "/api/v1/auth/google/signup/verify",
            "/api/v1/auth/public-demo/login");

    PublicDemoRestrictions(Supplier<DemoState> state, Consumer<HttpServletRequest> endLogin) {
        this.state = state;
        this.endLogin = endLogin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal
                && PublicDemoAccount.is(principal.userId())) {
            if (denied(request.getServletPath(), request.getMethod())) {
                SecurityConfiguration.writeError(response, 403, "ACCESS_DENIED");
                return;
            }
            if (!"/api/v1/auth/logout".equals(request.getServletPath())) {
                switch (state.get()) {
                    case READY -> { }
                    case UNKNOWN -> {
                        SecurityConfiguration.writeError(response, 503, "SERVICE_UNAVAILABLE");
                        return;
                    }
                    case CLOSED -> {
                        // A kept login would answer every request with the same refusal and block signing in again.
                        endLogin.accept(request);
                        SecurityConfiguration.writeError(response, 401, "PUBLIC_DEMO_UNAVAILABLE");
                        return;
                    }
                }
            }
        }
        chain.doFilter(request, response);
    }

    static boolean denied(String path, String method) {
        return switch (method) {
            case "GET", "HEAD" -> path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/")
                    || path.startsWith("/api/v1/auth/devices")
                    || path.startsWith("/api/v1/auth/identities/")
                    || path.startsWith("/api/v1/auth/reauth/")
                    || path.equals("/api/v1/guide-states");
            case "POST" -> !READING_POSTS.contains(path) && !SIGN_IN_POSTS.contains(path)
                    && !DELOAD_METHOD_PREVIEW.matcher(path).matches();
            default -> true;
        };
    }
}
