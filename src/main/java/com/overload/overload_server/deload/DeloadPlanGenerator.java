package com.overload.overload_server.deload;

import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import com.overload.overload_server.routine.RoutineRequests;
import com.overload.overload_server.routine.RoutineResponses;
import java.math.*;
import java.time.*;
import java.util.*;
import com.overload.overload_server.deload.DeloadPolicy.Reduction;
import static com.overload.overload_server.deload.DeloadPlan.*;

/** Pure initial generation. Never writes source routines or infers joint mechanics from exercise names. */
final class DeloadPlanGenerator {
    private static final int CARDIO_DECIMAL_SCALE = 6;

    private DeloadPlanGenerator(){}
    private record Candidate(int day,UUID routine,String version,RoutineResponses.Weight weight,Classification classification,int priority){}
    static List<Option> options(Source source, Reduction reduction) {
        var choices = List.of(new Choice(Method.REST, Split.REST, List.of()), new Choice(Method.KEEP, Split.ORIGINAL, List.of()),
                new Choice(Method.THREE, Split.PPL, List.of()), new Choice(Method.THREE, Split.EQUAL, List.of()),
                new Choice(Method.TWO, Split.FRONT_BACK, List.of()), new Choice(Method.TWO, Split.EQUAL, List.of()),
                new Choice(Method.TWO, Split.UPPER_LOWER, List.of()),
                new Choice(Method.FREE, Split.FREE, List.of()));
        return choices.stream().filter(choice -> allowed(source.days().size(), choice)).map(choice -> {
            var generated = generate(source, choice, reduction);
            return new Option(choice.method(), choice.split(), dates(source, choice), generated.ready(), generated.issues());
        }).toList();
    }
    static Generated generate(Source source,Choice choice, Reduction reduction) {
        return generate(source, choice, dates(source, choice), reduction);
    }

