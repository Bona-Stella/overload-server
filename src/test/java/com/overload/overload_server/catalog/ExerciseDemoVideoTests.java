package com.overload.overload_server.catalog;

import com.overload.overload_server.security.SessionPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ExerciseDemoVideoTests {
    private static final String EXERCISE_ID = "exr_AnotherExercise1";
    private static final String VIDEO = "https://cdn.exercisedb.dev/videos/sample.mp4";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ExerciseVideoQuota quota = mock(ExerciseVideoQuota.class);
    private final HttpClient http = mock(HttpClient.class);
    private final UUID member = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void grant() {
        when(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id = ?)", Boolean.class, member))
                .thenReturn(true);
    }

    @Test
    void disabledAndIncompleteConfigurationNeverCallTheProvider() {
        assertThat(new ExerciseDemoVideoService(jdbc, quota, false, "test-key", EXERCISE_ID, http).videoUrl(member)).isNull();
        assertThat(new ExerciseDemoVideoService(jdbc, quota, true, "", EXERCISE_ID, http).videoUrl(member)).isNull();
        assertThat(new ExerciseDemoVideoService(jdbc, quota, true, "test-key", "", http).videoUrl(member)).isNull();
        assertThat(service().videoUrl(other)).isNull();
        verifyNoInteractions(quota, http);
    }

    @Test
    void eachViewGetsAFreshUrlAndRevocationPreventsTheNextCall() throws Exception {
        var videos = service();
        respond(200, response(EXERCISE_ID, VIDEO));
        assertThat(videos.videoUrl(member)).isEqualTo(VIDEO);
        String updated = VIDEO + "?rotation=current";
        respond(200, response(EXERCISE_ID, updated));
        assertThat(videos.videoUrl(member)).isEqualTo(updated);
        when(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id = ?)", Boolean.class, member))
                .thenReturn(false);
        assertThat(videos.videoUrl(member)).isNull();
        var sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(sent.capture(), any());
        assertThat(sent.getAllValues()).allSatisfy(request -> {
            assertThat(request.uri().toString()).isEqualTo(
                    "https://edb-with-videos-and-images-by-ascendapi.p.rapidapi.com/api/v1/exercises/" + EXERCISE_ID);
            assertThat(request.headers().firstValue("X-RapidAPI-Host")).contains(request.uri().getHost());
            assertThat(request.headers().firstValue("X-RapidAPI-Key")).contains("test-key");
            assertThat(request.timeout()).isPresent();
        });
    }

    @Test
    void aRevocationWhileTheProviderIsRespondingPreventsIssuance() throws Exception {
        when(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM exercise_video_access WHERE user_id = ?)", Boolean.class, member))
                .thenReturn(true, false);
        respond(200, response(EXERCISE_ID, VIDEO));
        assertThat(service().videoUrl(member)).isNull();
        verify(http).send(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://cdn.exercisedb.dev/a.mp4", "https://cdn.exercisedb.dev.example/a.mp4",
            "https://user@cdn.exercisedb.dev/a.mp4", "https://cdn.exercisedb.dev:8443/a.mp4",
            "https://cdn.exercisedb.dev/a.gif", "https://cdn.exercisedb.dev/a.mp4#fragment", "https:// invalid"})
    void rejectsInvalidVideoAddresses(String address) throws Exception {
        respond(200, response(EXERCISE_ID, address));
        fails(service(), 502);
    }

    @Test
    void malformedEnvelopeAndWrongExerciseAreRejected() throws Exception {
        var videos = service();
        for (String body : new String[]{"{", "{\"success\":false,\"data\":{}}", response("exr_Other", VIDEO)}) {
            respond(200, body);
            fails(videos, 502);
        }
        verify(quota, times(3)).reserve(member);
        verify(http, times(3)).send(any(), any());
    }

    @Test
    void attemptsAreReservedBeforeTimeoutAndProviderLimitsDoNotDisableLaterRequests() throws Exception {
        when(http.send(any(), any())).thenThrow(new HttpTimeoutException("synthetic"));
        var videos = service();
        fails(videos, 502);
        var order = inOrder(quota, http);
        order.verify(quota).reserve(member);
        order.verify(http).send(any(), any());

        respond(429, "");
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> videos.videoUrl(member))
                .satisfies(failure -> {
                    assertThat(failure.status).isEqualTo(429);
                    assertThat(failure.code).isEqualTo("EXERCISE_VIDEO_PROVIDER_LIMIT");
                    assertThat(failure.retryAfter).isZero();
                });
        order.verify(quota).reserve(member);
        order.verify(http).send(any(), any());
        respond(200, response(EXERCISE_ID, VIDEO));
        assertThat(videos.videoUrl(member)).isEqualTo(VIDEO);
        order.verify(quota).reserve(member);
        order.verify(http).send(any(), any());
        verifyNoMoreInteractions(quota, http);
    }

    @Test
    void localLimitAndDatabaseFailureNeverCallProvider() {
        when(quota.reserve(member)).thenReturn(42L).thenThrow(new DataAccessResourceFailureException("test"));
        var videos = service();
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> videos.videoUrl(member))
                .satisfies(failure -> {
                    assertThat(failure.status).isEqualTo(429);
                    assertThat(failure.code).isEqualTo("EXERCISE_VIDEO_LIMIT");
                    assertThat(failure.retryAfter).isEqualTo(42);
                });
        fails(videos, 503);
        verifyNoInteractions(http);
    }

    @Test
    void accountAndProviderLimitsHaveDistinctHttpResponses() throws Exception {
        when(quota.reserve(member)).thenReturn(42L, 0L);
        respond(429, "");
        var controller = new ExerciseDemoVideoController(service());
        var principal = new SessionPrincipal(member);
        var request = new MockHttpServletRequest("GET", "/api/v1/standard-exercises/demo-video");
        var local = controller.demoVideo(principal, request);
        assertThat(local.getStatusCode().value()).isEqualTo(429);
        assertThat(local.getHeaders().getFirst("Retry-After")).isEqualTo("42");
        assertThat(local.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(local.getBody()).isEqualTo(Map.of("code", "EXERCISE_VIDEO_LIMIT"));
        verifyNoInteractions(http);

        var provider = controller.demoVideo(principal, request);
        assertThat(provider.getStatusCode().value()).isEqualTo(429);
        assertThat(provider.getHeaders().getFirst("Retry-After")).isNull();
        assertThat(provider.getBody()).isEqualTo(Map.of("code", "EXERCISE_VIDEO_PROVIDER_LIMIT"));
    }

    private ExerciseDemoVideoService service() {
        return new ExerciseDemoVideoService(jdbc, quota, true, "test-key", EXERCISE_ID, http);
    }

    private void fails(ExerciseDemoVideoService service, int status) {
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> service.videoUrl(member)).satisfies(failure -> assertThat(failure.status).isEqualTo(status));
    }

    private static String response(String id, String url) {
        return """
                {"success":true,"data":{"exerciseId":"%s","videoUrl":"%s","private":"ignored"}}
                """.formatted(id, url);
    }

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        doReturn(response).when(http).send(any(), any());
    }
}
