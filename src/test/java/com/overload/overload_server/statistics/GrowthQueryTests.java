package com.overload.overload_server.statistics;

import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;
import java.time.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class GrowthQueryTests {
    @Test void calendarMonthsClampLeapDaysAndUseTheRequestedLocalDate(){
        var query=new GrowthQuery("1","Asia/Seoul","",0,null,null);
        var range=query.range(Instant.parse("2024-03-30T15:00:00Z"));
        assertThat(range.fromDate()).isEqualTo(LocalDate.of(2024,2,29));assertThat(range.toDateExclusive()).isEqualTo(LocalDate.of(2024,4,1));
        assertThat(new GrowthQuery("6","UTC","",0,null,null).range(Instant.parse("2026-11-02T00:00:00Z")).fromDate()).isEqualTo(LocalDate.of(2026,5,2));
        assertThat(new GrowthQuery("all","UTC","",0,null,null).range(Instant.EPOCH).fromDate()).isNull();
    }
    @Test void queryRejectsForgedScopeDuplicatePeriodUnknownZoneAndOverflow(){
        var values=new LinkedMultiValueMap<String,String>();values.add("period","3");values.add("timeZone","UTC");
        assertThat(GrowthQuery.parse(values,true).offset()).isZero();
        for(String[] pair:new String[][]{{"userId","fake"},{"period","1"},{"offset","01"},{"offset","2147483647"},{"q","x".repeat(101)}}){
            var copy=new LinkedMultiValueMap<>(values);copy.add(pair[0],pair[1]);assertThatThrownBy(()->GrowthQuery.parse(copy,true)).isInstanceOf(StatisticsFailure.class);
        }
        values.set("timeZone","wrong");assertThatThrownBy(()->GrowthQuery.parse(values,true)).isInstanceOf(StatisticsFailure.class);
        assertThatThrownBy(()->GrowthQuery.id("1-1-1-1-1")).isInstanceOf(StatisticsFailure.class);
    }
    @Test void historyCursorIsBoundToAccountGenerationExercisePeriodAndRange() {
        UUID owner = UUID.randomUUID(), exercise = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T00:00:00Z");
        var query = new GrowthQuery("1", "UTC", "", 0, null, null);
        var position = new GrowthQuery.Position(now, UUID.randomUUID());
        var range = query.range(now);
        String cursor = query.bookmark(owner, 0, exercise, range, position);
        var page = new GrowthQuery("1", "UTC", "", 0, null, cursor);
        assertThat(page.position(owner, 0, exercise, range)).isEqualTo(position);
        assertThatThrownBy(() -> page.position(owner, 1, exercise, range)).isInstanceOf(StatisticsFailure.class);
        assertThatThrownBy(() -> page.position(UUID.randomUUID(), 0, exercise, range)).isInstanceOf(StatisticsFailure.class);
        assertThatThrownBy(() -> page.position(owner, 0, UUID.randomUUID(), range)).isInstanceOf(StatisticsFailure.class);
        assertThatThrownBy(() -> page.position(owner, 0, exercise, page.range(now.plus(Duration.ofDays(1))))).isInstanceOf(StatisticsFailure.class);
    }
}
