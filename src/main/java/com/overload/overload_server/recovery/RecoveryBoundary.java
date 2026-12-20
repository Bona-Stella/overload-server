package com.overload.overload_server.recovery;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Order(Ordered.HIGHEST_PRECEDENCE + 20)
final class RecoveryBoundary extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RecoveryBoundary.class);
    private final JdbcTemplate jdbc;
    private final boolean required;

    RecoveryBoundary(JdbcTemplate jdbc, boolean required) {
        this.jdbc = jdbc;
        this.required = required;
    }

    @Scheduled(fixedDelayString = "${overload.recovery.settlement-delay-ms:5000}")
    void settle() {
        try {
            jdbc.queryForList("SELECT recovery_settle()");
        } catch (DataAccessException unavailable) {
            log.warn("event=recovery.settlement.failed");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !required && "GET".equals(request.getMethod()) && "/api/v1/health".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain next)
            throws IOException, ServletException {
        boolean allowed;
        boolean restored = false;
        try {
            var state = jdbc.queryForMap("SELECT recovery_service_open(?) AS allowed, restored FROM recovery_binding", required);
            allowed = Boolean.TRUE.equals(state.get("allowed"));
            restored = Boolean.TRUE.equals(state.get("restored"));
        } catch (DataAccessException unavailable) {
            allowed = false;
        }

        if (!allowed) {
            reject(response, 503, "RECOVERY_UNAVAILABLE");
            return;
        }
        String path = request.getServletPath();
        if (restored && ("GET".equals(request.getMethod()) && "/api/v1/routines".equals(path)
                || "/api/v1/workout-settings".equals(path))
                && !"1".equals(request.getHeader("X-Workout-Recovery"))) {
            reject(response, 426, "RECOVERY_CLIENT_UPDATE_REQUIRED");
            return;
        }
        next.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}


@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class RecoveryConfiguration {
    @Bean
    RecoveryBoundary recoveryBoundary(JdbcTemplate jdbc, @Value("${OVERLOAD_RECOVERY_REQUIRED:false}") boolean required,
                                      Environment environment) {
        return new RecoveryBoundary(jdbc, required || environment.acceptsProfiles(Profiles.of("prod", "production")));
    }
}