    static Generated generate(Source source, Choice choice, List<LocalDate> dates, Reduction reduction) {
        if(!allowed(source.days().size(),choice))throw DeloadPeriodFailure.invalid();
        var issues = new ArrayList<Issue>();
        if(!choice.method().schedulesWorkouts())return new Generated(List.of(),List.of());
        var classes=new HashMap<UUID,Classification>();source.classifications().forEach(c->classes.put(c.id(),c));
        if(choice.method()==Method.KEEP) {
            var plans=new ArrayList<Plan>();
            for(int i=0;i<source.days().size();i++) {
                var day=source.days().get(i);var r=day.routine();var weights=r.weightPlacements().stream()
                    .map(w->reduce(day.weekday(),r.id(),r.version(),w,reduction.weightFactor())).toList();
                var cardio=r.cardioPlacements().stream().map(c->reduceCardio(day.weekday(),r,c,issues,reduction)).filter(Objects::nonNull).toList();
                if(!weights.isEmpty()||!cardio.isEmpty())plans.add(new Plan(r.name(),dates.get(i),weights,cardio,r.tag()));
            }
            return new Generated(List.copyOf(plans),List.copyOf(issues));
        }
        var candidates=new ArrayList<Candidate>();var seen=new HashSet<UUID>();int priority=0,totalExercises=0;long totalSets=0;
        for(var day:source.days())for(var weight:day.routine().weightPlacements()) {
            totalExercises++;totalSets+=weight.setCount();if(!seen.add(weight.standardExerciseId()))continue;
            var classification=classes.get(weight.standardExerciseId());
            if(classification==null||classification.jointType()==null||classification.primary().isEmpty())issues.add(new Issue("CLASSIFICATION_REQUIRED",weight.standardExerciseId()));
            candidates.add(new Candidate(day.weekday(),day.routine().id(),day.routine().version(),weight,classification,priority++));
        }
        if(!issues.isEmpty())return new Generated(List.of(),List.copyOf(issues));
        int count = choice.method() == Method.THREE ? 3 : 2;
        var mainSplits = new HashMap<Integer, String>();
        for (var day : source.days()) {
            if (!day.routine().weightPlacements().isEmpty()) {
                var main = day.routine().weightPlacements().getFirst();
                var split = group(classes.get(main.standardExerciseId()), choice.split());
                if (split != null) mainSplits.put(day.weekday(), split);
            }
        }
        List<String> labels;
        if (choice.split() == Split.EQUAL) {
            labels = count == 3 ? List.of("A", "B", "C") : List.of("A", "B");
        } else {
            var needed = switch (choice.split()) {
                case PPL -> List.of("PUSH", "PULL", "LEGS");
                case UPPER_LOWER -> List.of("UPPER", "LOWER");
                default -> List.of("FRONT", "BACK");
            };
            var classified = new HashSet<String>();
            for (var candidate : candidates) {
                var split = group(candidate.classification(), choice.split());
                if (split != null) classified.add(split);
            }
            if (!classified.containsAll(needed)) issues.add(new Issue("SPLIT_UNAVAILABLE", null));
            var order = new LinkedHashSet<String>();
            for (var day : source.days()) {
                var split = mainSplits.get(day.weekday());
                if (split != null) order.add(split);
            }
            if (choice.split() == Split.PPL && !order.containsAll(needed)) {
                issues.add(new Issue("SPLIT_ORDER_UNRESOLVED", null));
            }
            if (!issues.isEmpty()) return new Generated(List.of(), List.copyOf(issues));
            labels = choice.split() == Split.PPL ? List.copyOf(order) : needed;
        }
        int exerciseCap=Math.min(totalExercises/source.days().size()+(count==3?1:2),count==3?6:7);
        long setCap=Math.max(1,totalSets*7/(10L*source.days().size()));
        var buckets = select(candidates, labels, mainSplits, choice.split(), (int) Math.min(exerciseCap, setCap));
        var priorities = new HashMap<UUID, Integer>();
        for (var candidate : candidates) priorities.put(candidate.weight().standardExerciseId(), candidate.priority());
        var cardioDays=source.days().stream().filter(d->!d.routine().cardioPlacements().isEmpty()).toList();
        var cardioSlots=new ArrayList<Integer>();for(int i=0;i<count;i++)if(!labels.get(i).equals("LEGS"))cardioSlots.add(i);
        int wanted=Math.min(cardioDays.size(),2);if(count==2)wanted=Math.min(cardioDays.size(),2);
        var plans=new ArrayList<Plan>();
        for(int i=0;i<count;i++) {
            var bucket=buckets.get(i);
            var weights=new ArrayList<Weight>();for(var c:bucket)weights.add(reduce(c.day(),c.routine(),c.version(),c.weight(),reduction.weightFactor()));
            long sum=weights.stream().mapToLong(Weight::setCount).sum();
            for(int j=weights.size()-1;sum>setCap&&j>=0;j--) {
                var w=weights.get(j);int remove=(int)Math.min(sum-setCap,w.setCount()-1L);
                if(remove>0){weights.set(j,new Weight(w.sourceWeekday(),w.sourceRoutineId(),w.sourceVersion(),w.original(),w.weightKg(),w.setCount()-remove,w.minReps(),w.maxReps()));sum-=remove;}
            }
            while(sum>setCap&&!weights.isEmpty())sum-=weights.removeLast().setCount();
            weights.sort(Comparator.comparingInt((Weight w) -> jointOrder(classes.get(w.original().standardExerciseId()).jointType()))
                    .thenComparingInt(w -> priorities.get(w.original().standardExerciseId())));
            var cardio=new ArrayList<Cardio>();if(wanted>0&&cardioSlots.subList(0,wanted).contains(i)) {
                var d=cardioDays.getFirst();var c=reduceCardio(d.weekday(),d.routine(),d.routine().cardioPlacements().getFirst(),issues,reduction);if(c!=null)cardio.add(c);
            }
            if(!weights.isEmpty()||!cardio.isEmpty())plans.add(new Plan(labels.get(i),dates.get(i),List.copyOf(weights),List.copyOf(cardio),
                choice.split() == Split.EQUAL ? null : labels.get(i)));
        }
        return new Generated(List.copyOf(plans),List.copyOf(issues));
    }
    static boolean allowed(int n,Choice c) {
        return switch (c.method()) {
            case REST -> c.split() == Split.REST;
            case FREE -> c.split() == Split.FREE;
            case KEEP -> n >= 1 && n <= 7 && c.split() == Split.ORIGINAL;
            case THREE -> n >= 4 && n <= 7 && Set.of(Split.PPL, Split.EQUAL).contains(c.split());
            case TWO -> n >= 3 && n <= 7 && Set.of(Split.FRONT_BACK, Split.UPPER_LOWER, Split.EQUAL).contains(c.split());
        };
    }
    static List<LocalDate> dates(Source source,Choice choice) {
        var proposed=new ArrayList<LocalDate>();
        switch(choice.method()) {
            case FREE, REST -> { }
            case KEEP -> source.days().forEach(d->proposed.add(source.today().plusDays(Math.floorMod(d.weekday()-source.today().getDayOfWeek().getValue(),7))));
            case THREE -> {proposed.add(source.today());proposed.add(source.today().plusDays(2));proposed.add(source.today().plusDays(4));}
            case TWO -> {proposed.add(source.today());proposed.add(source.today().plusDays(3));}
        }
        var result=choice.dates().isEmpty()?proposed:choice.dates();
        if(result.size()!=proposed.size()||new HashSet<>(result).size()!=result.size()||result.stream().anyMatch(d->d.isBefore(source.today())||d.isAfter(source.today().plusDays(6))))throw DeloadPeriodFailure.invalid();
        return List.copyOf(result);
    }
    static Plan reducedRoutine(RoutineResponses.Detail routine, Reduction reduction) {
        var issues = new ArrayList<Issue>();
        var weights = routine.weightPlacements().stream()
            .map(weight -> reduce(null, routine.id(), routine.version(), weight, reduction.weightFactor())).toList();
        var cardio = routine.cardioPlacements().stream()
            .map(placement -> reduceCardio(null, routine, placement, issues, reduction)).filter(Objects::nonNull).toList();
        if ((!issues.isEmpty()) || (weights.isEmpty() && cardio.isEmpty()))
            throw DeloadPeriodFailure.conflict("DELOAD_PLAN_REQUIRES_POLICY");
        return new Plan(routine.name(), null, weights, cardio, routine.tag());
    }

