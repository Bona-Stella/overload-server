package com.overload.overload_server.workoutsession;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class WorkoutSessionRequestsTests {
    private final String body = """
            {"id":"%s","dataGeneration":"9007199254740993","routineId":"%s","editorDeviceId":"%s",
             "startedAt":"2026-10-31T16:00:00.123Z","workoutDate":"2026-11-01","startedTimeZone":"Asia/Seoul"}
            """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

    @Test void exactCountersAndLocalDateAcrossMidnight() {
        var result = WorkoutSessionRequests.start(body);
        assertThat(result.dataGeneration()).isEqualTo(9007199254740993L);
        assertThat(result.workoutDate().toString()).isEqualTo("2026-11-01");
    }
    @Test void malformedDuplicateUnknownNullAndTrailingJsonAreRejected() {
        for (String invalid : new String[]{body + "{}", body.replace("\"id\":", "\"other\":null,\"id\":"),
                body.replace("\"dataGeneration\":", "\"dataGeneration\":\"0\",\"dataGeneration\":"),
                body.replace("\"9007199254740993\"", "9007199254740993"), body.replace("\"9007199254740993\"", "null"),
                body.replace("\"9007199254740993\"", "\"01\""), body.replace("\"9007199254740993\"", "\"9223372036854775808\""),
                body.replace("00.123Z", "00.1234Z"), body.replace("16:00:00", "16:00:60")}) {
            assertThatThrownBy(() -> WorkoutSessionRequests.start(invalid)).isInstanceOf(WorkoutSessionFailure.class)
                    .hasMessage("INVALID_REQUEST");
        }
    }
    @Test void inconsistentDateAndUnknownZoneAreNotServerCorrected() {
        assertThatThrownBy(() -> WorkoutSessionRequests.start(body.replace("2026-11-01", "2026-10-31")))
                .hasMessage("CLOCK_CONTEXT_INVALID");
        assertThatThrownBy(() -> WorkoutSessionRequests.start(body.replace("Asia/Seoul", "+09:00")))
                .hasMessage("CLOCK_CONTEXT_INVALID");
    }

    @Test void recentLookupRequiresOneToFiftyUniqueKeysAndExactNullableFields() {
        String item = """
                {"key":"first","standardExerciseId":"%s","manufacturerId":null,"loadType":null,"sourcePlacementId":null}
                """.formatted(UUID.randomUUID());
        var accepted = java.util.stream.IntStream.range(0, 50).mapToObj(i -> item.replace("first", "key" + i)).toList();
        assertThat(WorkoutSessionRequests.recentPerformance("{\"items\":[" + String.join(",", accepted) + "]}"))
                .hasSize(50).first().satisfies(row -> {
                    assertThat(row.key()).isEqualTo("key0");
                    assertThat(row.manufacturerId()).isNull();
                    assertThat(row.loadType()).isNull();
                    assertThat(row.sourcePlacementId()).isNull();
                });
        for (String invalid : new String[] { "", item + "," + item, String.join(",", accepted) + "," + item,
                item.replace(",\"sourcePlacementId\":null", ""), item.replace("\"loadType\":null", "\"loadType\":\"plate\""),
                item.replace("\"key\":\"first\"", "\"key\":4"), "null" }) {
            assertThatThrownBy(() -> WorkoutSessionRequests.recentPerformance("{\"items\":[" + invalid + "]}"))
                    .hasMessage("INVALID_REQUEST");
        }
    }
}
