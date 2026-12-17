package com.overload.overload_server.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.event.Level;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;

final class ClientDiagnostics {
    static final String PATH = "/api/v1/diagnostics/client";
    static final int MAX_BYTES = 8192;
    static final int MAX_BATCH = 8;
    private static final int REQUESTS_PER_MINUTE = 24;
    private static final int MAX_IDS = 4096;
    private static final long TTL_SECONDS = 86_400;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> FIELDS = Set.of("schemaVersion", "diagnosticId", "occurredAt", "buildVersion", "releaseId",
            "execution", "event", "component", "errorCode", "status", "requestId", "proxyRequestId", "exceptionType", "durationMs");
    private static final Set<String> COMPONENTS = Set.of("app", "auth", "workout", "routines", "catalog", "statistics", "deload", "settings", "pwa");
    private static final Set<String> EXCEPTIONS = Set.of("TypeError", "SyntaxError", "ReferenceError", "RangeError", "AbortError",
            "TimeoutError", "QuotaExceededError", "SecurityError", "NotAllowedError", "NotSupportedError", "VersionError", "NotFoundError",
            "InvalidStateError", "UnknownError", "DataError", "ConstraintError", "NetworkError", "Other");
    private static final Map<String, Set<String>> EVENTS = Map.ofEntries(
            Map.entry("client.boot.failed", Set.of("STARTUP", "ASSET")),
            Map.entry("client.render.failed", Set.of("RENDER")),
            Map.entry("client.javascript.failed", Set.of("UNCAUGHT", "REJECTION")),
            Map.entry("client.http.failed", Set.of("HTTP", "NETWORK", "TIMEOUT", "BODY", "MIME")),
            Map.entry("client.response.invalid", Set.of("DTO")),
            Map.entry("client.storage.failed", Set.of("OPEN", "UPGRADE", "BLOCKED", "READ", "WRITE", "TRANSACTION", "QUOTA", "RESTORE")),
            Map.entry("workout.sync.failed", Set.of("LOCAL", "SEND", "ACK_UNKNOWN", "READBACK", "EDITOR_CHANGED", "GENERATION_CHANGED", "AUTO_CLOSED")),
            Map.entry("workout.sync.recovered", Set.of("READBACK", "REPLAY", "ACK", "AUTO_CLOSED")),
            Map.entry("pwa.update.failed", Set.of("POLICY", "RELEASE", "REGISTRATION", "INSTALL", "DOWNLOAD", "ASSET", "HASH", "CACHE", "ACTIVATION", "MESSAGE", "VERIFICATION")),
            Map.entry("pwa.update.deferred", Set.of("OTHER_WINDOWS", "UNSAVED", "WORKOUT", "UNKNOWN")),
            Map.entry("pwa.update.recovered", Set.of("VERIFICATION")));

    private final boolean enabled;
    private final Set<String> origins;
    private final Clock clock;
    private final Counter accepted;
    private final Counter duplicate;
    private final Counter rejected;
    private final Counter rateLimited;
    private final Counter failed;
    private final LinkedHashMap<String, Instant> ids = new LinkedHashMap<>();
    private final Semaphore active = new Semaphore(4);
    private double tokens = REQUESTS_PER_MINUTE;
    private long lastPermit = System.nanoTime();

    ClientDiagnostics(boolean enabled, Set<String> origins, Clock clock, MeterRegistry registry) {
        this.enabled = enabled;
        this.origins = origins;
        this.clock = clock;
        accepted = registry.counter("overload.client.diagnostic.events", "outcome", "accepted");
        duplicate = registry.counter("overload.client.diagnostic.events", "outcome", "duplicate");
        rejected = registry.counter("overload.client.diagnostic.requests", "outcome", "rejected");
        rateLimited = registry.counter("overload.client.diagnostic.requests", "outcome", "rate_limited");
        failed = registry.counter("overload.client.diagnostic.requests", "outcome", "failed");
    }

