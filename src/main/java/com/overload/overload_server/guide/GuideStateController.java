package com.overload.overload_server.guide;

import com.overload.overload_server.guide.GuideStateService.Guide;
import com.overload.overload_server.guide.GuideStateService.Source;
import com.overload.overload_server.guide.GuideStateService.State;
import com.overload.overload_server.observability.OperationalLog;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.security.SessionReauthentication.SessionChanged;
import com.overload.overload_server.workout.WorkoutReadErrors.Body;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/guide-states")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class GuideStateController {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final GuideStateService service;

    GuideStateController(GuideStateService service) {
        this.service = service;
    }

    @GetMapping
    ResponseEntity<?> get(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getInputStream().read() != -1) return invalid();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(principal.userId()));
    }

    @PatchMapping
    ResponseEntity<?> patch(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) return invalid();
        String type = request.getContentType();
        if (type == null || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type))) {
            return error(415, "UNSUPPORTED_MEDIA_TYPE");
        }
        UUID expected;
        Guide guide;
        State state;
        Source source;
        try {
            JsonNode body = JSON.readTree(request.getInputStream());
            if (body == null || !body.isObject() || body.size() != 4) return invalid();
            String id = text(body, "expectedUserId");
            expected = UUID.fromString(id);
            if (!expected.toString().equals(id)) return invalid();
            guide = switch (text(body, "guide")) {
                case "home" -> Guide.HOME;
                case "routine" -> Guide.ROUTINE;
                case "workout" -> Guide.WORKOUT;
                case "records" -> Guide.RECORDS;
                default -> throw new IllegalArgumentException();
            };
            state = State.valueOf(text(body, "state"));
            if (state == State.UNSEEN) return invalid();
            source = Source.valueOf(text(body, "source"));
        } catch (JacksonException | IllegalArgumentException malformed) {
            return invalid();
        }
        if (!principal.userId().equals(expected)) return error(409, "GUIDE_OWNER_MISMATCH");
        var session = request.getSession(false);
        if (session == null) throw new SessionChanged();
        var result = service.patch(principal.userId(), session.getId(), guide, state, source);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isString()) throw new IllegalArgumentException();
        return value.asString();
    }

    @ExceptionHandler(SessionChanged.class)
    ResponseEntity<Body> sessionChanged() {
        return error(401, "AUTHENTICATION_REQUIRED");
    }

    @ExceptionHandler(org.springframework.http.InvalidMediaTypeException.class)
    ResponseEntity<Body> unsupportedType() {
        return error(415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Body> unavailable(Exception failure) {
        OperationalLog.failure("guide", "guide.persistence.failed", "INTERNAL_ERROR", failure, org.slf4j.event.Level.ERROR);
        return error(500, "INTERNAL_ERROR");
    }

    private static ResponseEntity<Body> invalid() {
        return error(400, "INVALID_REQUEST");
    }

    private static ResponseEntity<Body> error(int status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Body(code));
    }
}
