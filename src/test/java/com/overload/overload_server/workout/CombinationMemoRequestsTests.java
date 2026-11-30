package com.overload.overload_server.workout;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class CombinationMemoRequestsTests {
    private final UUID id = UUID.randomUUID();

    @Test void preservesContentAndNormalizesUnicodeBlankToDeletion() {
        assertThat(parse("\" \\r\\n🏋 \"").text()).isEqualTo(" \r\n🏋 ");
        assertThat(parse("\"🏋".concat("🏋".repeat(499)).concat("\"")).text()).hasSize(1000);
        assertThat(parse("\"\\u0085\\u00a0\\u2009\\u3000\\n\"").text()).isNull();
        assertThat(parse("null").text()).isNull();
    }

    @Test void requiresExactJsonKeysAndWellFormedText() {
        for (String input : new String[]{"", "{}", raw("13"), raw("\"\\u0000\""), raw("\"\\ud800\""),
                raw("\"" + "🏋".repeat(501) + "\""), raw("null") + "{}", raw("null").replace("\"1\"", "\"0\""),
                raw("null").replace("\"1\"", "1"), raw("null").replace("\"1\"", "\"9223372036854775808\""),
                raw("null").replace("\"text\":null", "\"text\":null,\"text\":null")}) {
            assertThatThrownBy(() -> CombinationMemoRequests.edit(input)).isInstanceOf(WorkoutWriteFailure.class);
        }
    }

    @Test void acceptsOmittedDimensionsAndRejectsUnknownOrRepeatedQuery() {
        var request = new MockHttpServletRequest();
        assertThat(CombinationMemoRequests.combination(id.toString(), request))
                .isEqualTo(new CombinationMemoRequests.Combination(id, null, null));
        request.addParameter("loadType", "DUMBBELL");
        assertThat(CombinationMemoRequests.combination(id.toString(), request).loadType()).isEqualTo("DUMBBELL");
        request.addParameter("loadType", "PLATE");
        assertThatThrownBy(() -> CombinationMemoRequests.combination(id.toString(), request)).isInstanceOf(WorkoutWriteFailure.class);
        request.removeAllParameters();
        request.addParameter("extra", "1");
        assertThatThrownBy(() -> CombinationMemoRequests.combination(id.toString(), request)).isInstanceOf(WorkoutWriteFailure.class);
    }

    private CombinationMemoRequests.Edit parse(String text) { return CombinationMemoRequests.edit(raw(text)); }
    private String raw(String text) {
        return """
                {"dataGeneration":"0","writerId":"%s","writerRevision":"1","text":%s}
                """.formatted(id, text);
    }
}