    void receive(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "no-store");
        if (!enabled) { reject(response, 404); return; }
        if (!request.getMethod().equals("POST")) {
            response.setHeader("Allow", "POST"); reject(response, 405); return;
        }
        String origin = request.getHeader("Origin"), site = request.getHeader("Sec-Fetch-Site");
        if (origin == null || !origins.contains(origin) || site != null && !site.equals("same-origin")
                || request.getHeader("Cookie") != null || request.getHeader("Authorization") != null
                || request.getQueryString() != null) { reject(response, 403); return; }
        String type = request.getContentType();
        if (type == null || !type.toLowerCase(Locale.ROOT).matches("application/json(?:;\\s*charset=utf-8)?")
                || request.getHeader("Content-Encoding") != null) { reject(response, 415); return; }
        if (request.getContentLengthLong() > MAX_BYTES) { reject(response, 413); return; }
        if (!permit() || !active.tryAcquire()) {
            response.setHeader("Retry-After", "3");
            rateLimited.increment();
            reject(response, 429); return;
        }
        try { payload(request, response); }
        catch (IOException | RuntimeException failure) {
            failed.increment();
            throw failure;
        }
        finally { active.release(); }
    }

    private void payload(HttpServletRequest request, HttpServletResponse response) throws IOException {
        byte[] raw = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (raw.length > MAX_BYTES) { reject(response, 413); return; }
        JsonNode root;
        try { root = JSON.readTree(raw); }
        catch (JacksonException invalid) { reject(response, 400); return; }
        if (root == null || !root.isObject() || root.size() != 1 || !root.path("events").isArray()
                || root.path("events").isEmpty() || root.path("events").size() > MAX_BATCH) {
            reject(response, 400); return;
        }
        Instant now = clock.instant();
        for (JsonNode event : root.path("events")) {
            if (!valid(event, now)) { reject(response, 400); return; }
        }
        for (JsonNode event : root.path("events")) {
            if (remember(text(event, "diagnosticId"), now)) {
                emit(event);
                accepted.increment();
            } else duplicate.increment();
        }
        response.setStatus(204);
    }

    private void reject(HttpServletResponse response, int status) {
        rejected.increment();
        response.setStatus(status);
    }

    private synchronized boolean permit() {
        long now = System.nanoTime();
        tokens = Math.min(REQUESTS_PER_MINUTE, tokens + (now - lastPermit) * (REQUESTS_PER_MINUTE / 60_000_000_000.0));
        lastPermit = now;
        if (tokens < 1) return false;
        tokens--;
        return true;
    }

    private synchronized boolean remember(String id, Instant now) {
        while (!ids.isEmpty() && (ids.firstEntry().getValue().isBefore(now.minusSeconds(TTL_SECONDS)) || ids.size() > MAX_IDS)) {
            ids.pollFirstEntry();
        }
        if (ids.containsKey(id)) return false;
        if (ids.size() == MAX_IDS) ids.pollFirstEntry();
        ids.put(id, now);
        return true;
    }

    private static String text(JsonNode event, String name) {
        JsonNode value = event.path(name);
        return value.isString() && value.asString().length() <= 100 ? value.asString() : "";
    }

    private static boolean optional(JsonNode event, String name, java.util.function.Predicate<String> predicate) {
        return !event.has(name) || predicate.test(text(event, name));
    }

    private static boolean optionalNumber(JsonNode event, String name, int min, int max) {
        JsonNode value = event.path(name);
        return !event.has(name) || value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= min && value.asInt() <= max;
    }

    private static boolean valid(JsonNode event, Instant now) {
        if (!event.isObject() || !FIELDS.containsAll(event.propertyNames())
                || !event.path("schemaVersion").isIntegralNumber() || !event.path("schemaVersion").canConvertToInt()
                || event.path("schemaVersion").asInt() != 1
                || !OperationalLog.id(text(event, "diagnosticId")) || !text(event, "buildVersion").matches("[0-9]{1,10}(\\.[0-9]{1,10}){2}")
                || !Set.of("browser", "standalone").contains(text(event, "execution")) || !COMPONENTS.contains(text(event, "component"))
                || !EVENTS.getOrDefault(text(event, "event"), Set.of()).contains(text(event, "errorCode"))
                || !optional(event, "releaseId", value -> value.matches("[a-f0-9]{24}"))
                || !optional(event, "requestId", OperationalLog::id) || !optional(event, "proxyRequestId", OperationalLog::id)
                || !optional(event, "exceptionType", EXCEPTIONS::contains)
                || !optionalNumber(event, "status", 100, 599) || !optionalNumber(event, "durationMs", 0, 120_000)) return false;
        try {
            String timestamp = text(event, "occurredAt");
            if (timestamp.length() != 24 || !timestamp.endsWith("Z")) return false;
            Instant at = Instant.parse(timestamp);
            return !at.isBefore(now.minusSeconds(TTL_SECONDS)) && !at.isAfter(now.plusSeconds(300));
        } catch (DateTimeParseException invalid) { return false; }
    }

    private static void emit(JsonNode client) {
        var event = OperationalLog.event(org.slf4j.LoggerFactory.getLogger("overload.diagnostics"), Level.INFO,
                "client", text(client, "component"), text(client, "event"), "REPORTED")
                .addKeyValue("diagnosticId", text(client, "diagnosticId")).addKeyValue("errorCode", text(client, "errorCode"))
                .addKeyValue("clientOccurredAt", text(client, "occurredAt")).addKeyValue("clientBuildVersion", text(client, "buildVersion"))
                .addKeyValue("execution", text(client, "execution"));
        for (var pair : Map.of("requestId", "clientRequestId", "proxyRequestId", "clientProxyRequestId",
                "releaseId", "clientReleaseId", "exceptionType", "exceptionType").entrySet()) {
            if (client.has(pair.getKey())) event.addKeyValue(pair.getValue(), text(client, pair.getKey()));
        }
        if (client.has("status")) event.addKeyValue("clientStatus", client.path("status").asInt());
        if (client.has("durationMs")) event.addKeyValue("clientDurationMs", client.path("durationMs").asInt());
        event.log("Client diagnostic accepted");
    }
}
