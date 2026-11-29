package com.overload.overload_server.workoutsession;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import com.overload.overload_server.routine.RoutineRepository.ApprovalScope;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

/** Pure domain evaluation plus scoped historical evidence lookup. Never changes approval or performance. */
@Service
public class WorkoutAssessment {
    public static final String RULE_VERSION="task009-completion-v2";
    private final WorkoutBenchmarks benchmarks;
    private final WorkoutSnapshotRepository records;

    WorkoutAssessment(WorkoutBenchmarks benchmarks,WorkoutSnapshotRepository records) {
        this.benchmarks=benchmarks;this.records=records;
    }

    public record Context(UUID routineId,UUID sourcePlacementId,UUID standardExerciseId,UUID manufacturerId,String loadType,int plannedSetCount,
            int minReps,int maxReps,String approvedWeightKg,String unit) { }
    public record Benchmark(UUID sessionId,String sessionVersion,Instant endedAt,List<UUID> performedSetIds,
            List<Integer> reps,String repsSum,String ruleVersion) { }
    public record ExerciseResult(UUID sessionExerciseId,boolean eligible,List<String> reasonCodes,Context comparisonContext,
            List<UUID> evaluatedPerformedSetIds,List<Integer> evaluatedReps,String repsSum,
            Benchmark benchmarkEvidence,String advice,String adviceReason) { }
    public record Result(int schemaVersion,String ruleVersion,Instant assessedAt,String sessionVersion,
            Boolean overallWeightPlanComplete,List<ExerciseResult> exercises,List<PendingApproval> pendingApprovals) { }
    public record Combination(UUID standardExerciseId,UUID manufacturerId,String loadType) { }
    public record PendingApproval(UUID sessionExerciseId,List<UUID> requestIds,UUID sourcePlacementId,Combination combination,UUID approvalEventId) { }
    record Evaluation(Boolean complete,List<ExerciseResult> exercises) { }

    Result assess(WorkoutSession session,Instant assessedAt,ApprovalScope scope) {
        if(session.deload()) {
            var all=records.sets(session.id);var results=new ArrayList<ExerciseResult>();
            for(var w:InitialPlan.read(session.initialPlan).weightExercises()){var actual=all.stream().filter(v->v.deletedAt==null&&v.exerciseId.equals(w.sessionExerciseId())).toList();results.add(new ExerciseResult(w.sessionExerciseId(),false,List.of("DELOAD_SESSION"),null,actual.stream().map(v->v.id).toList(),actual.stream().map(v->v.reps).toList(),Long.toString(actual.stream().mapToLong(v->v.reps).sum()),null,"UNAVAILABLE","DELOAD_SESSION"));}
            return new Result(2,"deload-record-only-v1",assessedAt,Long.toString(session.version),null,List.copyOf(results),List.of());
        }
        var initial=InitialPlan.read(session.initialPlan);
        var applied=JSON.readValue(session.appliedPlan,Plan.class);
        var current=evaluate(initial,applied,records.sets(session.id),true,session.originalCombinationChanged);
        var evidence=benchmarks.find(session,current.exercises().stream().filter(ExerciseResult::eligible)
                .map(ExerciseResult::comparisonContext).toList());
        var exercises=current.exercises().stream().map(item->new ExerciseResult(item.sessionExerciseId(),item.eligible(),
                item.reasonCodes(),item.comparisonContext(),item.evaluatedPerformedSetIds(),item.evaluatedReps(),item.repsSum(),
                item.eligible()?evidence.get(item.comparisonContext()):null,item.advice(),item.adviceReason())).toList();
        var requests=records.approvals(session.id).stream().filter(r->r.status.equals("PENDING"))
                .collect(Collectors.groupingBy(r->r.exerciseId,Collectors.mapping(r->r.id,Collectors.toList())));
        var pending=new ArrayList<PendingApproval>();
        for(var original:initial.weightExercises()) {
            var ids=requests.get(original.sessionExerciseId());
            if(ids!=null && scope!=null && scope.matchesCombination(original.sourcePlacementId(),original.standardExerciseId(),original.manufacturerId(),original.loadType()) && sameCombination(original,applied)) {
                pending.add(new PendingApproval(original.sessionExerciseId(),List.copyOf(ids),original.sourcePlacementId(),
                        combination(original),scope.approvalEventId(original.sourcePlacementId())));
            }
        }
        return new Result(2,RULE_VERSION,assessedAt,Long.toString(session.version),current.complete(),exercises,List.copyOf(pending));
    }

    static Combination combination(InitialPlan.Weight original) {
        return new Combination(original.standardExerciseId(),original.manufacturerId(),original.loadType());
    }

