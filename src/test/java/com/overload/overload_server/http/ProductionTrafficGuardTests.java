package com.overload.overload_server.http;

import com.overload.overload_server.auth.email.OtpClientAddress;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionTrafficGuardTests {
    private static final String CADDY = "192.0.2.10";
    private static final String CLIENT_IP = "X-Overload-Client-IP";
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(OtpClientAddress.class)
            .withPropertyValues("AUTH_TRUSTED_PROXY_IPS=" + CADDY);

    @Test
    void rejectsUntrustedPeersAndTrustedPeersWithoutOneValidClientAddress() {
        context.run(application -> {
            var guard = new ProductionTrafficGuard(application.getBean(OtpClientAddress.class));
            assertRejected(guard, request("192.0.2.11", "198.51.100.10"));
            assertRejected(guard, request(CADDY, null));
            assertRejected(guard, request(CADDY, "198.51.100.10, 198.51.100.20"));
            var duplicate = request(CADDY, "198.51.100.10");
            duplicate.addHeader(CLIENT_IP, "198.51.100.20");
            assertRejected(guard, duplicate);
        });
    }

    @Test
    void consumesTheVerifiedAddressBudgetDespiteChangesToOtherForwardingHeaders() {
        context.run(application -> {
            var guard = new ProductionTrafficGuard(application.getBean(OtpClientAddress.class));
            for (int i = 0; i < 40; i++) {
                var request = request(CADDY, "198.51.100.10");
                request.addHeader("X-Forwarded-For", "203.0.113." + (i + 1));
                assertThat(send(guard, request).getStatus()).isEqualTo(204);
            }
            var limited = send(guard, request(CADDY, "198.51.100.10"));
            assertThat(limited.getStatus()).isEqualTo(429);
            assertThat(limited.getHeader("Retry-After")).isEqualTo("10");
            assertThat(limited.getContentAsString()).contains("REQUEST_LIMIT");
            assertThat(send(guard, request(CADDY, "2001:db8::20")).getStatus()).isEqualTo(204);
        });
    }

    private static MockHttpServletRequest request(String peer, String client) {
        var request = new MockHttpServletRequest("GET", "/api/v1/auth/session");
        request.setServletPath("/api/v1/auth/session");
        request.setRemoteAddr(peer);
        if (client != null) request.addHeader(CLIENT_IP, client);
        request.addHeader("CF-Connecting-IP", "203.0.113.1");
        request.addHeader("Forwarded", "for=203.0.113.2;proto=https");
        return request;
    }

    private static MockHttpServletResponse send(ProductionTrafficGuard guard, MockHttpServletRequest request)
            throws Exception {
        var response = new MockHttpServletResponse();
        guard.doFilter(request, response, (incoming, outgoing) -> response.setStatus(204));
        return response;
    }

    private static void assertRejected(ProductionTrafficGuard guard, MockHttpServletRequest request) throws Exception {
        var response = send(guard, request);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsString()).contains("ACCESS_DENIED");
    }
}
