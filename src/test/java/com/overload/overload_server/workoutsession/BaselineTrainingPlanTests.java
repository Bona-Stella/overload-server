package com.overload.overload_server.workoutsession;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class BaselineTrainingPlanTests {
    private static BaselineTrainingPlan source;

    @BeforeAll static void read() throws IOException {
        source = new BaselineTrainingPlan(BaselineTrainingPlan.SOURCE);
    }

    @Test void referenceHasNinetyOnePastDaysAndAllTwelveRoutines() {
        var plan = source.generate(source.reference);
        var days = plan.days();
        assertThat(days).hasSize(91);
        assertThat(days.getFirst().date()).isEqualTo(plan.today().minusDays(91));
        assertThat(days.getLast().date()).isEqualTo(plan.today().minusDays(1));
        assertThat(days.stream().filter(d -> d.scheduled() != null)).hasSize(78);
        assertThat(days.stream().filter(d -> d.date().getDayOfWeek() == DayOfWeek.SUNDAY))
                .hasSize(13).allMatch(d -> d.scheduled() == null && d.sessions().isEmpty());
        var sessions = days.stream().flatMap(d -> d.sessions().stream()).toList();
        assertThat(sessions.stream().map(BaselineTrainingPlan.Session::routine).distinct()).hasSize(12);
        var last = latest(plan);
        for (var r : source.routines.values()) {
            assertThat(last.get(r.name()).stream().map(BaselineTrainingPlan.Placement::after).map(BaselineTrainingPlan::kg))
                    .containsExactlyElementsOf(r.weights().stream().map(BaselineTrainingPlan.Weight::goal).map(BaselineTrainingPlan::kg).toList());
        }
    }

    @Test void eachDailyRollLeavesNinetyDaysAndCarriesTheEntireOldestPattern() {
        boolean rest = false, multiple = false, assistance = false;
        for (int elapsed = 0; elapsed < 27; elapsed++) {
            var before = source.generate(source.reference.plusDays(elapsed));
            var after = source.generate(before.today().plusDays(1));
            assertThat(after.days().subList(0, 90)).isEqualTo(before.days().subList(1, 91));
            var old = before.days().getFirst();
            var added = after.days().getLast();
            rest |= old.date().getDayOfWeek() == DayOfWeek.SUNDAY;
            multiple |= old.sessions().size() > 1;
            assertThat(added.date().getDayOfWeek()).isEqualTo(old.date().getDayOfWeek());
            assertThat(added.scheduled()).isEqualTo(old.scheduled());
            assertThat(added.sessions()).hasSameSizeAs(old.sessions());
            var latest = latest(before);
            for (int i = 0; i < old.sessions().size(); i++) {
                var oldSession = old.sessions().get(i);
                var newSession = added.sessions().get(i);
                assertThat(newSession.routine()).isEqualTo(oldSession.routine());
                assertThat(List.of(newSession.hour(), newSession.minute(), newSession.cardioCount()))
                        .isEqualTo(List.of(oldSession.hour(), oldSession.minute(), oldSession.cardioCount()));
                for (int j = 0; j < oldSession.weights().size(); j++) {
                    assistance |= source.routines.get(newSession.routine()).weights().get(j).assistance();
                    var original = oldSession.weights().get(j);
                    var changed = newSession.weights().get(j);
                    var approved = latest.get(newSession.routine()).get(j).after();
                    assertThat(changed.before()).isEqualByComparingTo(approved);
                    assertThat(changed.after()).isEqualByComparingTo(approved);
                    assertThat(changed.sets()).hasSameSizeAs(original.sets());
                    for (int k = 0; k < original.sets().size(); k++) {
                        var set = original.sets().get(k);
                        var next = changed.sets().get(k);
                        assertThat(next.weight()).isEqualByComparingTo(approved.add(set.weight().subtract(original.before()))
                                .max(BigDecimal.ZERO).min(new BigDecimal("1000")));
                        assertThat(List.of(next.reps(), next.seconds(), next.restSeconds()))
                                .isEqualTo(List.of(set.reps(), set.seconds(), set.restSeconds()));
                    }
                }
            }
        }
        assertThat(rest && multiple && assistance).isTrue();
    }

    @Test void rebasesAtTwentyEightAndReconstructsSkippedAndDistantDates() {
        var base = source.generate(source.reference);
        var rebased = source.generate(source.reference.plusDays(28));
        assertThat(rebased.rebasedAt()).isEqualTo(source.reference.plusDays(28));
        assertThat(rebased.days()).hasSize(91);
        for (int i = 0; i < 91; i++) {
            var a = base.days().get(i);
            var b = rebased.days().get(i);
            assertThat(b.date()).isEqualTo(a.date().plusDays(28));
            assertThat(b.sessions()).isEqualTo(a.sessions());
        }
        var gap = source.generate(source.reference.plusDays(35));
        assertThat(gap.rebasedAt()).isEqualTo(rebased.rebasedAt());
        assertThat(gap.days().subList(0, 84)).isEqualTo(rebased.days().subList(7, 91));
        for (LocalDate date : List.of(source.reference.plusDays(35), source.reference.plusYears(25), source.reference.minusYears(3))) {
            var plan = source.generate(date);
            assertThat(plan).isEqualTo(source.generate(date));
            assertThat(plan.days().getLast().date()).isEqualTo(date.minusDays(1));
            assertThat(plan.days().stream().flatMap(d -> d.sessions().stream()).flatMap(s -> s.weights().stream())
                    .flatMap(p -> p.sets().stream())).allMatch(s -> s.weight().compareTo(BigDecimal.ZERO) >= 0
                            && s.weight().compareTo(new BigDecimal("1000")) <= 0 && s.weight().scale() <= 6);
        }
    }

    private static Map<String, List<BaselineTrainingPlan.Placement>> latest(BaselineTrainingPlan.Plan plan) {
        var latest = new HashMap<String, List<BaselineTrainingPlan.Placement>>();
        plan.days().forEach(d -> d.sessions().forEach(s -> latest.put(s.routine(), s.weights())));
        return latest;
    }
}
