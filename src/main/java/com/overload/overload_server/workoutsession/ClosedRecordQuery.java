package com.overload.overload_server.workoutsession;

import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;

import static com.overload.overload_server.workoutsession.WorkoutSessionRequests.invalid;

record ClosedRecordQuery(View view, YearMonth month, ZoneId browserZone, SearchBy searchBy, String target, int limit, String cursor, SessionScope sessionScope) {
    enum SessionScope {
        ALL, GENERAL, DELOAD;

        static SessionScope parse(String raw) {
            try { return raw == null ? ALL : valueOf(raw); }
            catch (IllegalArgumentException error) { throw invalid(); }
        }

        String predicate() {
            return switch (this) {
                case ALL -> "";
                case GENERAL -> " AND ws.deload_period_id IS NULL";
                case DELOAD -> " AND ws.deload_period_id IS NOT NULL";
            };
        }
    }

    enum View { MONTH, RECENT_7_DAYS, ALL, SEARCH, RECENT_PERFORMED }
    enum SearchBy { ROUTINE, EXERCISE }
    enum DateBasis { WORKOUT_DATE, RECORD_END_DATE }
    record Range(LocalDate fromDate, LocalDate toDateExclusive, DateBasis dateBasis, ZoneId timeZone) { }
    record Position(Instant orderAt, UUID id) { }

    record Routines(String term, int limit, String cursor, SessionScope sessionScope) {
        Routines(String term, int limit, String cursor) { this(term, limit, cursor, SessionScope.ALL); }
        static Routines parse(MultiValueMap<String, String> params) {
            check(params, Set.of("q", "limit", "cursor", "sessionScope"));
            var term = params.getFirst("q");
            if (term != null && (term.indexOf(0) >= 0 || term.codePointCount(0, term.length()) > 100)) throw invalid();
            return new Routines(term == null ? "" : term.strip(), ClosedRecordQuery.limit(params), params.getFirst("cursor"), SessionScope.parse(params.getFirst("sessionScope")));
        }
        Position position(UUID owner, long generation, String normalizedTerm) {
            return decode(cursor, routineContext(owner, generation, normalizedTerm));
        }
        String encode(UUID owner, long generation, String normalizedTerm, Position position) {
            return bookmark(routineContext(owner, generation, normalizedTerm), position);
        }
        private List<?> routineContext(UUID owner, long generation, String normalizedTerm) {
            return bindScope(List.of("routine-candidates", owner, generation, normalizedTerm), sessionScope);
        }
    }

    private static final Set<String> PARAMETERS = Set.of("view", "month", "timeZone", "searchBy", "target", "limit", "cursor", "sessionScope");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    static ClosedRecordQuery parse(MultiValueMap<String, String> params) {
        check(params, PARAMETERS);
        String view = params.getFirst("view"), month = params.getFirst("month"), zone = params.getFirst("timeZone");
        String by = params.getFirst("searchBy"), target = params.getFirst("target");
        if (view == null) throw invalid();
        try {
            var selected = View.valueOf(view);
            if ((selected == View.MONTH) != (month != null)
                    || month != null && !month.matches("(?!0000)[0-9]{4}-(0[1-9]|1[0-2])")
                    || zone != null && (selected != View.RECENT_7_DAYS || !ZoneId.getAvailableZoneIds().contains(zone))
                    || selected == View.SEARCH && (by == null || target == null)
                    || selected != View.SEARCH && (by != null || target != null)) throw invalid();
            var searchBy = by == null ? null : SearchBy.valueOf(by);
            if (searchBy == SearchBy.ROUTINE) {
                boolean deload = target.startsWith("deload:");
                target = (deload ? "deload:" : "") + WorkoutSessionRequests.uuid(deload ? target.substring(7) : target);
            }
            if (searchBy == SearchBy.EXERCISE && !target.matches("[a-f0-9]{64}")) throw invalid();
            return new ClosedRecordQuery(selected, month == null ? null : YearMonth.parse(month),
                    zone == null ? null : ZoneId.of(zone), searchBy, target, limit(params), params.getFirst("cursor"), SessionScope.parse(params.getFirst("sessionScope")));
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid();
        }
    }

    private static void check(MultiValueMap<String, String> params, Set<String> keys) {
        if (params.entrySet().stream().anyMatch(e -> !keys.contains(e.getKey()) || e.getValue().size() != 1)) throw invalid();
        String limit = params.getFirst("limit"), cursor = params.getFirst("cursor");
        if (limit != null && !limit.matches("[1-9]|[1-4][0-9]|50")
                || cursor != null && !cursor.matches("[A-Za-z0-9_-]{1,240}")) throw invalid();
    }

    private static int limit(MultiValueMap<String, String> params) {
        String limit = params.getFirst("limit");
        return limit == null ? 20 : Integer.parseInt(limit);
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

    Position position(UUID owner, long generation, Range range) {
        return decode(cursor, context(owner, generation, range));
    }

    String encode(UUID owner, long generation, Range range, Position position) {
        return bookmark(context(owner, generation, range), position);
    }

    private List<?> context(UUID owner, long generation, Range range) {
        return bindScope(List.of("closed-records-v2", owner, generation, view, range, String.valueOf(browserZone),
                String.valueOf(searchBy), String.valueOf(target)), sessionScope);
    }

    private static List<?> bindScope(List<?> base, SessionScope scope) {
        if (scope == SessionScope.ALL) return base;
        var context = new ArrayList<Object>(base);
        context.add(scope);
        return context;
    }

    private static Position decode(String cursor, List<?> context) {
        if (cursor == null) return null;
        try {
            var pieces = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split(" ", -1);
            if (pieces.length != 3) throw invalid();
            var position = new Position(Instant.parse(pieces[0]), UUID.fromString(pieces[1]));
            if (!cursor.equals(bookmark(context, position))) throw invalid();
            return position;
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid();
        }
    }

    private static String bookmark(List<?> context, Position position) {
        // The bookmark is tied to the effective query; SQL still enforces authorization.
        var pair = position.orderAt() + " " + position.id();
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(context.toString().getBytes(StandardCharsets.UTF_8));
            var fingerprint = ENCODER.encodeToString(digest.digest(pair.getBytes(StandardCharsets.US_ASCII)));
            return ENCODER.encodeToString((pair + " " + fingerprint).getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
