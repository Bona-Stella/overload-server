package com.overload.overload_server.observability;

import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Turns one admitted operational record into a GlitchTip event and sends it.
 * It adds nothing on its own: no user, request, breadcrumb, module or host name. Never print the DSN or the endpoint.
 */
final class GlitchTip implements AutoCloseable {
    static final String FRAMEWORK_EVENT = "framework.warning";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9-]{1,128}");
    private static final Pattern PATH = Pattern.compile("((?:/[A-Za-z0-9_.-]+)*)/([0-9]{1,18})/?");
    private static final Pattern FRAME = Pattern.compile("(.+)\\.([^.:]+):(-?\\d+)");
    private static final Duration CONNECT = Duration.ofSeconds(2);
    private static final long TOTAL_MS = 3_000;
    private static final List<String> TAGS = List.of("component", "event", "errorCode", "causeCategory");
    /** Sent elsewhere in the event, or not sent at all: an instance ID may be a host name. */
    private static final Set<String> NOT_EXTRA = Set.of("schemaVersion", "timestamp", "level", "service", "environment",
            "component", "event", "errorCode", "causeCategory", "frames", "instanceId");

    private final URI endpoint;
    private final String authorization;
    private final HttpClient client;

    private GlitchTip(URI endpoint, String key) {
        this.endpoint = endpoint;
        authorization = "Sentry sentry_version=7, sentry_client=overload-server/1, sentry_key=" + key;
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT).build();
    }

    /** Empty when the DSN is malformed. The DSN itself never leaves this method in a message. */
    static Optional<GlitchTip> connect(String dsn) {
        try {
            var uri = new URI(dsn.strip());
            var path = PATH.matcher(uri.getRawPath() == null ? "" : uri.getRawPath());
            String key = uri.getRawUserInfo() == null ? "" : uri.getRawUserInfo().split(":", 2)[0];
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !KEY.matcher(key).matches() || !path.matches()) return Optional.empty();
            return Optional.of(new GlitchTip(new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(),
                    path.group(1) + "/api/" + path.group(2) + "/envelope/", null, null), key));
        } catch (URISyntaxException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /** Returns the HTTP status. The time limit covers the whole exchange, including the response body. */
    int send(Map<String, Object> event) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(endpoint).header("X-Sentry-Auth", authorization)
                .header("Content-Type", "application/x-sentry-envelope")
                .POST(HttpRequest.BodyPublishers.ofByteArray(envelope(event))).build();
        var answer = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        try {
            return answer.get(TOTAL_MS, TimeUnit.MILLISECONDS).statusCode();
        } catch (TimeoutException slow) {
            throw new java.net.http.HttpTimeoutException("No answer in time");
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof IOException io ? io : new IOException(failed.getCause());
        } finally {
            answer.cancel(true);
        }
    }

    @Override
    public void close() { client.shutdownNow(); }

    static Map<String, Object> event(Map<String, Object> fields) {
        var event = new LinkedHashMap<String, Object>();
        event.put("event_id", UUID.randomUUID().toString().replace("-", ""));
        event.put("timestamp", fields.get("timestamp"));
        event.put("platform", "java");
        event.put("level", "WARN".equals(fields.get("level")) ? "warning" : "error");
        if (fields.get("environment") != null) event.put("environment", fields.get("environment"));
        Object release = fields.getOrDefault("releaseId", fields.get("buildVersion"));
        if (release != null) event.put("release", release);
        if (place(fields) != null) event.put("transaction", place(fields));
        event.put("fingerprint", List.of(group(fields)));
        var tags = new LinkedHashMap<String, Object>();
        for (String name : TAGS) if (fields.get(name) != null) tags.put(name, fields.get(name));
        event.put("tags", tags);
        event.put("exception", Map.of("values", List.of(exception(fields))));
        var extra = new LinkedHashMap<>(fields);
        extra.keySet().removeAll(NOT_EXTRA);
        event.put("extra", extra);
        return event;
    }

    /** One issue per cause. Line numbers and IDs change between builds and requests, so they are left out. */
    static String group(Map<String, Object> fields) {
        return fields.get("component") + "|" + fields.get("event") + "|" + fields.get("errorCode") + "|"
                + fields.get("exceptionType") + "|" + place(fields);
    }

    /** GlitchTip shows an issue as "type: value", so the type names the failed operation. */
    private static Map<String, Object> exception(Map<String, Object> fields) {
        var exception = new LinkedHashMap<String, Object>();
        exception.put("type", fields.get("event") + " · " + first(fields.get("errorCode"), fields.get("status"),
                simple(fields.get("logger")), fields.get("component")));
        if (fields.get("exceptionType") != null) {
            exception.put("value", simple(fields.get("exceptionType"))
                    + (fields.get("causeCategory") == null ? "" : " (" + fields.get("causeCategory") + ")"));
        }
        var frames = new ArrayList<Map<String, Object>>();
        for (String text : frames(fields)) {
            var frame = FRAME.matcher(text);
            if (frame.matches()) frames.add(Map.of("module", frame.group(1), "function", frame.group(2),
                    "lineno", Math.max(0, Integer.parseInt(frame.group(3))), "in_app", true));
        }
        Collections.reverse(frames); // GlitchTip expects the failing call last.
        if (!frames.isEmpty()) exception.put("stacktrace", Map.of("frames", frames));
        return exception;
    }

    private static Object place(Map<String, Object> fields) {
        var frames = frames(fields);
        return first(frames.isEmpty() ? null : frames.getFirst().replaceFirst(":-?\\d+$", ""),
                fields.get("route"), fields.get("logger"));
    }

    private static List<String> frames(Map<String, Object> fields) {
        return fields.get("frames") instanceof List<?> list ? list.stream().map(Object::toString).toList() : List.of();
    }

    private static Object first(Object... candidates) {
        for (Object candidate : candidates) if (candidate != null) return candidate;
        return null;
    }

    private static String simple(Object name) {
        return name == null ? null : name.toString().substring(name.toString().lastIndexOf('.') + 1);
    }

    private static byte[] envelope(Map<String, Object> event) {
        byte[] body = JSON.writeValueAsBytes(event);
        var envelope = new ByteArrayOutputStream(body.length + 200);
        envelope.writeBytes((JSON.writeValueAsString(Map.of("event_id", event.get("event_id"))) + "\n"
                + JSON.writeValueAsString(Map.of("type", "event", "content_type", "application/json", "length", body.length))
                + "\n").getBytes(StandardCharsets.UTF_8));
        envelope.writeBytes(body);
        envelope.write('\n');
        return envelope.toByteArray();
    }
}
