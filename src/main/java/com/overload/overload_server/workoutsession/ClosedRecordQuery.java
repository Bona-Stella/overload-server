package com.overload.overload_server.workoutsession;

import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;

import static com.overload.overload_server.workoutsession.WorkoutSessionRequests.invalid;

record ClosedRecordQuery(View view, YearMonth month, ZoneId browserZone, SearchBy searchBy, String term,
                         Match match, int limit, String cursor) {
    enum View { MONTH, RECENT_7_DAYS, ALL, SEARCH, RECENT_PERFORMED }
    enum SearchBy { ROUTINE, EXERCISE }
    enum Match { EXACT, CONTAINS }
    enum DateBasis { WORKOUT_DATE, RECORD_END_DATE }
    record Range(LocalDate fromDate, LocalDate toDateExclusive, DateBasis dateBasis, ZoneId timeZone) { }
    record Position(Instant orderAt, UUID id) { }

    private static final Set<String> PARAMETERS = Set.of("view", "month", "timeZone", "searchBy", "q", "match", "limit", "cursor");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    static ClosedRecordQuery parse(MultiValueMap<String, String> params) {
        if (params.entrySet().stream().anyMatch(e -> !PARAMETERS.contains(e.getKey()) || e.getValue().size() != 1))
            throw invalid();
        String view = params.getFirst("view"), month = params.getFirst("month"), zone = params.getFirst("timeZone");
        String by = params.getFirst("searchBy"), term = params.getFirst("q"), match = params.getFirst("match");
        String limit = params.getFirst("limit"), cursor = params.getFirst("cursor");
        if (view == null || limit != null && !limit.matches("[1-9]|[1-4][0-9]|50")
                || cursor != null && !cursor.matches("[A-Za-z0-9_-]{1,240}")) throw invalid();
        try {
            var selected = View.valueOf(view);
            if ((selected == View.MONTH) != (month != null)
                    || month != null && !month.matches("(?!0000)[0-9]{4}-(0[1-9]|1[0-2])")
                    || zone != null && (selected != View.RECENT_7_DAYS || !ZoneId.getAvailableZoneIds().contains(zone))
                    || selected == View.SEARCH && (by == null || term == null || term.indexOf(0) >= 0)
                    || selected != View.SEARCH && (by != null || term != null || match != null)) throw invalid();
            return new ClosedRecordQuery(selected, month == null ? null : YearMonth.parse(month),
                    zone == null ? null : ZoneId.of(zone), by == null ? null : SearchBy.valueOf(by), term,
                    selected == View.SEARCH ? match == null ? Match.CONTAINS : Match.valueOf(match) : null,
                    limit == null ? 20 : Integer.parseInt(limit), cursor);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid();
        }
    }

    Range range(Clock clock, ZoneId scheduleZone) {
        return switch (view) {
            case MONTH -> new Range(month.atDay(1), month.plusMonths(1).atDay(1), DateBasis.WORKOUT_DATE, null);
            case RECENT_7_DAYS -> {
                var zone = scheduleZone == null ? browserZone : scheduleZone;
                if (zone == null) throw invalid();
                var today = LocalDate.now(clock.withZone(zone));
                yield new Range(today.minusDays(6), today.plusDays(1), DateBasis.RECORD_END_DATE, zone);
            }
            default -> new Range(null, null, null, null);
        };
    }

    Position position(UUID owner, long generation, Range range, String normalizedTerm) {
        if (cursor == null) return null;
        try {
            var pieces = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split(" ", -1);
            if (pieces.length != 3) throw invalid();
            var position = new Position(Instant.parse(pieces[0]), UUID.fromString(pieces[1]));
            if (!cursor.equals(encode(owner, generation, range, normalizedTerm, position))) throw invalid();
            return position;
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid();
        }
    }

    String encode(UUID owner, long generation, Range range, String normalizedTerm, Position position) {
        var pair = position.orderAt() + " " + position.id();
        // Bind the bookmark to the effective query; authorization is always enforced by the SQL scope.
        var context = List.of("1", owner, generation, view, range, String.valueOf(browserZone),
                String.valueOf(searchBy), String.valueOf(match), pair);
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(context.toString().getBytes(StandardCharsets.UTF_8));
            var fingerprint = ENCODER.encodeToString(digest.digest(normalizedTerm.getBytes(StandardCharsets.UTF_8)));
            return ENCODER.encodeToString((pair + " " + fingerprint).getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
