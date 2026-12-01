package com.overload.overload_server.catalog;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExerciseDemoVideoService {
    private static final String API_HOST = "edb-with-videos-and-images-by-ascendapi.p.rapidapi.com";
    private static final String CDN_HOST = "cdn.exercisedb.dev";
    private static final Pattern EXERCISE_ID = Pattern.compile("exr_[A-Za-z0-9]{1,64}");
    private static final Pattern API_KEY = Pattern.compile("[A-Za-z0-9_-]+");
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private final JdbcTemplate jdbc;
    private final ExerciseVideoQuota quota;
    private final HttpClient client;
    private final String apiKey;
    private final String exerciseId;
    private final boolean enabled;

    @Autowired
    ExerciseDemoVideoService(JdbcTemplate jdbc, ExerciseVideoQuota quota,
                             @Value("${overload.exercise-demo.enabled}") boolean enabled,
                             @Value("${overload.exercise-demo.confirmed-free-plan}") boolean confirmedFreePlan,
                             @Value("${overload.exercise-demo.rapidapi-key}") String apiKey,
                             @Value("${overload.exercise-demo.exercise-id}") String exerciseId) {
        this(jdbc, quota, enabled && confirmedFreePlan, apiKey, exerciseId,
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(Duration.ofSeconds(2)).build());
    }

    ExerciseDemoVideoService(JdbcTemplate jdbc, ExerciseVideoQuota quota, boolean enabled, String apiKey,
                             String exerciseId, HttpClient client) {
        this.jdbc = jdbc;
        this.quota = quota;
        this.client = client;
        this.apiKey = apiKey;
        this.exerciseId = exerciseId;
        this.enabled = enabled;
    }

    String videoUrl(UUID userId) {
        try {
            if (!enabled || !memberAllowed(userId) || !API_KEY.matcher(apiKey).matches()
                    || !EXERCISE_ID.matcher(exerciseId).matches()) return null;
            var retryAfter = quota.reserve(userId);
            if (retryAfter > 0) throw new VideoFailure(429, "EXERCISE_VIDEO_LIMIT", retryAfter);

            var request = HttpRequest.newBuilder(URI.create("https://" + API_HOST + "/api/v1/exercises/" + exerciseId))
                    .timeout(Duration.ofSeconds(4)).header("Accept", "application/json")
                    .header("X-RapidAPI-Host", API_HOST).header("X-RapidAPI-Key", apiKey).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) {
                throw new VideoFailure(429, "EXERCISE_VIDEO_PROVIDER_LIMIT", 0);
            }
            if (response.statusCode() != 200) throw new VideoFailure(502);
            var document = JSON.readTree(response.body());
            var data = document.path("data");
            var success = document.path("success");
            var video = data.path("videoUrl");
            if (!success.isBoolean() || !success.asBoolean() || !exerciseId.equals(data.path("exerciseId").asString())
                    || !video.isString() || !validVideoUrl(video.asString())) throw new VideoFailure(502);
            return memberAllowed(userId) ? video.asString() : null;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new VideoFailure(502);
        } catch (IOException | JacksonException exception) {
            throw new VideoFailure(502);
        } catch (DataAccessException | TransactionException exception) {
            throw new VideoFailure(503);
        }
    }

    private boolean memberAllowed(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id = ?)", Boolean.class, userId));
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

    static final class VideoFailure extends RuntimeException {
        final int status;
        final String code;
        final long retryAfter;

        VideoFailure(int status) { this(status, "EXERCISE_VIDEO_UNAVAILABLE", 0); }

        VideoFailure(int status, String code, long retryAfter) {
            this.status = status;
            this.code = code;
            this.retryAfter = retryAfter;
        }
    }
}
