package com.overload.overload_server.security;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PublicDemoRestrictionsTests {
    private static final String ID = "00000000-0000-4000-8000-000000000001";

    /** Reads every mapped address of the application, so an address added later is judged here as well. */
    private static TreeSet<String> mapped(boolean writes) throws ClassNotFoundException {
        // Most controllers exist only in a web application, so their own conditions are left out here.
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader type) {
                return type.getAnnotationMetadata().isAnnotated(Controller.class.getName());
            }
        };
        var addresses = new TreeSet<String>();
        for (var candidate : scanner.findCandidateComponents("com.overload.overload_server")) {
            var type = Class.forName(candidate.getBeanClassName(), false, PublicDemoRestrictionsTests.class.getClassLoader());
            var root = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            for (var handler : type.getDeclaredMethods()) {
                var mapping = AnnotatedElementUtils.findMergedAnnotation(handler, RequestMapping.class);
                if (mapping == null) continue;
                for (var method : mapping.method()) {
                    if (writes == (method == RequestMethod.GET || method == RequestMethod.HEAD)) continue;
                    for (var base : root == null || root.path().length == 0 ? new String[] {""} : root.path()) {
                        for (var path : mapping.path().length == 0 ? new String[] {""} : mapping.path()) {
                            addresses.add(method + " " + base + path);
                        }
                    }
                }
            }
        }
        return addresses;
    }

    private static TreeSet<String> allowed(boolean writes) throws ClassNotFoundException {
        var open = mapped(writes);
        open.removeIf(address -> {
            var parts = address.split(" ", 2);
            return parts[1].startsWith("/api/v1/admin") || PublicDemoRestrictions.denied(parts[1].replaceAll("\\{[^}]+}", ID), parts[0]);
        });
        return open;
    }

    @Test
    void onlyTheListedRequestsWithABodyStayOpen() throws ClassNotFoundException {
        assertThat(mapped(true)).hasSizeGreaterThan(60).contains("PUT /api/v1/routines/{id}", "POST /api/v1/workout-sessions");
        assertThat(allowed(true)).containsExactlyInAnyOrder(
                "POST /api/v1/deload-periods/preview",
                "POST /api/v1/deload-periods/{period}/method/preview",
                "POST /api/v1/routines/export",
                "POST /api/v1/workout-sessions/recent-cardio/lookup",
                "POST /api/v1/workout-sessions/recent-performance/lookup",
                "POST /api/v1/auth/email-otp/request",
                "POST /api/v1/auth/email-otp/verify",
                "POST /api/v1/auth/google/signup/cancel",
                "POST /api/v1/auth/google/signup/request",
                "POST /api/v1/auth/google/signup/verify",
                "POST /api/v1/auth/public-demo/login");
        // Logout is answered by the security chain and has no controller.
        assertThat(PublicDemoRestrictions.denied("/api/v1/auth/logout", "POST")).isFalse();
    }

    @Test
    void theSampleStaysReadableExceptLoginManagementAndGuides() throws ClassNotFoundException {
        assertThat(allowed(false)).contains("GET /api/v1/routines", "GET /api/v1/deload-analysis", "GET /api/v1/deload-periods/current",
                "GET /api/v1/workout-sessions/closed", "GET /api/v1/auth/session");
        var closed = mapped(false);
        closed.removeAll(allowed(false));
        closed.removeIf(address -> address.contains(" /api/v1/admin"));
        assertThat(closed).allMatch(address -> Stream.of("/oauth2/", "/login/oauth2/", "/api/v1/auth/devices", "/api/v1/auth/identities/",
                "/api/v1/auth/reauth/", "/api/v1/guide-states").anyMatch(prefix -> address.startsWith("GET " + prefix)));
        assertThat(PublicDemoRestrictions.denied("/api/v1/guide-states", "GET")).isTrue();
        assertThat(PublicDemoRestrictions.denied("/oauth2/authorization/google", "GET")).isTrue();
    }

    @Test
    void anUnknownMethodOrSimilarAddressIsClosed() {
        assertThat(PublicDemoRestrictions.denied("/api/v1/routines", "TRACE")).isTrue();
        assertThat(PublicDemoRestrictions.denied("/api/v1/routines/export/", "POST")).isTrue();
        assertThat(PublicDemoRestrictions.denied("/api/v1/deload-periods/unexpected/method/preview", "POST")).isTrue();
        assertThat(PublicDemoRestrictions.denied("/api/v1/deload-periods/" + ID + "/method", "PUT")).isTrue();
    }
}
