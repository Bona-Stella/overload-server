package com.overload.overload_server.workoutsession;

import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;

import java.time.*;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class ClosedRecordQueryTests {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-07T12:00:00Z"), ZoneOffset.UTC);

    @Test void recentDatesFollowTheScheduleAndCoverTheDaylightSavingTransition() {
        var query = query(Map.of("view", "RECENT_7_DAYS", "timeZone", "Asia/Seoul"));
        var zone = ZoneId.of("America/New_York");
        var range = query.range(CLOCK, zone);
        assertThat(range.fromDate()).isEqualTo("2026-11-01");
        assertThat(range.toDateExclusive()).isEqualTo("2026-11-08");
        assertThat(range.timeZone()).isEqualTo(zone);
        assertThat(Duration.between(range.fromDate().atStartOfDay(zone), range.toDateExclusive().atStartOfDay(zone)).toHours()).isEqualTo(169);
        assertThat(query.range(CLOCK, null).timeZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
    }

    @Test void aRecentCursorCannotCrossItsLocalDateWindowOrBrowserZone() {
        var params = Map.of("view", "RECENT_7_DAYS", "timeZone", "Asia/Seoul");
        var first = query(params);
        var owner = UUID.randomUUID();
        var position = new ClosedRecordQuery.Position(CLOCK.instant(), UUID.randomUUID());
        var range = first.range(CLOCK, null);
        var withCursor = new java.util.HashMap<>(params);
        withCursor.put("cursor", first.encode(owner, 0, range, position));
        var next = query(withCursor);
        assertThat(next.position(owner, 0, range)).isEqualTo(position);
        assertThatThrownBy(() -> next.position(owner, 0, next.range(Clock.offset(CLOCK, Duration.ofDays(1)), null)))
                .isInstanceOf(WorkoutSessionFailure.class);
        withCursor.put("timeZone", "Asia/Tokyo");
        var changed = query(withCursor);
        assertThatThrownBy(() -> changed.position(owner, 0, changed.range(CLOCK, null)))
                .isInstanceOf(WorkoutSessionFailure.class);
    }

    @Test void routineBookmarksCannotCrossTheQueryOrDataGeneration() {
        var owner = UUID.randomUUID();
        var position = new ClosedRecordQuery.Position(CLOCK.instant(), UUID.randomUUID());
        var first = new ClosedRecordQuery.Routines("", 20, null);
        var next = new ClosedRecordQuery.Routines("", 20, first.encode(owner, 0, "", position));
        assertThat(next.position(owner, 0, "")).isEqualTo(position);
        assertThatThrownBy(() -> next.position(owner, 1, "")).isInstanceOf(WorkoutSessionFailure.class);
        assertThatThrownBy(() -> next.position(owner, 0, "changed")).isInstanceOf(WorkoutSessionFailure.class);
    }

    private static ClosedRecordQuery query(Map<String, String> values) {
        var params = new LinkedMultiValueMap<String, String>();
        values.forEach(params::add);
        return ClosedRecordQuery.parse(params);
    }
}