    static boolean sameCombination(InitialPlan.Weight original,Plan applied) {
        return applied.weightExercises().stream().anyMatch(plan->plan.sessionExerciseId().equals(original.sessionExerciseId())
                && Objects.equals(plan.manufacturerId(),original.manufacturerId()) && Objects.equals(plan.loadType(),original.loadType()));
    }

    static boolean combinationChanged(InitialPlan initial,Plan applied,List<Exercise> exercises) {
        var originals=initial.weightExercises().stream().map(InitialPlan.Weight::sessionExerciseId).collect(Collectors.toSet());
        var identities=exercises.stream().filter(e->e.kind().equals("WEIGHT")).collect(Collectors.toMap(Exercise::id,Exercise::standardExerciseId));
        boolean removed=initial.weightExercises().stream().anyMatch(w->applied.weightExercises().stream().noneMatch(p->p.sessionExerciseId().equals(w.sessionExerciseId())));
        boolean added=applied.weightExercises().stream().anyMatch(p->!originals.contains(p.sessionExerciseId()));
        return removed&&added || initial.weightExercises().stream().anyMatch(w->applied.weightExercises().stream().anyMatch(p->
                p.sessionExerciseId().equals(w.sessionExerciseId()) && (!Objects.equals(p.manufacturerId(),w.manufacturerId())
                || !Objects.equals(p.loadType(),w.loadType()) || !Objects.equals(identities.get(w.sessionExerciseId()),w.standardExerciseId()))));
    }

    /** Active exercise guidance uses the same facts/range rules, without claiming whole-plan completion. */
    Result progress(WorkoutSession session,Instant assessedAt) {
        var current=evaluate(InitialPlan.read(session.initialPlan),JSON.readValue(session.appliedPlan,Plan.class),records.sets(session.id),false,session.originalCombinationChanged);
        return new Result(2,RULE_VERSION,assessedAt,Long.toString(session.version),current.complete(),current.exercises(),List.of());
    }

    public record ReviewSet(UUID performedSetId,int ordinal,int reps,boolean contributes) { }
    public record ReviewExercise(UUID sessionExerciseId,String advice,List<String> reasonCodes,String referenceWeightKg,
            int plannedSetCount,int completedSetCount,int minReps,int maxReps,boolean incomplete,List<ReviewSet> sets) { }
    public record WeightReview(int schemaVersion,String ruleVersion,String sessionVersion,Instant assessedAt,List<ReviewExercise> exercises) { }

    /** User-facing post-workout guidance is independent of official benchmark eligibility. */
    WeightReview weightReview(WorkoutSession session,Instant assessedAt) {
        return review(InitialPlan.read(session.initialPlan),JSON.readValue(session.appliedPlan,Plan.class),
                records.sets(session.id),Long.toString(session.version),assessedAt);
    }
    static WeightReview review(InitialPlan initial,Plan applied,List<PerformedSet> stored,String version,Instant at) {
        var evaluation=evaluate(initial,applied,stored,false,false);
        var items=new ArrayList<ReviewExercise>();
        for(var original:initial.weightExercises()) {
            var facts=stored.stream().filter(s->s.deletedAt==null&&s.exerciseId.equals(original.sessionExerciseId()))
                    .sorted(Comparator.comparingInt((PerformedSet s)->s.ordinal).thenComparing(s->s.id.toString())).toList();
            var selected=facts.stream().limit(original.setCount()).toList();
            var basis=evaluation.exercises().stream().filter(e->e.sessionExerciseId().equals(original.sessionExerciseId())).findFirst().orElseThrow();
            var reasons=new ArrayList<>(basis.reasonCodes().stream().filter(r->!r.equals("INSUFFICIENT_PERFORMED_SETS")).toList());
            if(selected.isEmpty())reasons.add("NO_PERFORMED_SETS");
            boolean incomplete=facts.size()<original.setCount();
            String advice="UNAVAILABLE";
            if(reasons.isEmpty()) {
                if(incomplete||selected.stream().anyMatch(f->f.reps<original.minReps()))advice="DECREASE";
                else if(selected.stream().allMatch(f->f.reps>=original.maxReps()))advice="INCREASE";
                else advice="MAINTAIN";
            }
            var direction=advice;
            var selectedIds=selected.stream().map(f->f.id).collect(Collectors.toSet());
            var values=facts.stream().map(f->new ReviewSet(f.id,f.ordinal,f.reps,selectedIds.contains(f.id)
                    &&(direction.equals("INCREASE")||direction.equals("DECREASE")&&f.reps<original.minReps()))).toList();
            String reference=reasons.isEmpty()?decimal(selected.getFirst().approvedWeight):null;
            items.add(new ReviewExercise(original.sessionExerciseId(),advice,List.copyOf(reasons),reference,
                    original.setCount(),facts.size(),original.minReps(),original.maxReps(),incomplete,values));
        }
        return new WeightReview(1,"workout-weight-review-v1",version,at,List.copyOf(items));
    }

