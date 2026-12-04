package com.overload.overload_server.workout;

import com.overload.overload_server.workout.CombinationMemoService.Combination;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.INVALID_REQUEST;

final class CombinationMemoRequests {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final Set<String> QUERY = Set.of("manufacturerId", "loadType");
    private static final Set<String> LOAD_TYPES = Set.of("PLATE", "STACK", "DUMBBELL", "BODYWEIGHT");
    private static final Pattern WHITESPACE = Pattern.compile("\\p{IsWhite_Space}*");

    record Edit(long generation, UUID writerId, long revision, String text) {}

    static Combination combination(String exerciseId, HttpServletRequest request) {
        for (var entry : request.getParameterMap().entrySet()) {
            if (!QUERY.contains(entry.getKey()) || entry.getValue().length != 1) throw invalid();
        }
        String manufacturer = request.getParameter("manufacturerId");
        String load = request.getParameter("loadType");
        if (load != null && !LOAD_TYPES.contains(load)) throw invalid();
        return new Combination(uuid(exerciseId), manufacturer == null ? null : uuid(manufacturer), load);
    }

    static Edit edit(String raw) {
        try (var parser = JSON.createParser(raw)) {
            var body = JSON.readTree(parser);
            if (body == null || !body.isObject() || body.size() != 4 || parser.nextToken() != null) throw invalid();
            long generation = counter(body.get("dataGeneration"));
            var writer = body.get("writerId");
            if (writer == null || !writer.isString()) throw invalid();
            long revision = counter(body.get("writerRevision"));
            var text = body.get("text");
            if (revision == 0 || text == null || !(text.isString() || text.isNull())) throw invalid();
            return new Edit(generation, uuid(writer.asString()), revision, normalize(text.isNull() ? null : text.asString()));
        } catch (tools.jackson.core.JacksonException failure) {
            throw invalid();
        }
    }

    private static String normalize(String text) {
        if (text == null) return null;
        if (!validText(text)) throw invalid();
        return blank(text) ? null : text;
    }

    static boolean blank(String text) { return WHITESPACE.matcher(text).matches(); }

    static boolean validText(String text) {
        return text.codePointCount(0, text.length()) <= 500
                && text.codePoints().noneMatch(code -> code == 0 || code >= 0xD800 && code <= 0xDFFF);
    }

    private static long counter(JsonNode value) {
        if (value == null || !value.isString() || !value.asString().matches("0|[1-9][0-9]{0,18}")) throw invalid();
        try {
            return Long.parseLong(value.asString());
        } catch (NumberFormatException failure) {
            throw invalid();
        }
    }

    private static UUID uuid(String value) {
        try {
            UUID result = UUID.fromString(value);
            if (!result.toString().equalsIgnoreCase(value)) throw invalid();
            return result;
        } catch (IllegalArgumentException failure) {
            throw invalid();
        }
    }

    static WorkoutWriteFailure invalid() { return new WorkoutWriteFailure(INVALID_REQUEST); }
}
