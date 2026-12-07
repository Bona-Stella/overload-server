package com.overload.overload_server.statistics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class BaselineStatisticsFixture {
    private BaselineStatisticsFixture() { }

    public static StatisticsOverview overview(StatisticsService service, UUID owner, LocalDate from, LocalDate to) {
        return service.overview(owner, new StatisticsQuery(from, to));
    }

    public static Object growth(GrowthService service, UUID owner, UUID exercise) {
        return service.history(owner, exercise, new GrowthQuery("all", "Asia/Seoul", "", 0, null, null));
    }

    public static void review(DailyTrainingReviewService service, UUID owner, long generation, Instant now) {
        for (int i = 0; i < 3; i++) service.review(owner, generation, now);
    }
}
