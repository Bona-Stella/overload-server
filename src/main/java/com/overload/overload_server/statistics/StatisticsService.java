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
        long generation=repository.generation(owner);
        var facts=repository.read(owner,generation,period);
        var plan=PlanningCalculator.calculate(owner,generation,period,facts,planning.read(owner,generation,period));
        var weights=plan.days().stream().filter(d->d.plan()!=null).flatMap(d->d.plan().weightPlacements().stream()
                .map(w->new StatisticsCalculator.PlannedWeight(d.date(),w.standardExerciseId(),w.exerciseName(),w.setCount()))).toList();
        boolean known=plan.unknownDays()==0,verifiable=known&&plan.unverifiableDays()==0;
        boolean week=period.fromDate().getDayOfWeek()==java.time.DayOfWeek.MONDAY&&period.toDateExclusive().equals(period.fromDate().plusDays(7));
        var statistics=StatisticsCalculator.calculate(owner,generation,period,facts,weights).withPlanning(known?"FULL_SCHEDULE_HISTORY":"PARTIAL_SCHEDULE_HISTORY",
                known?plan.knownPlannedDays():null,verifiable&&week&&plan.knownPlannedDays()>0?plan.effective().percent(plan.knownPlannedDays()):null);
        return new StatisticsOverview(statistics,verifiable?plan.effective().decimal():null,plan.unknownDays(),plan.unverifiableDays(),plan.days(),StatisticsCalculator.cardioByKind(facts), StatisticsCalculator.cardioByCategory(facts));
    }
}
