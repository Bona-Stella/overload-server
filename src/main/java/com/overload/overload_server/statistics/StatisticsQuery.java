package com.overload.overload_server.statistics;

import org.springframework.util.MultiValueMap;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Set;

record StatisticsQuery(LocalDate fromDate, LocalDate toDateExclusive) {
    static StatisticsQuery parse(MultiValueMap<String, String> query) {
        if (!Set.of("fromDate", "toDateExclusive", "sessionScope").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1)) throw invalid();
        return range(query.getFirst("fromDate"), query.getFirst("toDateExclusive"));
    }
    static StatisticsQuery range(String fromDate, String toDateExclusive) {
        var from = date(fromDate);
        var to = date(toDateExclusive);
        long days = ChronoUnit.DAYS.between(from, to);
        if (days < 1 || days > 366) throw invalid();
        return new StatisticsQuery(from, to);
    }
    StatisticsQuery wholeWeeks() {
        return new StatisticsQuery(fromDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                toDateExclusive.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)));
    }
    boolean contains(LocalDate date) { return !date.isBefore(fromDate) && date.isBefore(toDateExclusive); }
    private static LocalDate date(String value) {
        if (value == null || !value.matches("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        try { return LocalDate.parse(value); } catch (DateTimeException failure) { throw invalid(); }
    }
    static StatisticsFailure invalid() { return new StatisticsFailure(400, "INVALID_REQUEST"); }
}
