package com.overload.overload_server.deload;

import com.overload.overload_server.routine.RoutineResponses;
import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static com.overload.overload_server.deload.DeloadPlan.*;
import static org.assertj.core.api.Assertions.*;

class DeloadPlanGeneratorTests {
    final UUID owner=UUID.randomUUID();final LocalDate today=LocalDate.of(2026,11,8);
    RoutineResponses.Weight weight(String load,String initial,String approved,int sets,int min,int max) {
        return new RoutineResponses.Weight(UUID.randomUUID(),UUID.randomUUID(),"fixture",null,load,sets,min,max,initial,approved,null);
    }
    RoutineResponses.Cardio cardio(int seconds,String speed) {return new RoutineResponses.Cardio(UUID.randomUUID(),new RoutineResponses.Plan("TREADMILL","run",seconds,null,speed==null?null:new RoutineResponses.Intensity("SPEED",speed),null,null),null);}
    Day day(int weekday,List<RoutineResponses.Weight> weights,List<RoutineResponses.Cardio> cardio) {
        return new Day(weekday,new RoutineResponses.Detail(owner,"0",UUID.randomUUID(),"3","source",weights,cardio));
    }
    Classification classification(RoutineResponses.Weight w,String joint,String group,String name) {return classification(w, joint, group, name, null, null); }
    Classification classification(RoutineResponses.Weight w, String joint, String group, String name, String ppl, String frontBack) {
        return new Classification(w.standardExerciseId(), w.exerciseName(), joint, List.of(new Muscle(UUID.randomUUID(), group, name)), ppl, frontBack);
    }
    Source source(List<Day> days,List<Classification> classes) {return new Source(owner,"0","Asia/Seoul",today,UUID.randomUUID(),"2",days,classes,null);}
    Generated generate(Source s,Method m,Split split) {return DeloadPlanGenerator.generate(s,new Choice(m,split,List.of()),DeloadPolicy.DEFAULT.reduction());}
    Weight keep(RoutineResponses.Weight w) {return generate(source(List.of(day(1,List.of(w),List.of())),List.of()),Method.KEEP,Split.ORIGINAL).plans().getFirst().weights().getFirst();}
    @Test void supportedMethodsFollowOriginalFrequencyWithoutMinimumTrainingGate() {
        for(int n=0;n<=7;n++) {
            var days=new ArrayList<Day>();for(int d=1;d<=n;d++)days.add(day(d,List.of(),List.of()));
            var methods=DeloadPlanGenerator.options(source(days,List.of()),DeloadPolicy.DEFAULT.reduction()).stream().map(Option::method).distinct().toList();
            assertThat(methods).contains(Method.FREE,Method.REST);assertThat(methods.contains(Method.KEEP)).isEqualTo(n>0);
            assertThat(methods.contains(Method.THREE)).isEqualTo(n>=4);assertThat(methods.contains(Method.TWO)).isEqualTo(n>=3);
        }
        assertThat(generate(source(List.of(),List.of()),Method.REST,Split.REST).plans()).isEmpty();
        var empty=source(List.of(),List.of());
        assertThat(generate(empty,Method.FREE,Split.FREE).plans()).isEmpty();
        assertThatThrownBy(()->DeloadPlanGenerator.generate(empty,new Choice(Method.FREE,Split.FREE,List.of(today)),DeloadPolicy.DEFAULT.reduction()))
            .isInstanceOf(DeloadPeriodFailure.class);
        assertThat(DeloadPlanGenerator.allowed(0,new Choice(Method.FREE,Split.REST,List.of()))).isFalse();
    }
    @Test void sevenDaySourceUsesTheSameKeepAndCompressedPlanning() {
        var weights = List.of(weight("PLATE","50",null,4,6,10), weight("STACK","50",null,4,6,10),
                weight("DUMBBELL","50",null,4,6,10));
        var classes = List.of(classification(weights.get(0),"COMPOUND","CHEST","push","PUSH","FRONT"),
                classification(weights.get(1),"COMPOUND","BACK","pull","PULL","BACK"),
                classification(weights.get(2),"COMPOUND","LEGS","legs","LEGS","FRONT"));
        var days = new ArrayList<Day>();
        for (int i = 0; i < 7; i++) days.add(day(i + 1, List.of(weights.get(i % 3)), List.of()));
        var source = source(days, classes);
        var keep = generate(source, Method.KEEP, Split.ORIGINAL);
        assertThat(keep.plans()).extracting(Plan::date).containsExactlyInAnyOrder(
                today, today.plusDays(1), today.plusDays(2), today.plusDays(3), today.plusDays(4), today.plusDays(5), today.plusDays(6));
        assertThat(generate(source, Method.THREE, Split.PPL).plans()).extracting(Plan::label).containsExactly("PUSH", "PULL", "LEGS");
        assertThat(generate(source, Method.TWO, Split.FRONT_BACK).plans()).extracting(Plan::label).containsExactly("FRONT", "BACK");
        assertThat(generate(source, Method.REST, Split.REST).plans()).isEmpty();
    }
    @Test void equipmentStepsApprovedPrioritySmallWeightsAndBodyweight() {
        assertThat(keep(weight("PLATE","100","80",4,6,10)).weightKg()).isEqualTo("65");
        assertThat(keep(weight("STACK","55",null,4,6,10)).weightKg()).isEqualTo("45");
        assertThat(keep(weight("DUMBBELL","10",null,4,6,10)).weightKg()).isEqualTo("8");
        assertThat(keep(weight(null,"9",null,4,6,10)).weightKg()).isEqualTo("7");
        assertThat(keep(weight("PLATE","2.5",null,4,6,10)).weightKg()).isEqualTo("2.5");
        assertThat(keep(weight("BODYWEIGHT","0",null,4,6,10)).weightKg()).isEqualTo("0");
        assertThat(keep(weight("BODYWEIGHT","12.25","10",4,6,10)).weightKg()).isEqualTo("8");
        assertThat(keep(weight("BODYWEIGHT","1",null,4,6,10)).weightKg()).isEqualTo("1");
    }
    @Test void assistanceKeepsApprovedOrInitialKgAndStillAdjustsSetsAndReps() {
        for (String approved : Arrays.asList(null, "40", "0")) {
            var source = new RoutineResponses.Weight(UUID.randomUUID(), UUID.randomUUID(), "assist", null,
                    "STACK", 3, 6, 10, "55", approved, null, LoadSemantics.ASSISTANCE);
            var plan = keep(source);
            assertThat(plan.weightKg()).isEqualTo(approved == null ? "55" : approved);
            assertThat(plan.setCount()).isEqualTo(2);
            assertThat(plan.minReps()).isEqualTo(5);
        }
    }
    @Test void oddSetsAdjustEachRepBoundaryHalfUpAndEvenSetsPreserveRanges() {
        var odd=keep(weight(null,"50",null,3,6,10));assertThat(odd.setCount()).isEqualTo(2);assertThat(odd.minReps()).isEqualTo(5);assertThat(odd.maxReps()).isEqualTo(8);
        var five=keep(weight(null,"50",null,5,10,10));assertThat(five.setCount()).isEqualTo(3);assertThat(five.minReps()).isEqualTo(8);
        var one=keep(weight(null,"50",null,1,1,1));assertThat(one.setCount()).isEqualTo(1);assertThat(one.minReps()).isEqualTo(1);
        var even=keep(weight(null,"50",null,4,6,10));assertThat(even.setCount()).isEqualTo(2);assertThat(even.minReps()).isEqualTo(6);assertThat(even.maxReps()).isEqualTo(10);
        assertThat(keep(weight(null,"50",null,Integer.MAX_VALUE,10,10)).setCount()).isEqualTo(1073741824);
    }
    @Test void keepUsesOriginalWeekdaysAndRetainsAllCardioPlacements() {
        var s=source(List.of(day(1,List.of(),List.of(cardio(2100,"10"),cardio(2700,null))),day(5,List.of(weight(null,"50",null,2,8,12)),List.of())),List.of());
        var g=generate(s,Method.KEEP,Split.ORIGINAL);assertThat(g.ready()).isTrue();assertThat(g.plans()).hasSize(2);
        assertThat(g.plans().getFirst().date()).isEqualTo(today.plusDays(1));var cardio=g.plans().getFirst().cardio();assertThat(cardio).hasSize(2);
        assertThat(cardio.getFirst().target().targetSeconds()).isEqualTo(1080);assertThat(cardio.getFirst().target().intensity().value()).isEqualTo("8.5");assertThat(cardio.get(1).target().targetSeconds()).isEqualTo(1380);
        assertThat(s.days().getFirst().routine().cardioPlacements().getFirst().plan().targetSeconds()).isEqualTo(2100);
    }
    Source four(List<RoutineResponses.Weight> weights,List<Classification> classes,int cardioDays) {
        var days=new ArrayList<Day>();for(int d=1;d<=4;d++)days.add(day(d,List.of(weights.get((d-1)%weights.size())),d<=cardioDays?List.of(cardio(2400,"8")):List.of()));return source(days,classes);
    }
    @Test void pplOrderFollowsFirstMainAppearanceAndNeverDuplicatesWeightAcrossDates() {
        var pull=weight(null,"50",null,4,6,10);var legs=weight(null,"50",null,4,6,10);var push=weight(null,"50",null,4,6,10);
        var s=four(List.of(pull,legs,push),List.of(classification(pull,"COMPOUND","CHEST","전면삼각근","PULL","BACK"),classification(legs,"COMPOUND","BACK","광배근","LEGS","BACK"),classification(push,"COMPOUND","LEGS","대퇴사두근","PUSH","FRONT")),3);
        var g=generate(s,Method.THREE,Split.PPL);assertThat(g.ready()).isTrue();assertThat(g.plans().stream().map(Plan::label)).containsExactly("PULL","LEGS","PUSH");
        assertThat(g.plans().stream().mapToInt(p->p.weights().size()).sum()).isEqualTo(3);assertThat(g.plans().get(1).cardio()).isEmpty();assertThat(g.plans().getFirst().cardio()).hasSize(1);assertThat(g.plans().get(2).cardio()).hasSize(1);
        assertThat(g.plans().stream().map(Plan::date)).containsExactly(today,today.plusDays(2),today.plusDays(4));
    }
    @Test void equalRoundRobinAndFrontBackAndFirstCardioSelection() {
        var front=weight(null,"50",null,4,6,10);var back=weight(null,"50",null,4,6,10);
        var s=four(List.of(front,back),List.of(classification(front,"COMPOUND","BACK","광배근","PUSH","FRONT"),classification(back,"COMPOUND","CHEST","대흉근","PULL","BACK")),1);
        var g=generate(s,Method.TWO,Split.FRONT_BACK);assertThat(g.ready()).isTrue();assertThat(g.plans().stream().map(Plan::label)).containsExactly("FRONT","BACK");assertThat(g.plans().getFirst().cardio()).hasSize(1);assertThat(g.plans().get(1).cardio()).isEmpty();
        var equal=generate(s,Method.THREE,Split.EQUAL);assertThat(equal.plans().getFirst().cardio()).hasSize(1);assertThat(equal.plans().get(1).weights().getFirst().original().id()).isEqualTo(back.id());
        assertThat(generate(s,Method.THREE,Split.PPL).issues()).extracting(Issue::code).contains("SPLIT_UNAVAILABLE");
    }
    @Test void unknownClassificationHoldsOnlyCompressedOptionsAndRestRemainsAvailable() {
        var w=weight(null,"50",null,4,6,10);var s=four(List.of(w),List.of(),0);
        assertThat(generate(s,Method.THREE,Split.EQUAL).issues()).extracting(Issue::code).contains("CLASSIFICATION_REQUIRED");
        assertThat(generate(s,Method.KEEP,Split.ORIGINAL).ready()).isTrue();assertThat(generate(s,Method.REST,Split.REST).ready()).isTrue();
        var c=classification(w,"COMPOUND","SHOULDERS","미분류 어깨");s=four(List.of(w),List.of(c),0);
        assertThat(generate(s,Method.TWO,Split.EQUAL).ready()).isTrue();assertThat(generate(s,Method.TWO,Split.FRONT_BACK).ready()).isFalse();
    }
    @Test void multiPrimaryCoverageKeepsEarliestMainThenSortsCompoundBeforeIsolation() {
        var a=weight(null,"50",null,2,8,10);var b=weight(null,"50",null,2,8,10);var c=weight(null,"50",null,2,8,10);var d=weight(null,"50",null,2,8,10);
        var ma=new Muscle(UUID.randomUUID(),"CHEST","a");var mb=new Muscle(UUID.randomUUID(),"BACK","b");var mc=new Muscle(UUID.randomUUID(),"LEGS","c");var md=new Muscle(UUID.randomUUID(),"ARMS","d");
        var classes=List.of(new Classification(a.standardExerciseId(),"a","ISOLATION",List.of(ma,mb),null,null),new Classification(b.standardExerciseId(),"b","COMPOUND",List.of(mb),null,null),new Classification(c.standardExerciseId(),"c","ISOLATION",List.of(mc),null,null),new Classification(d.standardExerciseId(),"d","COMPOUND",List.of(md),null,null));
        var s=source(List.of(day(1,List.of(a,b,c,d),List.of()),day(2,List.of(a,b,c,d),List.of()),day(3,List.of(a,b,c,d),List.of()),day(4,List.of(a,b,c,d),List.of())),classes);
        var g=generate(s,Method.TWO,Split.EQUAL);assertThat(g.plans().getFirst().weights()).extracting(w->w.original().id()).containsExactly(d.id(),a.id());
        assertThat(g.plans().stream().flatMap(p->p.weights().stream()).map(w->w.original().id())).doesNotContain(b.id()).doesNotHaveDuplicates();
    }
    @Test void ranksAllPrimaryMusclesAndReevaluatesRemainingCandidatesInOriginalOrder() {
        var first = weight(null,"50",null,4,6,10);
        var partial = weight(null,"50",null,4,6,10);
        var duplicate = weight(null,"50",null,4,6,10);
        var fresh = weight(null,"50",null,4,6,10);
        var otherFresh = weight(null,"50",null,4,6,10);
        var a = new Muscle(UUID.randomUUID(),"CHEST","a");
        var b = new Muscle(UUID.randomUUID(),"BACK","b");
        var c = new Muscle(UUID.randomUUID(),"LEGS","c");
        var classes = List.of(
                new Classification(first.standardExerciseId(),"first","COMPOUND",List.of(a,b),null,null),
                new Classification(partial.standardExerciseId(),"partial","COMPOUND",List.of(b,c),null,null),
                new Classification(duplicate.standardExerciseId(),"duplicate","COMPOUND",List.of(b),null,null),
                classification(fresh,"COMPOUND","CORE","fresh"), classification(otherFresh,"COMPOUND","ARMS","other"));
        var candidates = List.of(first,partial,duplicate,fresh,otherFresh);
        var result = generate(source(List.of(day(1,candidates,List.of()), day(2,candidates,List.of()),
                day(3,candidates,List.of())), classes), Method.TWO, Split.EQUAL);
        assertThat(result.plans().getFirst().weights()).extracting(w -> w.original().id()).containsExactly(first.id(),otherFresh.id());
        assertThat(result.plans().getLast().weights()).extracting(w -> w.original().id()).containsExactly(partial.id(),fresh.id());
    }