    static Evaluation evaluate(InitialPlan initial,Plan applied,List<PerformedSet> stored,boolean requireWholePlan,boolean combinationChanged) {
        var valid=new HashMap<UUID,List<PerformedSet>>();
        for (var set:stored) if (set.deletedAt==null) valid.computeIfAbsent(set.exerciseId,ignored->new ArrayList<>()).add(set);
        valid.values().forEach(list->list.sort(Comparator.comparingInt((PerformedSet s)->s.ordinal).thenComparing(s->s.id.toString())));
        Boolean complete=initial.weightExercises().isEmpty()?null:initial.weightExercises().stream()
                .allMatch(item->valid.getOrDefault(item.sessionExerciseId(),List.of()).size()>=item.setCount());
        var plans=new HashMap<UUID,WeightPlan>();applied.weightExercises().forEach(p->plans.put(p.sessionExerciseId(),p));
        var results=new ArrayList<ExerciseResult>();
        for (var original:initial.weightExercises()) {
            var reasons=new LinkedHashSet<String>();
            if (combinationChanged) reasons.add("SESSION_COMBINATION_CHANGED");
            if (requireWholePlan&&!Boolean.TRUE.equals(complete)) reasons.add("INCOMPLETE_INITIAL_WEIGHT_PLAN");
            var plan=plans.get(original.sessionExerciseId());
            if (plan==null) reasons.add("INITIAL_EXERCISE_REMOVED");
            else {
                if (plan.setCount()!=original.setCount()) reasons.add("SET_COUNT_MISMATCH");
                if (plan.minReps()!=original.minReps()||plan.maxReps()!=original.maxReps()) reasons.add("COMPARISON_CONTEXT_MISMATCH");
            }
            // First choose N surviving facts. Never skip a temporary or unresolved fact to obtain eligibility.
            var selected=valid.getOrDefault(original.sessionExerciseId(),List.of()).stream().limit(original.setCount()).toList();
            if (selected.size()<original.setCount()) reasons.add("INSUFFICIENT_PERFORMED_SETS");
            BigDecimal weight=null;
            for (var set:selected) {
                var actualWeight="BODYWEIGHT".equals(set.loadType) && set.bodyweightLoad!=null
                        ? new BigDecimal(JSON.readValue(set.bodyweightLoad,BodyweightLoad.class).additionalWeightKg()) : set.weight;
                if (!Objects.equals(original.manufacturerId(),set.manufacturerId) || !Objects.equals(original.loadType(),set.loadType)) reasons.add("COMPARISON_CONTEXT_MISMATCH");
                if (set.contextKind.equals("TODAY_ONLY")) reasons.add("TEMPORARY_WEIGHT");
                if (!Set.of("INITIAL_APPROVED","APPLIED").contains(set.approvalState)||set.approvedWeight==null) reasons.add("NO_APPROVED_CONTEXT");
                else if (actualWeight.compareTo(set.approvedWeight)!=0) reasons.add("MIXED_WEIGHT");
                if (weight!=null&&weight.compareTo(actualWeight)!=0) reasons.add("MIXED_WEIGHT");
                weight=actualWeight;
            }
            boolean eligible=reasons.isEmpty();
            var reps=selected.stream().map(s->s.reps).toList();
            String advice="UNAVAILABLE",adviceReason="INELIGIBLE";
            if (eligible) {
                if (reps.stream().anyMatch(r->r<original.minReps())) { advice="DECREASE";adviceReason="BELOW_MIN_REPS"; }
                else if (reps.stream().allMatch(r->r>=original.maxReps())) { advice="INCREASE";adviceReason="ALL_AT_OR_ABOVE_MAX_REPS"; }
                else { advice="MAINTAIN";adviceReason="TARGET_NOT_EXCEEDED_BY_ALL_SETS"; }
            }
            Context context=eligible?new Context(initial.routineId(),original.sourcePlacementId(),original.standardExerciseId(),original.manufacturerId(),original.loadType(),
                    original.setCount(),original.minReps(),original.maxReps(),decimal(weight),"KG"):null;
            results.add(new ExerciseResult(original.sessionExerciseId(),eligible,List.copyOf(reasons),context,
                    selected.stream().map(s->s.id).toList(),reps,Long.toString(reps.stream().mapToLong(Integer::longValue).sum()),null,advice,adviceReason));
        }
        return new Evaluation(complete,List.copyOf(results));
    }
}
