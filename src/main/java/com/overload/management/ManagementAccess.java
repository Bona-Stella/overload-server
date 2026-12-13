package com.overload.management;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.web.ManagementContextConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.ManagementContextType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@ManagementContextConfiguration(ManagementContextType.CHILD)
public class ManagementAccess {
    private static final String AUTHORIZED = ManagementAccess.class.getName() + ".authorized";
    private static final String KEY_HEADER = "X-Overload-Management-Key";

    public static boolean authorized(HttpServletRequest request) {
        return Boolean.TRUE.equals(request.getAttribute(AUTHORIZED));
    }

    @Bean
    FilterRegistrationBean<Filter> managementKeyFilter(
            @Value("${overload.observability.management-key:}") String key) {
        boolean configured = key.matches("[0-9a-f]{64}");
        byte[] expected = key.getBytes(StandardCharsets.UTF_8);
        var registration = new FilterRegistrationBean<Filter>((incoming, outgoing, chain) -> {
            var request = (HttpServletRequest) incoming;
            var response = (HttpServletResponse) outgoing;
            response.setHeader("Cache-Control", "no-store");
            String supplied = request.getHeader(KEY_HEADER);
            if (!configured || !loopback(request.getLocalAddr()) || !loopback(request.getRemoteAddr())
                    || supplied == null || supplied.length() != expected.length
                    || !MessageDigest.isEqual(expected, supplied.getBytes(StandardCharsets.UTF_8))
                    || request.getHeader("Origin") != null || request.getHeader("Cookie") != null
                    || request.getHeader("Authorization") != null
                    || !exposed(request.getRequestURI(), request.getQueryString())) {
                response.setStatus(404);
                return;
            }
            if (!"GET".equals(request.getMethod())) {
                response.setHeader("Allow", "GET");
                response.setStatus(405);
                return;
            }
            request.setAttribute(AUTHORIZED, Boolean.TRUE);
            chain.doFilter(request, response);
        });
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    private static boolean exposed(String path, String query) {
        return switch (path) {
            case "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness" -> query == null;
            case "/actuator/metrics" -> true;
            default -> path.matches("/actuator/metrics/[a-zA-Z0-9_.-]{1,120}");
        };
    }

    private static boolean loopback(String address) {
        try {
            return InetAddress.ofLiteral(address).isLoopbackAddress();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