    @Test void keepsRegularSplitsWithUnclassifiedExerciseAndUsesDuplicateOnlyForAnUnrepresentedSplit() {
        var push = weight(null,"50",null,6,6,10);
        var pull = weight(null,"50",null,6,6,10);
        var legs = weight(null,"50",null,6,6,10);
        var unspecified = weight(null,"50",null,6,6,10);
        var unnecessary = weight(null,"50",null,6,6,10);
        var shared = new Muscle(UUID.randomUUID(),"CORE","same across both splits");
        var classes = List.of(
                new Classification(push.standardExerciseId(),"push","COMPOUND",List.of(shared),"PUSH","FRONT"),
                new Classification(pull.standardExerciseId(),"pull","COMPOUND",List.of(shared),"PULL","BACK"),
                new Classification(unnecessary.standardExerciseId(),"extra","COMPOUND",List.of(shared),"PUSH","FRONT"),
                classification(legs,"COMPOUND","BACK","arbitrary","LEGS","BACK"),
                classification(unspecified,"ISOLATION","LEGS","unclassified"));
        var s = source(List.of(day(1,List.of(push,unspecified,unnecessary),List.of()),day(2,List.of(pull),List.of()),
                day(3,List.of(legs),List.of()),day(4,List.of(push),List.of())), classes);
        var ppl = generate(s, Method.THREE, Split.PPL);
        assertThat(ppl.ready()).isTrue();
        assertThat(ppl.plans()).extracting(Plan::label).containsExactly("PUSH","PULL","LEGS");
        assertThat(ppl.plans().getFirst().weights()).extracting(w -> w.original().id()).containsExactly(push.id(), unspecified.id());
        assertThat(ppl.plans().get(1).weights()).extracting(w -> w.original().id()).containsExactly(pull.id());
        var frontBack = generate(s, Method.TWO, Split.FRONT_BACK);
        assertThat(frontBack.ready()).isTrue();
        assertThat(frontBack.plans()).extracting(Plan::label).containsExactly("FRONT","BACK");
        assertThat(frontBack.plans().getFirst().weights()).extracting(w -> w.original().id()).containsExactly(push.id(), unspecified.id());
        assertThat(frontBack.plans().stream().flatMap(plan -> plan.weights().stream()).map(w -> w.original().id()))
                .doesNotContain(unnecessary.id()).doesNotHaveDuplicates();
    }

