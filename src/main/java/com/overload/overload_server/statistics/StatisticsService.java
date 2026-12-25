package com.overload.overload_server.statistics;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import com.overload.overload_server.catalog.CatalogReadService;
import java.util.*;

@Service
@Transactional(transactionManager = "workoutTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class StatisticsService {
    private final StatisticsRepository repository;
    private final PlanningRepository planning;
    private final CatalogReadService catalog;

    StatisticsService(StatisticsRepository repository, PlanningRepository planning, CatalogReadService catalog) {
        this.repository = repository;
        this.planning = planning;
        this.catalog = catalog;
    }

    ActivityResponse.Candidates performed(UUID owner, ActivityQuery.Candidates query) {
        long generation = repository.generation(owner);
        String term = repository.normalizeSearch(query.term());
        var rows = repository.performed(owner, generation, query, term, query.position(owner, generation, term));
        var items = rows.stream().limit(query.limit()).toList();
        String cursor = null;
        if (rows.size() > query.limit()) {
            var last = items.getLast();
            cursor = query.bookmark(owner, generation, term, new ActivityQuery.Position(last.lastPerformedAt(), last.key()));
        }
        return new ActivityResponse.Candidates(owner, Long.toString(generation), query.range(), items, cursor);
    }

    ActivityResponse.Trend trend(UUID owner, ActivityQuery.Trend query) {
        long generation = repository.generation(owner);
        var rows = repository.trend(owner, generation, query);
        var period = query.range();
        var byDate = new HashMap<java.time.LocalDate, StatisticsRepository.DayVolume>();
        long sets = 0;
        java.math.BigDecimal volume = null;
        for (var row : rows) {
            byDate.put(row.date(), row);
            sets = Math.addExact(sets, row.sets());
            if (row.volume() != null) volume = volume == null ? row.volume() : volume.add(row.volume());
        }
        String totalVolume = decimal(volume);
        var days = period.fromDate().datesUntil(period.toDateExclusive()).map(date -> {
            var row = byDate.get(date);
            return row == null ? new ActivityResponse.Day(date, "0", totalVolume == null ? null : "0")
                    : new ActivityResponse.Day(date, Long.toString(row.sets()), decimal(row.volume()));
        }).toList();
        return new ActivityResponse.Trend(owner, Long.toString(generation), period, query.dimension(), query.target(), days,
                new ActivityResponse.Totals(Long.toString(sets), totalVolume));
    }

    record RecordDates(UUID userId, String dataGeneration, List<java.time.LocalDate> dates) { }

    RecordDates deloadRecordDates(UUID owner) {
        long generation = repository.generation(owner);
        return new RecordDates(owner, Long.toString(generation), repository.deloadRecordDates(owner, generation));
    }

    private static String decimal(java.math.BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    ClassifiedSets.Plan weeklyMusclePlan(UUID owner, UUID presetId) {
        long generation = repository.generation(owner);
        var rows = repository.presetPlacements(owner, generation, presetId);
        if (rows.isEmpty()) throw new StatisticsFailure(404, "PRESET_NOT_FOUND");
        var versions = new LinkedHashMap<UUID, String>();
        var sets = new HashMap<UUID, Long>();
        var plannedDays = new HashSet<Integer>();
        for (var row : rows) {
            if (row.day() == null) continue;
            if (row.routineId() == null) throw new StatisticsFailure(409, "PLAN_UNAVAILABLE");
            versions.putIfAbsent(row.routineId(), row.routineVersion());
            if (row.standardExerciseId() != null || row.hasCardio()) plannedDays.add(row.day());
            if (row.standardExerciseId() != null) sets.merge(row.standardExerciseId(), (long) row.setCount(), Math::addExact);
        }
        var counts = ClassifiedSets.count(sets, catalog.classifications(sets.keySet()));
        if (counts.unknown().hasMissingEvidence()) throw new StatisticsFailure(409, "PLAN_CLASSIFICATION_INCOMPLETE");
        var muscles = catalog.muscleDirectory();
        var preset = rows.getFirst();
        return new ClassifiedSets.Plan(owner, Long.toString(generation), presetId, preset.presetVersion(), preset.scheduleVersion(),
                versions.entrySet().stream().map(entry -> new ClassifiedSets.RoutineVersion(entry.getKey(), entry.getValue())).toList(),
                Long.toString(counts.total()), plannedDays.size(), counts.planDimensions(muscles), counts.plannedMuscleSubtotals(muscles));
    }

    // General actuals keep completed deload sets and use the canonical performed-set rows as their source.
    ClassifiedSets.Counts classifiedActualSets(UUID owner, StatisticsQuery period) {
        var sets = repository.classifiedActualSetCounts(owner, repository.generation(owner), period);
        return ClassifiedSets.count(sets, catalog.classifications(sets.keySet()));
    }
    StatisticsOverview overview(UUID owner,StatisticsQuery period) {
        return overview(owner, period, ActivityQuery.SessionScope.ALL);
    }

    StatisticsOverview overview(UUID owner, StatisticsQuery period, ActivityQuery.SessionScope sessionScope) {
        long generation = repository.generation(owner);
        boolean deload = sessionScope == ActivityQuery.SessionScope.DELOAD;
        // Another day of the same week can make up a planned date, so read whole weeks and total only the period.
        var weeks = deload ? period : period.wholeWeeks();
        var range = repository.read(owner, generation, weeks, sessionScope);
        var facts = range.facts().within(period);
        var plan = deload ? planning.deload(owner, generation, period, facts)
                : PlanningCalculator.calculate(owner, generation, period, range.facts(), planning.read(owner, generation, weeks, range));
        var weights=plan.days().stream().filter(d->d.plan()!=null).flatMap(d->d.plan().weightPlacements().stream()
                .map(w->new StatisticsCalculator.PlannedWeight(d.date(),w.standardExerciseId(),w.exerciseName(),w.setCount()))).toList();
        boolean known=plan.unknownDays()==0,verifiable=known&&plan.unverifiableDays()==0;
        boolean week=period.fromDate().getDayOfWeek()==java.time.DayOfWeek.MONDAY&&period.toDateExclusive().equals(period.fromDate().plusDays(7));
        var statistics=StatisticsCalculator.calculate(owner,generation,period,facts,weights).withPlanning(known?"FULL_SCHEDULE_HISTORY":"PARTIAL_SCHEDULE_HISTORY",
                known?plan.knownPlannedDays():null,verifiable&&week&&plan.knownPlannedDays()>0?plan.effective().percent(plan.knownPlannedDays()):null);
        var plannedSets = new HashMap<UUID, Long>();
        for (var weight : weights) plannedSets.merge(weight.standardId(), (long) weight.sets(), Math::addExact);
        var actualSets = new HashMap<UUID, Long>();
        var actualVolumes = new HashMap<UUID, java.math.BigDecimal>();
        for (var set : facts.sets()) {
            actualSets.merge(set.standardId(), 1L, Math::addExact);
            var volume = set.volume();
            if (volume != null) actualVolumes.merge(set.standardId(), volume, java.math.BigDecimal::add);
        }
        var exerciseIds = new HashSet<>(plannedSets.keySet());
        exerciseIds.addAll(actualSets.keySet());
        var classifications = catalog.classifications(exerciseIds);
        var muscles = catalog.muscleDirectory();
        var planned = ClassifiedSets.count(plannedSets, classifications);
        var actual = ClassifiedSets.count(actualSets, classifications, actualVolumes);
        String plannedCardioMs = known ? Long.toString(plan.days().stream().filter(day -> day.plan() != null)
                .flatMap(day -> day.plan().cardioPlacements().stream())
                .mapToLong(placement -> placement.plan().targetSeconds() * 1000L).sum()) : null;
        int completedSessions = facts.sessions().size();
        boolean hasCompletedWorkout = completedSessions > 0 || repository.hasCompletedWorkout(owner, generation);
        // Days before the first registered schedule have no plan. Gaps in a registered schedule remain unknown.
        boolean noPlannedWorkouts = known && plan.knownPlannedDays() == 0;
        return new StatisticsOverview(statistics, verifiable ? plan.effective().decimal() : null, plan.unknownDays(),
                plan.unverifiableDays(), plan.days(), StatisticsCalculator.cardioByKind(facts), StatisticsCalculator.cardioByCategory(facts),
                plannedCardioMs, new ClassifiedSets.PlannedGroups(planned.plannedDimensions(muscles), planned.unknown()),
                new ClassifiedSets.ActualGroups(actual.actualDimensions(muscles), actual.unknown()),
                hasCompletedWorkout, completedSessions, noPlannedWorkouts);
    }
}
