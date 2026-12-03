package com.overload.overload_server.statistics;

import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

record GrowthQuery(String period, String timeZone, String search, int offset, String groupCode, String cursor) {
    private static final Set<String> SEARCH_FIELDS = Set.of("period", "timeZone", "q", "groupCode", "offset");
    private static final Set<String> HISTORY_FIELDS = Set.of("period", "timeZone", "cursor");
    private static final Set<String> GROUPS = Set.of("CHEST", "BACK", "SHOULDERS", "ARMS", "LEGS", "CORE", "CARDIO", "OTHER");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    static GrowthQuery parse(MultiValueMap<String, String> values, boolean search) {
        if (!(search ? SEARCH_FIELDS : HISTORY_FIELDS).containsAll(values.keySet())
                || values.values().stream().anyMatch(v -> v.size() != 1)) throw StatisticsQuery.invalid();
        String period = values.getFirst("period"), zone = values.getFirst("timeZone");
        if (!Set.of("1", "3", "6", "all").contains(period == null ? "" : period)
                || zone == null || !ZoneId.getAvailableZoneIds().contains(zone)) throw StatisticsQuery.invalid();
        String raw = values.getFirst("offset"), group = values.getFirst("groupCode"), cursor = values.getFirst("cursor");
        int offset = 0;
        if (raw != null) {
            if (!raw.matches("0|[1-9][0-9]{0,9}")) throw StatisticsQuery.invalid();
            try {
                offset = Integer.parseInt(raw);
            } catch (NumberFormatException failure) {
                throw StatisticsQuery.invalid();
            }
            if (offset > Integer.MAX_VALUE - 50) throw StatisticsQuery.invalid();
        }
        if (group != null && !GROUPS.contains(group) || cursor != null && !cursor.matches("[A-Za-z0-9_-]{1,240}"))
            throw StatisticsQuery.invalid();
        return new GrowthQuery(period, zone, ActivityQuery.term(values.getFirst("q")), offset, group, cursor);
    }

    Range range(Instant now) {
        ZoneId zone = ZoneId.of(timeZone);
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate from = period.equals("all") ? null : today.minusMonths(Integer.parseInt(period));
        return new Range(from, today.plusDays(1), timeZone);
    }

    record Range(LocalDate fromDate, LocalDate toDateExclusive, String timeZone) {
        Timestamp since() {
            return fromDate == null ? null : Timestamp.from(fromDate.atStartOfDay(ZoneId.of(timeZone)).toInstant());
        }

        Timestamp until() {
            return Timestamp.from(toDateExclusive.atStartOfDay(ZoneId.of(timeZone)).toInstant());
        }
    }

    record Position(Instant at, UUID id) { }

    Position position(UUID owner, long generation, UUID standard, Range range) {
        if (cursor == null) return null;
        try {
            var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split(" ", -1);
            if (parts.length != 3) throw StatisticsQuery.invalid();
            var position = new Position(Instant.parse(parts[0]), id(parts[1]));
            if (!cursor.equals(bookmark(owner, generation, standard, range, position))) throw StatisticsQuery.invalid();
            return position;
        } catch (IllegalArgumentException | DateTimeException failure) {
            throw StatisticsQuery.invalid();
        }
    }

    String bookmark(UUID owner, long generation, UUID standard, Range range, Position position) {
        String pair = position.at() + " " + position.id();
        var context = List.of(owner, generation, standard, period, range, pair);
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(context.toString().getBytes(StandardCharsets.UTF_8));
            return ENCODER.encodeToString((pair + " " + ENCODER.encodeToString(digest)).getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static UUID id(String raw) {
        if (raw == null || !raw.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
            throw StatisticsQuery.invalid();
        return UUID.fromString(raw);
    }
}
