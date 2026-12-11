package com.overload.overload_server.catalog;

import com.overload.overload_server.account.AccountTiers;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    void exactWinsAndSubstitutesAreStableWithinTheExercisePpl() throws Exception {
        var repository = mock(StandardExerciseRepository.class);
        var exact = published(repository, "체스트 프레스", StandardExercise.PplSplit.PUSH);
        var anotherPush = published(repository, "숄더 프레스", StandardExercise.PplSplit.PUSH);
        var pull = published(repository, "하이 로우", StandardExercise.PplSplit.PULL);
        var selected = published(repository, "벤치 프레스", StandardExercise.PplSplit.PUSH);
        var legs = published(repository, "스쿼트", StandardExercise.PplSplit.LEGS);
        var noSplit = published(repository, "플랭크", null);
        var mapping = Map.of(exact.getId(), EXERCISE_ID, anotherPush.getId(), "exr_AnotherPush", pull.getId(), "exr_Pull");
        when(repository.findAllById(mapping.keySet())).thenReturn(List.of(pull, anotherPush, exact), List.of(exact, pull, anotherPush));
        var videos = new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "test-key", EXERCISE_ID, repository, mapping, http);
        when(http.send(any(), any())).thenAnswer(call -> {
            HttpRequest request = call.getArgument(0);
            var path = request.uri().getPath();
            HttpResponse<String> reply = mock(HttpResponse.class);
            when(reply.statusCode()).thenReturn(200);
            when(reply.body()).thenReturn(response(path.substring(path.lastIndexOf('/') + 1), VIDEO));
            return reply;
        });

        assertThat(videos.video(member, exact.getId())).isEqualTo(
                new ExerciseDemoVideoService.Demo(member, exact.getId(), VIDEO, exact.getName(), false));
        var first = videos.video(member, selected.getId());
        assertThat(first.fallback()).isTrue();
        assertThat(first.standardExerciseId()).isEqualTo(selected.getId());
        assertThat(first.demoExerciseName()).isIn(exact.getName(), anotherPush.getName());
        assertThat(videos.video(member, selected.getId())).isEqualTo(first);
        assertThat(videos.video(member, legs.getId())).isNull();
        assertThat(videos.video(member, noSplit.getId())).isNull();
        assertThat(videos.video(member, UUID.randomUUID())).isNull();
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> videos.video(other, exact.getId()))
                .satisfies(failure -> assertThat(failure.status).isEqualTo(403));
        verify(quota, times(3)).reserve(member);
        verifyNoMoreInteractions(quota);
    }

    @Test
    void liveSearchRequiresUniqueNameAndVerifiesEquipmentBeforeReturningFreshVideo() throws Exception {
        var repository = mock(StandardExerciseRepository.class);
        var exercise = published(repository, "벤치 프레스", StandardExercise.PplSplit.PUSH);
        var videos = new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "test-key", "", repository,
                Map.of(exercise.getId(), "bench press|barbell"), http);
        var gear = new java.util.concurrent.atomic.AtomicReference<>("Barbell");
        var unique = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(http.send(any(), any())).thenAnswer(call -> {
            HttpRequest request = call.getArgument(0);
            HttpResponse<String> reply = mock(HttpResponse.class);
            when(reply.statusCode()).thenReturn(200);
            assertThat(request.headers().firstValue("Cache-Control")).contains("no-store");
            if (request.uri().getPath().endsWith("/search")) {
                assertThat(request.uri().getQuery()).contains("search=bench+press");
                var second = unique.get() ? "" : ",{\"exerciseId\":\"exr_Other\",\"name\":\"Bench Press\"}";
                when(reply.body()).thenReturn("""
                        {"success":true,"data":[{"exerciseId":"%s","name":"Bench Press"}%s]}
                        """.formatted(EXERCISE_ID, second));
            } else {
                assertThat(request.uri().getPath()).endsWith("/" + EXERCISE_ID);
                when(reply.body()).thenReturn("""
                        {"success":true,"data":{"exerciseId":"%s","name":"Bench Press","equipments":["%s"],"videoUrl":"%s"}}
                        """.formatted(EXERCISE_ID, gear.get(), VIDEO));
            }
            return reply;
        });
        assertThat(videos.video(member, exercise.getId()).videoUrl()).isEqualTo(VIDEO);
        gear.set("Machine");
        assertThat(videos.video(member, exercise.getId())).isNull();
        unique.set(false);
        assertThat(videos.video(member, exercise.getId())).isNull();
        verify(quota, times(3)).reserve(member);
        verify(http, times(5)).send(any(), any());
    }

    private static StandardExercise published(StandardExerciseRepository repository, String name, StandardExercise.PplSplit split) {
        var exercise = mock(StandardExercise.class);
        var id = UUID.randomUUID();
        when(exercise.getId()).thenReturn(id);
        when(exercise.getName()).thenReturn(name);
        when(exercise.isPublished()).thenReturn(true);
        when(exercise.getPplSplit()).thenReturn(split);
        when(repository.findById(id)).thenReturn(Optional.of(exercise));
        return exercise;
    }

    @Test
    void disabledAndIncompleteConfigurationNeverCallTheProvider() {
        assertThat(new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, false, "test-key", EXERCISE_ID, http).videoUrl(member)).isNull();
        assertThat(new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "", EXERCISE_ID, http).videoUrl(member)).isNull();
        assertThat(new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "test-key", "", http).videoUrl(member)).isNull();
        for (var denied : List.of(other, InternalTestAccount.ID, PublicDemoAccount.ID)) {
            assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                    .isThrownBy(() -> service().videoUrl(denied))
                    .satisfies(failure -> assertThat(failure.code).isEqualTo("EXERCISE_VIDEO_PLUS_REQUIRED"));
        }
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
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> videos.videoUrl(member)).satisfies(failure -> assertThat(failure.status).isEqualTo(403));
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
        assertThatExceptionOfType(ExerciseDemoVideoService.VideoFailure.class)
                .isThrownBy(() -> service().videoUrl(member)).satisfies(failure -> assertThat(failure.status).isEqualTo(403));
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
        return new ExerciseDemoVideoService(new AccountTiers(jdbc), quota, true, "test-key", EXERCISE_ID, http);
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
