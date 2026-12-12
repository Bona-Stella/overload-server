package com.overload.overload_server.statistics;

import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;

import static com.overload.overload_server.statistics.StatisticsQuery.invalid;

final class ActivityQuery {
    enum Kind { WEIGHT, CARDIO, ALL }
    enum GroupBy { EXERCISE, COMBINATION }
    enum Dimension { ALL, EXERCISE, FRONT_BACK, PPL, REGION, MUSCLE }

    static final Set<String> REGIONS = Set.of("CHEST", "BACK", "SHOULDERS", "ARMS", "LEGS", "CORE");
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    enum SessionScope {
        ALL, GENERAL, DELOAD;

        static SessionScope parse(String raw) {
            return value(SessionScope.class, raw, ALL);
        }

        String predicate() {
            return switch (this) {
                case ALL -> "";
                case GENERAL -> " AND ws.deload_period_id IS NULL ";
                case DELOAD -> " AND ws.deload_period_id IS NOT NULL ";
            };
        }
    }

    record Candidates(StatisticsQuery range, Kind kind, GroupBy groupBy, String term, String region, int limit,
                      String cursor, SessionScope sessionScope) {
        Position position(UUID owner, long generation, String normalized) {
            if (cursor == null) return null;
            try {
                var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split(" ", -1);
                if (parts.length != 3 || !parts[1].matches("[a-f0-9]{64}")) throw invalid();
                var position = new Position(Instant.parse(parts[0]), parts[1]);
                if (!cursor.equals(bookmark(owner, generation, normalized, position))) throw invalid();
                return position;
            } catch (IllegalArgumentException | DateTimeException e) {
                throw invalid();
            }
        }

        String bookmark(UUID owner, long generation, String normalized, Position position) {
            String pair = position.at() + " " + position.key();
            var context = new ArrayList<>(Arrays.asList(owner, generation, range, kind, groupBy, region, pair));
            if (sessionScope != SessionScope.ALL) context.add(sessionScope);
            try {
                var digest = MessageDigest.getInstance("SHA-256");
                digest.update(context.toString().getBytes(StandardCharsets.UTF_8));
                return BASE64.encodeToString((pair + " " + BASE64.encodeToString(digest.digest(normalized.getBytes(StandardCharsets.UTF_8))))
                        .getBytes(StandardCharsets.US_ASCII));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
    record Position(Instant at, String key) { }
    record Trend(StatisticsQuery range, Dimension dimension, String target, SessionScope sessionScope) {
        UUID targetId() { return UUID.fromString(target); }
    }

    static Candidates candidates(MultiValueMap<String, String> query) {
        check(query, Set.of("fromDate", "toDateExclusive", "kind", "groupBy", "q", "regionCode", "limit", "cursor", "sessionScope"));
        String from = query.getFirst("fromDate"), to = query.getFirst("toDateExclusive");
        var range = from == null && to == null ? new StatisticsQuery(null, null) : StatisticsQuery.range(from, to);
        String limit = query.getFirst("limit"), cursor = query.getFirst("cursor"), region = query.getFirst("regionCode");
        if (limit != null && !limit.matches("[1-9]|[1-4][0-9]|50")
                || cursor != null && !cursor.matches("[A-Za-z0-9_-]{1,240}")
                || region != null && !REGIONS.contains(region)) throw invalid();
        return new Candidates(range, value(Kind.class, query.getFirst("kind"), Kind.ALL),
                value(GroupBy.class, query.getFirst("groupBy"), GroupBy.EXERCISE), term(query.getFirst("q")), region,
                limit == null ? 20 : Integer.parseInt(limit), cursor,
                SessionScope.parse(query.getFirst("sessionScope")));
    }

    static Trend trend(MultiValueMap<String, String> query) {
        check(query, Set.of("fromDate", "toDateExclusive", "dimension", "target", "sessionScope"));
        var range = StatisticsQuery.range(query.getFirst("fromDate"), query.getFirst("toDateExclusive"));
        var dimension = value(Dimension.class, query.getFirst("dimension"), null);
        String target = query.getFirst("target");
        switch (dimension) {
            case ALL -> { if (target != null) throw invalid(); }
            case EXERCISE, MUSCLE -> target = GrowthQuery.id(target).toString();
            case FRONT_BACK -> requiredCode(target, Set.of("FRONT", "BACK"));
            case PPL -> requiredCode(target, Set.of("PUSH", "PULL", "LEGS"));
            case REGION -> requiredCode(target, REGIONS);
        }
        return new Trend(range, dimension, target, SessionScope.parse(query.getFirst("sessionScope")));
    }

    static String term(String raw) {
        if (raw == null) return "";
        if (raw.indexOf(0) >= 0 || raw.codePointCount(0, raw.length()) > 100) throw invalid();
        return raw.strip();
    }

    private static void requiredCode(String target, Set<String> codes) {
        if (target == null || !codes.contains(target)) throw invalid();
    }

    private static void check(MultiValueMap<String, String> query, Set<String> allowed) {
        if (!allowed.containsAll(query.keySet()) || query.values().stream().anyMatch(v -> v.size() != 1)) throw invalid();
    }

    private static <E extends Enum<E>> E value(Class<E> type, String raw, E fallback) {
        if (raw == null && fallback != null) return fallback;
        if (raw == null) throw invalid();
        try { return Enum.valueOf(type, raw); }
        catch (IllegalArgumentException e) { throw invalid(); }
    }

    private ActivityQuery() { }
}
