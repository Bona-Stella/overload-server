package com.overload.overload_server.security;

import com.overload.overload_server.account.PublicDemoAccount;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

final class PublicDemoRestrictions extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal
                && PublicDemoAccount.is(principal.userId()) && denied(request.getServletPath(), request.getMethod())) {
            SecurityConfiguration.writeError(response, 403, "ACCESS_DENIED");
            return;
        }
        chain.doFilter(request, response);
    }

    static boolean denied(String path, String method) {
        return path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/")
                || path.startsWith("/api/v1/auth/devices")
                || path.startsWith("/api/v1/auth/identities/")
                || path.startsWith("/api/v1/auth/reauth/")
                || path.equals("/api/v1/account/workout-reset")
                || (method.equals("DELETE") && path.startsWith("/api/v1/"))
                || (path.startsWith("/api/v1/standard-exercises/") && path.endsWith("/demo-video"))
                || (path.startsWith("/api/v1/workout-sessions/") && (path.endsWith("/takeover") || path.endsWith("/abandon")));
    }
}
