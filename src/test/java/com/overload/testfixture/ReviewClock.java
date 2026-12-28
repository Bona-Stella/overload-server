package com.overload.testfixture;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Lets the review seed write records on past days, then runs on the real time. */
final class ReviewClock extends Clock {
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private volatile Instant fixed;

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    @Override public Instant instant() { return fixed == null ? Instant.now() : fixed; }
    void at(LocalDate day, int hour) { at(day.atTime(hour, 0).atZone(ZONE).toInstant()); }
    void at(Instant instant) { fixed = instant; }
    void live() { fixed = null; }
}
