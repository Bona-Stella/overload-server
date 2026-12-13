package com.overload.overload_server.catalog;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import com.overload.overload_server.account.AccountTiers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExerciseDemoVideoService {
    private static final String API_HOST = "edb-with-videos-and-images-by-ascendapi.p.rapidapi.com";
    private static final String CDN_HOST = "cdn.exercisedb.dev";
    private static final Pattern EXERCISE_ID = Pattern.compile("exr_[A-Za-z0-9]{1,64}");
    private static final Pattern SEARCH_TERM = Pattern.compile("[A-Za-z0-9]+(?:[ -][A-Za-z0-9]+)*");
    private static final Pattern API_KEY = Pattern.compile("[A-Za-z0-9_-]+");
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final UUID REVIEW_HIGH_ROW = UUID.fromString("2d04629b-b651-811b-8e66-3d56102988a8");

    private final AccountTiers tiers;
    private final ExerciseVideoQuota quota;
    private final StandardExerciseRepository exercises;
    private final Map<UUID, String> representatives;
    private final HttpClient client;
    private final String apiKey;
    private final String exerciseId;
    private final boolean enabled;

    @Autowired
    ExerciseDemoVideoService(AccountTiers tiers, ExerciseVideoQuota quota, StandardExerciseRepository exercises,
                             @Value("${overload.exercise-demo.enabled}") boolean enabled,
                             @Value("${overload.exercise-demo.confirmed-free-plan}") boolean confirmedFreePlan,
                             @Value("${overload.exercise-demo.rapidapi-key}") String apiKey,
                             @Value("${overload.exercise-demo.exercise-id}") String exerciseId,
                             @Value("${overload.exercise-demo.representatives}") String representatives) {
        this(tiers, quota, enabled && confirmedFreePlan, apiKey, exerciseId, exercises, parseRepresentatives(representatives),
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(Duration.ofSeconds(2)).build());
    }

    ExerciseDemoVideoService(AccountTiers tiers, ExerciseVideoQuota quota, boolean enabled, String apiKey,
                             String exerciseId, HttpClient client) {
        this(tiers, quota, enabled, apiKey, exerciseId, null, Map.of(), client);
    }

    ExerciseDemoVideoService(AccountTiers tiers, ExerciseVideoQuota quota, boolean enabled, String apiKey,
                             String exerciseId, StandardExerciseRepository exercises, Map<UUID, String> representatives,
                             HttpClient client) {
        this.tiers = tiers;
        this.quota = quota;
        this.client = client;
        this.apiKey = apiKey;
        this.exerciseId = exerciseId;
        this.enabled = enabled;
        this.exercises = exercises;
        this.representatives = representatives;
    }

    String videoUrl(UUID userId) {
        return forMember(userId, () -> fetch(userId, exerciseId));
    }

    Demo video(UUID userId, UUID standardExerciseId) {
        return forMember(userId, () -> {
            var requested = exercises.findById(standardExerciseId).filter(StandardExercise::isPublished).orElse(null);
            if (requested == null) return null;
            var representative = representative(requested);
            if (representative == null) return null;
            var url = fetch(userId, representative.target());
            return url == null ? null : new Demo(userId, standardExerciseId, url,
                    representative.exercise().getName(), !standardExerciseId.equals(representative.exercise().getId()));
        });
    }

    private Representative representative(StandardExercise requested) {
        var id = requested.getId();
        var exact = representatives.get(id);
        if (exact != null) return new Representative(requested, exact);
        if (REVIEW_HIGH_ROW.equals(id)) return exerciseId.isBlank() ? null : new Representative(requested, exerciseId);
        if (requested.getPplSplit() == null || representatives.isEmpty()) return null;
        // Rank by both UUIDs so the same exercise keeps its representative across requests and restarts.
        return exercises.findAllById(representatives.keySet()).stream()
                .filter(exercise -> exercise.isPublished() && exercise.getPplSplit() == requested.getPplSplit())
                .min(Comparator.comparing(exercise -> UUID.nameUUIDFromBytes(
                        (id + "/" + exercise.getId()).getBytes(StandardCharsets.UTF_8))))
                .map(exercise -> new Representative(exercise, representatives.get(exercise.getId())))
                .orElse(null);
    }

    private <T> T forMember(UUID userId, Supplier<T> action) {
        try {
            requirePlus(userId);
            return enabled && API_KEY.matcher(apiKey).matches() ? action.get() : null;
        } catch (DataAccessException | TransactionException exception) {
            throw new VideoFailure(503, exception);
        }
    }

    private String fetch(UUID userId, String target) {
        var search = ExerciseSearch.parse(target);
        if (search == null && !EXERCISE_ID.matcher(target).matches()) return null;
        try {
            var retryAfter = quota.reserve(userId);
            if (retryAfter > 0) throw new VideoFailure(429, "EXERCISE_VIDEO_LIMIT", retryAfter);
            var exerciseId = search == null ? target : findExerciseId(search);
            if (exerciseId == null) return null;
            if (search != null) requirePlus(userId);
            var data = providerData("/" + exerciseId);
            if (!exerciseId.equals(data.path("exerciseId").asString())) throw new VideoFailure(502);
            if (search != null && !search.matchesDetail(data)) return null;
            var video = data.path("videoUrl");
            if (!video.isString() || !validVideoUrl(video.asString())) throw new VideoFailure(502);
            requirePlus(userId);
            return video.asString();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new VideoFailure(502, exception);
        } catch (IOException | JacksonException exception) {
            throw new VideoFailure(502, exception);
        }
    }

    private String findExerciseId(ExerciseSearch search) throws IOException, InterruptedException {
        var results = providerData("/search?limit=10&search=" + URLEncoder.encode(search.name(), StandardCharsets.UTF_8));
        if (!results.isArray()) throw new VideoFailure(502);
        var ids = new HashSet<String>();
        for (var result : results) {
            var id = result.path("exerciseId").asString("");
            if (search.matchesName(result) && EXERCISE_ID.matcher(id).matches()) ids.add(id);
        }
        return ids.size() == 1 ? ids.iterator().next() : null;
    }

    private JsonNode providerData(String path) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("https://" + API_HOST + "/api/v1/exercises" + path))
                .timeout(Duration.ofSeconds(4)).header("Accept", "application/json").header("Cache-Control", "no-store")
                .header("X-RapidAPI-Host", API_HOST).header("X-RapidAPI-Key", apiKey).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 429) throw new VideoFailure(429, "EXERCISE_VIDEO_PROVIDER_LIMIT", 0);
        if (response.statusCode() != 200) throw new VideoFailure(502);
        var document = JSON.readTree(response.body());
        var success = document.path("success");
        if (!success.isBoolean() || !success.asBoolean()) throw new VideoFailure(502);
        return document.path("data");
    }

    static Map<UUID, String> parseRepresentatives(String value) {
        if (value.isBlank()) return Map.of();
        try {
            var root = JSON.readTree(value);
            var result = new HashMap<UUID, String>();
            if (root.isObject()) {
                for (var entry : root.properties()) {
                    var id = UUID.fromString(entry.getKey());
                    var target = entry.getValue().asString("");
                    if (!id.toString().equals(entry.getKey()) || (!EXERCISE_ID.matcher(target).matches() && ExerciseSearch.parse(target) == null)
                            || result.containsValue(target)) throw new IllegalArgumentException();
                    result.put(id, target);
                }
                return Map.copyOf(result);
            }
        } catch (JacksonException | IllegalArgumentException exception) {
            // Do not include the private deployment configuration in startup diagnostics.
        }
        throw new IllegalStateException("Invalid exercise demo representative mapping");
    }

    private void requirePlus(UUID userId) {
        if (tiers.forUser(userId) != AccountTiers.Tier.PLUS) {
            throw new VideoFailure(403, "EXERCISE_VIDEO_PLUS_REQUIRED", 0);
        }
    }

    private static boolean validVideoUrl(String value) {
        try {
            var url = URI.create(value);
            return "https".equalsIgnoreCase(url.getScheme()) && CDN_HOST.equalsIgnoreCase(url.getHost())
                    && url.getRawUserInfo() == null && (url.getPort() == -1 || url.getPort() == 443)
                    && url.getRawFragment() == null && url.getRawPath().endsWith(".mp4");
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    record Demo(UUID userId, UUID standardExerciseId, String videoUrl, String demoExerciseName, boolean fallback) { }
    private record Representative(StandardExercise exercise, String target) { }

    private record ExerciseSearch(String name, String equipment) {
        static ExerciseSearch parse(String value) {
            var parts = value.split("\\|", -1);
            if (parts.length != 2 || value.length() > 120
                    || !SEARCH_TERM.matcher(parts[0]).matches() || !SEARCH_TERM.matcher(parts[1]).matches()) return null;
            return new ExerciseSearch(normalize(parts[0]), normalize(parts[1]));
        }

        boolean matchesName(JsonNode exercise) {
            return name.equals(normalize(exercise.path("name").asString("")));
        }

        boolean matchesDetail(JsonNode exercise) {
            if (!matchesName(exercise)) return false;
            var equipments = exercise.path("equipments");
            if (!equipments.isArray()) return false;
            for (var item : equipments) {
                if (equipment.equals(normalize(item.asString("")))) return true;
            }
            return false;
        }

        private static String normalize(String value) {
            return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        }
    }

    static final class VideoFailure extends RuntimeException {
        final int status;
        final String code;
        final long retryAfter;

        VideoFailure(int status) { this(status, "EXERCISE_VIDEO_UNAVAILABLE", 0); }

        VideoFailure(int status, Throwable cause) {
            super(cause);
            this.status = status;
            this.code = "EXERCISE_VIDEO_UNAVAILABLE";
            this.retryAfter = 0;
        }

        VideoFailure(int status, String code, long retryAfter) {
            this.status = status;
            this.code = code;
            this.retryAfter = retryAfter;
        }
    }
}
