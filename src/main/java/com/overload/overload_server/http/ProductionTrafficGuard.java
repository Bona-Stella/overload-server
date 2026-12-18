package com.overload.overload_server.http;

import com.overload.overload_server.auth.email.OtpClientAddress;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLongArray;

@Component
@Profile({"production", "prod"})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
final class ProductionTrafficGuard extends OncePerRequestFilter {
    private static final long MAX_BODY_BYTES = 6_000_000;
    private static final long WINDOW_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int MAX_REQUESTS = 180;
    private static final int MAX_AUTH_REQUESTS = 40;
    private static final int BUCKETS = 16_384;
    private final OtpClientAddress addresses;
    private final Semaphore inflight = new Semaphore(48);
    private final AtomicLongArray general = new AtomicLongArray(BUCKETS);
    private final AtomicLongArray authentication = new AtomicLongArray(BUCKETS);
    private final long start = System.nanoTime();

    ProductionTrafficGuard(OtpClientAddress addresses) { this.addresses = addresses; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!addresses.fromTrustedProxy(request)) { reject(response, 403, "ACCESS_DENIED"); return; }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) { reject(response, 413, "REQUEST_TOO_LARGE"); return; }
        var client = addresses.resolve(request);
        var path = request.getServletPath();
        boolean auth = path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/admin/auth/") || path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/");
        if (!take(general, client, MAX_REQUESTS) || auth && !take(authentication, client, MAX_AUTH_REQUESTS) || !inflight.tryAcquire()) {
            response.setHeader("Retry-After", "10");
            reject(response, 429, "REQUEST_LIMIT");
            return;
        }
        try { chain.doFilter(request, response); }
        finally { inflight.release(); }
    }

    private boolean take(AtomicLongArray buckets, String client, int limit) {
        int slot = Math.floorMod(client.hashCode(), buckets.length());
        long window = (System.nanoTime() - start) / WINDOW_NANOS;
        while (true) {
            long previous = buckets.get(slot);
            long recorded = previous >>> 16;
            long count = recorded == window ? previous & 0xffff : 0;
            if (count >= limit) return false;
            if (buckets.compareAndSet(slot, previous, (window << 16) | (count + 1))) return true;
        }
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