    private static Weight reduce(Integer day,UUID routine,String version,RoutineResponses.Weight w,BigDecimal weightFactor) {
        var original=new BigDecimal(w.approvedWeightKg()==null?w.initialWeightKg():w.approvedWeightKg());var target=original;
        if(w.loadSemantics() != LoadSemantics.ASSISTANCE) {
            int step=w.loadType()==null?1:switch(w.loadType()){case "PLATE","STACK"->5;case "DUMBBELL"->2;default->1;};
            target=original.multiply(weightFactor).divide(BigDecimal.valueOf(step),0,RoundingMode.FLOOR).multiply(BigDecimal.valueOf(step));if(target.signum()==0)target=original;
        }
        int sets=w.setCount()/2+w.setCount()%2;int min=w.minReps(),max=w.maxReps();
        if(w.setCount()%2!=0){min=reps(w.setCount(),min,sets);max=reps(w.setCount(),max,sets);}
        return new Weight(day,routine,version,w,target.stripTrailingZeros().toPlainString(),sets,min,max);
    }
    private static int reps(int sets,int reps,int reduced){return Math.max(1,BigDecimal.valueOf((long)sets*reps).divide(BigDecimal.valueOf(2L*reduced),0,RoundingMode.HALF_UP).intValueExact());}
    private static Cardio reduceCardio(Integer day, RoutineResponses.Detail routine, RoutineResponses.Cardio cardio, List<Issue> issues, Reduction reduction) {
        var plan = cardio.plan();
        var timeFactor = reduction.cardioTimeFactor();
        int seconds = BigDecimal.valueOf(plan.targetSeconds()).multiply(timeFactor)
            .divide(BigDecimal.valueOf(60), 0, RoundingMode.HALF_UP).intValueExact() * 60;
        if (seconds == 0) {
            issues.add(new Issue("CARDIO_TIME_ROUNDS_TO_ZERO", cardio.id()));
            return null;
        }
        var intensity = reducedIntensity(plan.intensity(), reduction.cardioSpeedFactor());
        var target = new RoutineResponses.Plan(plan.kind(), plan.name(), seconds, reducedDistance(plan, seconds, intensity, timeFactor),
                intensity, plan.inclinePercent(), plan.resistance(), plan.activityId(), plan.standardExerciseId(),
                plan.heartRateBpm(), plan.cadence());
        // Apply the same range and exercise-type rules as manual routine and session plans.
        if (RoutineRequests.canonicalCardioPlan(DeloadPeriodRepository.JSON.valueToTree(target)).isEmpty()) {
            issues.add(new Issue("CARDIO_TARGET_OUT_OF_RANGE", cardio.id()));
            return null;
        }
        return new Cardio(day, routine.id(), routine.version(), cardio, target);
    }

