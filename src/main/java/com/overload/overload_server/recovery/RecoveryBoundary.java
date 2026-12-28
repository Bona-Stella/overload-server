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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.sql.Connection;
import java.util.Map;

@Order(Ordered.HIGHEST_PRECEDENCE + 20)
final class RecoveryBoundary extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RecoveryBoundary.class);
    private static final String FIRST = """
            SELECT recovery_service_open(?) AS allowed, restored, token IS NOT NULL AS enrolled FROM recovery_binding
            """;
    // Without a named connection dblink signs in to the control database again for every request, so each pooled
    // connection keeps one open for this question. Recording and settling events still use their own connection.
    // A lost connection must not raise an error here: the pool would also throw away the application connection.
    private static final String REPEATED = """
            SELECT restored, CASE WHEN 'overload_recovery_gate' = ANY (recovery_link.dblink_get_connections())
                THEN (SELECT permitted FROM recovery_link.dblink('overload_recovery_gate',
                    format('SELECT recovery_guard.permits(%L::uuid)', token), false) AS gate(permitted boolean)) END AS allowed
            FROM recovery_binding
            """;
    private static final String CONNECT = "SELECT recovery_link.dblink_connect('overload_recovery_gate', 'overload_recovery_control')";
    private static final String DISCONNECT = """
            SELECT recovery_link.dblink_disconnect('overload_recovery_gate')
            WHERE 'overload_recovery_gate' = ANY (recovery_link.dblink_get_connections())
            """;
    private final JdbcTemplate jdbc;
    private final boolean required;
    private volatile boolean enrolled;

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
            var state = jdbc.execute(this::state);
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

    /** Asks the control database on every request, so a closed or replaced copy stops at once. */
    private Map<String, Object> state(Connection connection) {
        var session = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        session.setQueryTimeout(5);
        if (!enrolled) {
            var state = session.queryForMap(FIRST, required);
            enrolled = Boolean.TRUE.equals(state.get("enrolled"));
            return state;
        }
        try {
            var state = session.queryForMap(REPEATED);
            if (state.get("allowed") != null) return state;
        } catch (DataAccessException lost) {
            log.debug("event=recovery.connection.lost");
        }
        // No kept connection yet, or a restarted control database left it dead. Open a new one and ask again.
        session.queryForList(DISCONNECT);
        session.queryForList(CONNECT);
        return session.queryForMap(REPEATED);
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
