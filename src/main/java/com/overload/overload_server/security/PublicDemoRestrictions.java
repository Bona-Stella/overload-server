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
import java.util.regex.Pattern;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class PublicDemoRestrictions extends OncePerRequestFilter {
    private final Supplier<DemoState> state;
    private final Consumer<HttpServletRequest> endLogin;
    private static final String UUID_SEGMENT = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern DELOAD_ROUTINE = Pattern.compile("/api/v1/deload-periods/" + UUID_SEGMENT + "/routines(?:/" + UUID_SEGMENT + ")?");
    private static final Pattern WORKOUT_CANCEL = Pattern.compile("/api/v1/workout-sessions/" + UUID_SEGMENT + "/abandon");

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
        return path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/")
                || path.startsWith("/api/v1/auth/devices")
                || path.startsWith("/api/v1/auth/identities/")
                || path.startsWith("/api/v1/auth/reauth/")
                || path.equals("/api/v1/guide-states")
                || path.equals("/api/v1/account/workout-reset")
                || (method.equals("DELETE") && path.startsWith("/api/v1/") && !DELOAD_ROUTINE.matcher(path).matches())
                || (path.startsWith("/api/v1/workout-sessions/")
                    && (path.endsWith("/takeover") || path.endsWith("/abandon")
                        && !(method.equals("POST") && WORKOUT_CANCEL.matcher(path).matches())));
    }
}
