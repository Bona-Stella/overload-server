package com.overload.overload_server.security;

import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

@Component
@Profile("private-review")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class PrivateReviewAccess {
    static final String LOGIN_PATH = "/api/v1/auth/private-review/login";
    static final String EMAIL_ATTRIBUTE = PrivateReviewAccess.class.getName() + ".email";
    static final Map<String, UUID> OWNERS = Map.of(InternalTestAccount.EMAIL, InternalTestAccount.ID,
            PublicDemoAccount.EMAIL, PublicDemoAccount.ID);

    private final byte[] proxyKey;

    PrivateReviewAccess(Environment environment, JdbcTemplate jdbc) {
        var key = environment.getProperty("OVERLOAD_PRIVATE_REVIEW_PROXY_KEY", "");
        if (!Arrays.equals(environment.getActiveProfiles(), new String[]{"private-review"})
                || !key.matches("[a-fA-F0-9]{64}")
                || !"127.0.0.1".equals(environment.getProperty("server.address"))
                || environment.getProperty("EMAIL_LOGIN_ENABLED", Boolean.class, true)
                || environment.getProperty("GOOGLE_OIDC_ENABLED", Boolean.class, false)
                || !environment.getProperty("spring.datasource.url", "")
                    .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/overload_catalog_dev")
                || !"overload_catalog_dev".equals(jdbc.queryForObject("select current_database()", String.class))) {
            throw new IllegalStateException("Private review requires its own loopback service and catalog database");
        }
        proxyKey = key.getBytes(StandardCharsets.US_ASCII);
    }

    OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return "GET".equals(request.getMethod()) && "/api/v1/health".equals(request.getServletPath());
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                var email = request.getHeader("X-Overload-Review-Email");
                var key = request.getHeader("X-Overload-Review-Key");
                var owner = email == null ? null : OWNERS.get(email);
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (!"127.0.0.1".equals(request.getRemoteAddr()) || owner == null || key == null || key.length() != 64
                        || !MessageDigest.isEqual(proxyKey, key.getBytes(StandardCharsets.US_ASCII))
                        || (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal
                            && !owner.equals(principal.userId()))) {
                    SecurityConfiguration.writeError(response, 403, "ACCESS_DENIED");
                    return;
                }
                request.setAttribute(EMAIL_ATTRIBUTE, email);
                chain.doFilter(request, response);
            }
        };
    }
}