    @Test void upperLowerUsesPplAndSharesTwoDaySelectionReductionAndCardio() {
        var upper = weight("PLATE","50",null,6,6,10);
        var lower = weight("PLATE","50",null,6,6,10);
        var unspecified = weight("PLATE","50",null,6,6,10);
        var duplicate = weight("PLATE","50",null,6,6,10);
        var upperPrimary = new Muscle(UUID.randomUUID(),"BACK","upper");
        var lowerPrimary = new Muscle(UUID.randomUUID(),"LEGS","lower");
        var days = List.of(day(1,List.of(upper, unspecified, duplicate),List.of(cardio(2400,"8"))),
                day(3,List.of(lower),List.of(cardio(1800,"9"))), day(5,List.of(upper),List.of()));

        for (var ppl : List.of("PUSH", "PULL")) {
            var source = source(days, List.of(
                    new Classification(upper.standardExerciseId(),"upper","COMPOUND",List.of(upperPrimary, lowerPrimary),ppl,"BACK"),
                    new Classification(lower.standardExerciseId(),"lower","COMPOUND",List.of(lowerPrimary),"LEGS","BACK"),
                    classification(unspecified,"ISOLATION","ARMS","unspecified"),
                    new Classification(duplicate.standardExerciseId(),"duplicate","COMPOUND",List.of(upperPrimary),ppl,"FRONT")));
            var generated = generate(source, Method.TWO, Split.UPPER_LOWER);
            assertThat(generated.ready()).isTrue();
            assertThat(generated.plans()).extracting(Plan::tag).containsExactly("UPPER", "LOWER");
            assertThat(generated.plans()).extracting(Plan::date).containsExactly(today, today.plusDays(3));
            assertThat(generated.plans().getFirst().weights()).extracting(w -> w.original().id()).containsExactly(upper.id(), unspecified.id());
            assertThat(generated.plans().getLast().weights()).extracting(w -> w.original().id()).containsExactly(lower.id());
            assertThat(generated.plans()).allSatisfy(plan -> assertThat(plan.cardio()).hasSize(1));
            assertThat(generated.plans().getFirst().weights().getFirst().weightKg()).isEqualTo("40");
        }
    }