    private static RoutineResponses.Intensity reducedIntensity(RoutineResponses.Intensity intensity, BigDecimal speedFactor) {
        if (intensity == null) return null;
        var original = new BigDecimal(intensity.value());
        var reduced = intensity.mode().equals("PACE")
                ? original.divide(speedFactor, CARDIO_DECIMAL_SCALE, RoundingMode.HALF_UP)
                : original.multiply(speedFactor).setScale(1, RoundingMode.HALF_UP);
        return new RoutineResponses.Intensity(intensity.mode(), reduced.stripTrailingZeros().toPlainString());
    }

    private static String reducedDistance(RoutineResponses.Plan plan, int seconds, RoutineResponses.Intensity intensity, BigDecimal timeFactor) {
        if (plan.targetDistanceKm() == null) return null;
        var distance = new BigDecimal(plan.targetDistanceKm());
        if (intensity == null) {
            return distance.multiply(timeFactor).setScale(CARDIO_DECIMAL_SCALE, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        var original = new BigDecimal(plan.intensity().value());
        var reduced = new BigDecimal(intensity.value());
        boolean pace = intensity.mode().equals("PACE");
        var numerator = distance.multiply(BigDecimal.valueOf(seconds)).multiply(pace ? original : reduced);
        var denominator = BigDecimal.valueOf(plan.targetSeconds()).multiply(pace ? reduced : original);
        return numerator.divide(denominator, CARDIO_DECIMAL_SCALE, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
    private static int jointOrder(String joint){return switch(joint){case "COMPOUND"->0;case "ISOLATION"->1;default->2;};}
    private static List<List<Candidate>> select(List<Candidate> candidates, List<String> labels,
                                                 Map<Integer, String> mainSplits, Split split, int capacity) {
        var buckets = new ArrayList<List<Candidate>>();
        for (String ignored : labels) buckets.add(new ArrayList<>());
        var represented = new boolean[labels.size()];
        var remaining = new ArrayList<>(candidates);
        var covered = new HashSet<UUID>();
        while (!remaining.isEmpty()) {
            Candidate best = null;
            int bestSlot = -1;
            int bestOverlap = Integer.MAX_VALUE;
            for (var candidate : remaining) {
                var group = group(candidate.classification(), split);
                int slot = slotFor(candidate, group, labels, buckets, represented, mainSplits, split, capacity);
                if (slot < 0) continue;
                var primary = candidate.classification().primary();
                long overlap = primary.stream().filter(muscle -> covered.contains(muscle.id())).count();
                int rank = overlap == 0 ? 0 : overlap == primary.size() ? 2 : 1;
                // A full duplicate can supply an otherwise unrepresented day or explicit split.
                boolean needed = split == Split.EQUAL ? buckets.get(slot).isEmpty() : group != null && !represented[slot];
                if (rank < bestOverlap && (rank < 2 || needed)) {
                    best = candidate;
                    bestSlot = slot;
                    bestOverlap = rank;
                    if (rank == 0) break;
                }
            }
            if (best == null) break;
            buckets.get(bestSlot).add(best);
            if (group(best.classification(), split) != null) represented[bestSlot] = true;
            for (var muscle : best.classification().primary()) covered.add(muscle.id());
            remaining.remove(best);
        }
        return buckets;
    }

    private static int slotFor(Candidate candidate, String group, List<String> labels, List<List<Candidate>> buckets,
                               boolean[] represented, Map<Integer, String> mainSplits, Split split, int capacity) {
        if (group != null) {
            int slot = labels.indexOf(group);
            return buckets.get(slot).size() < capacity ? slot : -1;
        }
        int preferred = labels.indexOf(mainSplits.getOrDefault(candidate.day(), ""));
        int best = -1;
        for (int slot = 0; slot < labels.size(); slot++) {
            // Preserve a place for the explicit split even when an unclassified candidate ranks first.
            int reserved = split != Split.EQUAL && !represented[slot] ? 1 : 0;
            if (buckets.get(slot).size() >= capacity - reserved) continue;
            if (slot == preferred) return slot;
            if (best < 0 || buckets.get(slot).size() < buckets.get(best).size()) best = slot;
        }
        return best;
    }

    private static String group(Classification classification, Split split) {
        if (classification == null) return null;
        return switch (split) {
            case PPL -> classification.pplSplit();
            case FRONT_BACK -> classification.frontBackSplit();
            case UPPER_LOWER -> switch (classification.pplSplit()) {
                case "PUSH", "PULL" -> "UPPER";
                case "LEGS" -> "LOWER";
                case null, default -> null;
            };
            default -> null;
        };
    }
}
