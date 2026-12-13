package com.overload.overload_server.catalog;

import com.overload.overload_server.observability.OperationalLog;
import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExerciseDemoVideoController {
    private final ExerciseDemoVideoService videos;

    ExerciseDemoVideoController(ExerciseDemoVideoService videos) {
        this.videos = videos;
    }

    @GetMapping("/api/v1/standard-exercises/demo-video")
    ResponseEntity<?> demoVideo(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) {
        return respond(principal, request, () -> {
            var url = videos.videoUrl(principal.userId());
            return url == null ? null : new Video(principal.userId(), url);
        });
    }

    @GetMapping("/api/v1/standard-exercises/{id}/demo-video")
    ResponseEntity<?> exerciseVideo(@PathVariable String id, @AuthenticationPrincipal SessionPrincipal principal,
                                    HttpServletRequest request) {
        return respond(principal, request, () -> {
            var exerciseId = UUID.fromString(id);
            if (!exerciseId.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
            return videos.video(principal.userId(), exerciseId);
        });
    }

    private ResponseEntity<?> respond(SessionPrincipal principal, HttpServletRequest request, Supplier<?> load) {
        if (principal == null) return error(401, "AUTHENTICATION_REQUIRED");
        if (!"GET".equals(request.getMethod())) return error(405, "METHOD_NOT_ALLOWED");
        if (request.getQueryString() != null || request.getContentLengthLong() > 0
                || request.getHeader("Transfer-Encoding") != null) return error(400, "INVALID_REQUEST");
        try {
            var video = load.get();
            if (video == null) return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(video);
        } catch (IllegalArgumentException exception) {
            return error(400, "INVALID_REQUEST");
        } catch (ExerciseDemoVideoService.VideoFailure failure) {
            if (failure.status >= 500) OperationalLog.failure("catalog-video", "catalog.video.failed",
                    failure.status == 503 ? "VIDEO_DEPENDENCY_UNAVAILABLE" : "VIDEO_PROVIDER_FAILED", failure, org.slf4j.event.Level.WARN);
            var response = ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore());
            if (failure.retryAfter > 0) response.header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfter));
            return response.body(Map.of("code", failure.code));
        }
    }

    private static ResponseEntity<?> error(int status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code", code));
    }

    record Video(UUID userId, String videoUrl) { }
}