    @Test void upperLowerRequiresBothClassifiedGroupsAndDoesNotReplaceTheSelection() {
        var upper = weight(null,"50",null,4,6,10);
        var unspecified = weight(null,"50",null,4,6,10);
        var source = four(List.of(upper, unspecified), List.of(
                classification(upper,"COMPOUND","CHEST","upper","PUSH","FRONT"),
                classification(unspecified,"ISOLATION","LEGS","unspecified")), 0);
        var options = DeloadPlanGenerator.options(source, DeloadPolicy.DEFAULT.reduction());
        assertThat(options).filteredOn(option -> option.split() == Split.UPPER_LOWER).singleElement().satisfies(option -> {
            assertThat(option.available()).isFalse();
            assertThat(option.issues()).extracting(Issue::code).containsExactly("SPLIT_UNAVAILABLE");
        });
        assertThat(generate(source, Method.TWO, Split.UPPER_LOWER).plans()).isEmpty();
        assertThat(generate(source, Method.TWO, Split.EQUAL).ready()).isTrue();
    }

    @Test void compressedPlansKeepSixAndSevenExerciseCeilingsAndOriginalSetReduction() {
        var weights = java.util.stream.IntStream.range(0,24).mapToObj(index -> weight("PLATE","80","80",4,6,10)).toList();
        var classes = weights.stream().map(w -> classification(w,"COMPOUND","LEGS","candidate")).toList();
        var s = source(List.of(day(1,weights,List.of()),day(2,weights,List.of()),
                day(3,weights,List.of()),day(4,weights,List.of())), classes);
        for (var method : List.of(Method.THREE,Method.TWO)) {
            int cap = method == Method.THREE ? 6 : 7;
            var plans = generate(s,method,Split.EQUAL).plans();
            assertThat(plans).hasSize(method == Method.THREE ? 3 : 2).allSatisfy(plan ->
                    assertThat(plan.weights()).hasSize(cap).allSatisfy(item -> {
                        assertThat(item.setCount()).isEqualTo(2);
                        assertThat(item.weightKg()).isEqualTo("65");
                    }));
            assertThat(plans.stream().flatMap(plan -> plan.weights().stream()).map(w -> w.original().standardExerciseId()))
                    .doesNotHaveDuplicates();
        }
    }

    @Test void floorSetCapAllowsOneSetOnlyWhenAverageSeventyPercentIsBelowOne() {
        var w=weight(null,"50",null,1,10,10);var s=four(List.of(w),List.of(classification(w,"COMPOUND","CHEST","대흉근")),0);
        assertThat(generate(s,Method.TWO,Split.EQUAL).plans().getFirst().weights().getFirst().setCount()).isEqualTo(1);
        var many=weight(null,"50",null,9,10,10);s=four(List.of(many),List.of(classification(many,"COMPOUND","CHEST","대흉근")),0);
        assertThat(generate(s,Method.TWO,Split.EQUAL).plans().getFirst().weights().getFirst().setCount()).isLessThanOrEqualTo(6);
    }
    @Test void cardioReducesSupportedTargetsAndPreservesOptionalGoalsWithoutAddingFields() {
        var heart = new RoutineResponses.GoalRange(120, null);
        var cadence = new RoutineResponses.GoalRange(null, 90);
        var originals = List.of(
                new RoutineResponses.Plan("TREADMILL","run",2100,"5",new RoutineResponses.Intensity("SPEED","7.5"),"0",null,null,null,heart,cadence),
                new RoutineResponses.Plan("OUTDOOR","pace",2400,"5",new RoutineResponses.Intensity("PACE","7.5"),null,null,null,null,heart,null),
                new RoutineResponses.Plan("BIKE","cycle",1200,"3",null,null,"5",null,null,null,cadence),
                new RoutineResponses.Plan("STAIRS","stairs",600,null,null,null,null,null,null,heart,null));
        var placements = originals.stream().map(plan -> new RoutineResponses.Cardio(UUID.randomUUID(), plan, null)).toList();
        var result = generate(source(List.of(day(1,List.of(),placements)),List.of()),Method.KEEP,Split.ORIGINAL);
        assertThat(result.issues()).isEmpty();
        var targets = result.plans().getFirst().cardio().stream().map(Cardio::target).toList();
        assertThat(targets).containsExactly(
                new RoutineResponses.Plan("TREADMILL","run",1080,"2.194286",new RoutineResponses.Intensity("SPEED","6.4"),"0",null,null,null,heart,cadence),
                new RoutineResponses.Plan("OUTDOOR","pace",1200,"2.125",new RoutineResponses.Intensity("PACE","8.823529"),null,null,null,null,heart,null),
                new RoutineResponses.Plan("BIKE","cycle",600,"1.5",null,null,"5",null,null,null,cadence),
                new RoutineResponses.Plan("STAIRS","stairs",300,null,null,null,null,null,null,heart,null));
        assertThat(placements).extracting(RoutineResponses.Cardio::plan).containsExactlyElementsOf(originals);
    }
    @Test void roundedZeroAndTargetsOutsideTheExistingBoundsAreExplicitlyHeld() {
        var minDistance = new RoutineResponses.Cardio(UUID.randomUUID(), new RoutineResponses.Plan("TREADMILL","run",1200,"0.001",null,null,null), null);
        var maxPace = new RoutineResponses.Cardio(UUID.randomUUID(), new RoutineResponses.Plan("OUTDOOR","walk",1200,null,new RoutineResponses.Intensity("PACE","60"),null,null), null);
        var input = source(List.of(day(1,List.of(),List.of(minDistance,maxPace))),List.of());
        assertThat(generate(input,Method.KEEP,Split.ORIGINAL).issues()).containsExactly(
                new Issue("CARDIO_TARGET_OUT_OF_RANGE", minDistance.id()), new Issue("CARDIO_TARGET_OUT_OF_RANGE", maxPace.id()));
        assertThat(generate(source(List.of(day(1,List.of(),List.of(cardio(30,null)))),List.of()),Method.KEEP,Split.ORIGINAL).issues()).extracting(Issue::code).contains("CARDIO_TIME_ROUNDS_TO_ZERO");
    }
    @Test void independentRatesReuseExactWeightVolumeAndCardioRules() {
        var placements = List.of(
            new RoutineResponses.Plan("TREADMILL","run",1860,"5",new RoutineResponses.Intensity("SPEED","10"),null,null),
            new RoutineResponses.Plan("OUTDOOR","pace",1860,"5",new RoutineResponses.Intensity("PACE","5"),null,null),
            new RoutineResponses.Plan("BIKE","cycle",1860,"5",null,null,null)).stream()
            .map(plan -> new RoutineResponses.Cardio(UUID.randomUUID(),plan,null)).toList();
        var weights = List.of(weight("PLATE","70","100",3,6,10));
        var input = source(List.of(day(1,weights,placements)),List.of());
        var choice = new Choice(Method.KEEP,Split.ORIGINAL,List.of());
        var baseline = DeloadPlanGenerator.generate(input,choice,DeloadPolicy.DEFAULT.reduction()).plans().getFirst();
        var lighter = DeloadPlanGenerator.generate(input,choice,new DeloadPolicy.Reduction(50,50,85)).plans().getFirst();
        assertThat(lighter.cardio()).isEqualTo(baseline.cardio());
        var reduced = lighter.weights().getFirst();
        assertThat(reduced.weightKg()).isEqualTo("50");
        assertThat(List.of(reduced.setCount(),reduced.minReps(),reduced.maxReps())).containsExactly(2,5,8);

        var differentCardio = DeloadPlanGenerator.generate(input,choice,new DeloadPolicy.Reduction(85,60,70)).plans().getFirst();
        assertThat(differentCardio.weights()).isEqualTo(baseline.weights());
        var targets = differentCardio.cardio().stream().map(Cardio::target).toList();
        assertThat(targets).extracting(RoutineResponses.Plan::targetSeconds).containsExactly(1140,1140,1140);
        assertThat(targets).extracting(RoutineResponses.Plan::targetDistanceKm).containsExactly("2.145161","2.145161","3");
        assertThat(targets.get(0).intensity().value()).isEqualTo("7");
        assertThat(targets.get(1).intensity().value()).isEqualTo("7.142857");
        assertThat(DeloadPlanGenerator.reducedRoutine(input.days().getFirst().routine(),new DeloadPolicy.Reduction(85,60,70))
            .cardio().stream().map(Cardio::target)).containsExactlyElementsOf(targets);
    }
    @Test void customDatesAreBoundedDistinctAndRestCannotHideDates() {
        var w=weight(null,"50",null,2,10,10);var s=four(List.of(w),List.of(classification(w,"COMPOUND","CHEST","대흉근")),0);
        var reduction = DeloadPolicy.DEFAULT.reduction();
        var custom=new Choice(Method.TWO,Split.EQUAL,List.of(today.plusDays(1),today.plusDays(6)));assertThat(DeloadPlanGenerator.generate(s,custom,reduction).plans().getFirst().date()).isEqualTo(today.plusDays(1));
        for(var dates:List.of(List.of(today,today),List.of(today,today.plusDays(7)),List.of(today)))assertThatThrownBy(()->DeloadPlanGenerator.generate(s,new Choice(Method.TWO,Split.EQUAL,dates),reduction)).isInstanceOf(DeloadPeriodFailure.class);
        assertThatThrownBy(()->DeloadPlanGenerator.generate(s,new Choice(Method.REST,Split.REST,List.of(today)),reduction)).isInstanceOf(DeloadPeriodFailure.class);
    }
}
