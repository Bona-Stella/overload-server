package com.overload.overload_server.completion;

import com.overload.overload_server.routine.RoutineResponses;
import com.overload.overload_server.workoutsession.InitialPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.overload.overload_server.completion.InitialPlanCompletion.Display.*;

class InitialPlanCompletionTests {
    final UUID session=UUID.randomUUID(),weight=UUID.randomUUID(),activity=UUID.randomUUID();
    InitialPlan.Weight weight(UUID id,int sets) {return new InitialPlan.Weight(id,UUID.randomUUID(),UUID.randomUUID(),"lift",null,null,sets,6,10,"60","60");}
    RoutineResponses.Plan goal(String distance,String mode,String value,String incline,String resistance) {
        return new RoutineResponses.Plan("TREADMILL","run",100,distance,mode==null?null:new RoutineResponses.Intensity(mode,value),incline,resistance);
    }
    InitialPlan plan(List<InitialPlan.Weight> weights,RoutineResponses.Plan cardio) {
        return new InitialPlan(2,UUID.randomUUID(),"original","0",weights,cardio==null?List.of():List.of(new InitialPlan.Cardio(activity,UUID.randomUUID(),cardio)));
    }
    InitialPlanCompletion.Result cardio(RoutineResponses.Plan goal,Long ms,String distance,String speed) {
        return InitialPlanCompletion.judge(session,plan(List.of(),goal),Map.of(),Map.of(activity,new InitialPlanCompletion.CardioEvidence(ms,decimal(distance),decimal(speed))));
    }
    BigDecimal decimal(String value) {return value==null?null:new BigDecimal(value);}
    @Test void allInitialWeightExercisesMustCompleteTheirOriginalSets() {
        UUID second=UUID.randomUUID();var p=plan(List.of(weight(weight,4),weight(second,2)),null);
        var counts=new HashMap<>(Map.of(weight,4,second,2));var before=Map.copyOf(counts);
        var result=InitialPlanCompletion.judge(session,p,counts,Map.of());
        assertThat(result.completed()).isEqualTo(2);assertThat(result.planned()).isEqualTo(2);assertThat(result.isExact()).isTrue();
        assertThat(result.lower()).isEqualTo(ExactFraction.of(1,1));assertThat(result.upper()).isEqualTo(result.lower());
        assertThat(counts).isEqualTo(before);assertThat(p.weightExercises().getFirst().setCount()).isEqualTo(4);
    }
    @Test void threeOfFourSetsAndExtraExercisesDoNotCompleteOriginalPlacement() {
        var p=plan(List.of(weight(weight,4)),null);var counts=Map.of(weight,3,UUID.randomUUID(),100);
        var result=InitialPlanCompletion.judge(session,p,counts,Map.of());
        assertThat(result.completed()).isZero();assertThat(result.planned()).isEqualTo(1);assertThat(result.lower()).isEqualTo(ExactFraction.ZERO);
        assertThat(counts.get(weight)).isEqualTo(3);
    }
    @Test void missingWeightFactsAreIncompleteAndExcessSetsDoNotIncreasePlannedCount() {
        var p=plan(List.of(weight(weight,2)),null);
        assertThat(InitialPlanCompletion.judge(session,p,Map.of(),Map.of()).completed()).isZero();
        assertThat(InitialPlanCompletion.judge(session,p,Map.of(weight,5),Map.of()).completed()).isEqualTo(1);
    }
    @Test void originalPlanIsTheOnlyInputEvenWhenCurrentRoutineAndAppliedPlanDiffer() {
        var original=plan(List.of(weight(weight,4)),null);var modified=plan(List.of(weight(weight,2)),null);
        assertThat(InitialPlanCompletion.judge(session,original,Map.of(weight,2),Map.of()).completed()).isZero();
        assertThat(InitialPlanCompletion.judge(session,modified,Map.of(weight,2),Map.of()).completed()).isEqualTo(1);
        assertThat(original.weightExercises().getFirst().setCount()).isEqualTo(4);
    }
    @Test void cardioRequiresTimeAndDistanceIndependentlyAtBothBoundaries() {
        var goal = new RoutineResponses.Plan("TREADMILL", "run", 1800, "5", new RoutineResponses.Intensity("SPEED", "50"), "15", "6");
        assertThat(cardio(goal, 1800000L, "5", null).displayStatus()).isEqualTo(FULL);
        assertThat(cardio(goal, 1800000L, "4", "1").displayStatus()).isEqualTo(PARTIAL);
        assertThat(cardio(goal, 900000L, "2.5", null).displayStatus()).isEqualTo(PARTIAL);
        assertThat(cardio(goal, 900000L, "2.499999", null).displayStatus()).isEqualTo(BELOW);
        assertThat(cardio(goal, 899000L, "5", null).displayStatus()).isEqualTo(BELOW);
        var missing = cardio(goal, 1800000L, null, "10");
        assertThat(missing.displayStatus()).isEqualTo(FULL);
        assertThat(missing.details().getFirst().reasonCodes()).isEmpty();
        assertThat(cardio(goal, 900000L, null, null).displayStatus()).isEqualTo(PARTIAL);
        assertThat(cardio(goal, 899000L, null, null).displayStatus()).isEqualTo(BELOW);
        assertThat(cardio(goal, 1800000L, "0", "0").displayStatus()).isEqualTo(BELOW);
    }
    @Test void timeOnlyIgnoresOptionalGoalsWhileCorruptRequiredFactsRemainUnverifiable() {
        assertThat(cardio(goal(null, "PACE", "7.5", "1", "3"), 100000L, null, "1").displayStatus()).isEqualTo(FULL);
        assertThat(cardio(goal(null, "SPEED", "8", null, null), 50000L, null, null).displayStatus()).isEqualTo(PARTIAL);
        var damaged = cardio(goal("1", null, null, null, null), null, "1", null);
        assertThat(damaged.displayStatus()).isEqualTo(UNVERIFIABLE);
        assertThat(damaged.lower()).isEqualTo(ExactFraction.ZERO);
        assertThat(damaged.upper()).isEqualTo(ExactFraction.of(1, 1));
        var missing = cardio(goal("1", null, null, null, null), null, null, null);
        assertThat(missing.displayStatus()).isEqualTo(UNVERIFIABLE);
        assertThat(missing.details().getFirst().reasonCodes()).containsExactly(InitialPlanCompletion.Reason.EVIDENCE_UNAVAILABLE);
    }
    @Test void partialRequiresBothHalfThresholdsAndCapsExcessSets() {
        var a = UUID.randomUUID(); var b = UUID.randomUUID(); var c = UUID.randomUUID();
        var p = plan(List.of(weight(weight, 3), weight(a, 3), weight(b, 3), weight(c, 3)), null);
        assertThat(InitialPlanCompletion.judge(session, p, Map.of(weight, 3, a, 3), Map.of()).displayStatus()).isEqualTo(PARTIAL);
        assertThat(InitialPlanCompletion.judge(session, p, Map.of(weight, 50, a, 2), Map.of()).displayStatus()).isEqualTo(BELOW);
        var single = plan(List.of(weight(weight, 1)), goal(null, null, null, null, null));
        assertThat(InitialPlanCompletion.judge(session, single, Map.of(weight, 1), Map.of()).displayStatus()).isEqualTo(PARTIAL);
        var disparate = plan(List.of(weight(weight, 8), weight(a, 1), weight(b, 1)), null);
        assertThat(InitialPlanCompletion.judge(session, disparate, Map.of(weight, 8), Map.of()).displayStatus()).isEqualTo(BELOW);
    }
    @Test void replacementsUseOneCandidateWithAllFourFrozenClassificationMatches() {
        var p = plan(List.of(weight(weight, 4)), null);
        var candidate = UUID.randomUUID(); var repeat = UUID.randomUUID(); var muscle = UUID.randomUUID();
        var match = new InitialPlanCompletion.Classification("FRONT", "PUSH", "CHEST", muscle);
        var frozen = new InitialPlanCompletion.Replacement(weight, match, match, Instant.EPOCH);
        var split = InitialPlanCompletion.judge(session, p, Map.of(weight, 2, candidate, 2, repeat, 1), Map.of(), Map.of(candidate, frozen, repeat, frozen));
        assertThat(split.displayStatus()).isEqualTo(PARTIAL);
        assertThat(split.completed()).isZero();
        assertThat(split.performed()).isEqualTo(3);
        var filled = InitialPlanCompletion.judge(session, p, Map.of(weight, 2, candidate, 4), Map.of(), Map.of(candidate, frozen));
        assertThat(filled.displayStatus()).isEqualTo(FULL);
        assertThat(filled.details().getFirst().initialSlotId()).isEqualTo(weight);
        assertThat(filled.details().getFirst().sessionExerciseId()).isEqualTo(candidate);
        for (var mismatch : List.of(new InitialPlanCompletion.Classification("BACK", "PUSH", "CHEST", muscle),
                new InitialPlanCompletion.Classification("FRONT", "PULL", "CHEST", muscle),
                new InitialPlanCompletion.Classification("FRONT", "PUSH", "BACK", muscle),
                new InitialPlanCompletion.Classification("FRONT", "PUSH", "CHEST", UUID.randomUUID()),
                new InitialPlanCompletion.Classification("FRONT", "PUSH", "CHEST", null))) {
            var uncredited = InitialPlanCompletion.judge(session, p, Map.of(candidate, 4), Map.of(),
                    Map.of(candidate, new InitialPlanCompletion.Replacement(weight, match, mismatch, Instant.EPOCH)));
            assertThat(uncredited.displayStatus()).isEqualTo(BELOW);
            assertThat(uncredited.performed()).isEqualTo(1);
        }
    }
    @Test void noCompletedCardioRecordIsIncompleteRatherThanAnInventedMeasuredSuccess() {
        var p=plan(List.of(),goal(null,null,null,null,null));
        var r=InitialPlanCompletion.judge(session,p,Map.of(),Map.of());
        assertThat(r.completed()).isZero();assertThat(r.unknown()).isZero();assertThat(r.isExact()).isTrue();
        assertThat(cardio(goal(null,null,null,null,null),1000L,null,null).completed()).isZero();
    }
    @Test void mixedSessionHasExactBoundsAndIgnoresAdditionalCardio() {
        var p=plan(List.of(weight(weight,4)),goal("1",null,null,null,null));
        var evidence=Map.of(activity,new InitialPlanCompletion.CardioEvidence(30000L,null,null),UUID.randomUUID(),new InitialPlanCompletion.CardioEvidence(100000L,new BigDecimal("100"),null));
        var r=InitialPlanCompletion.judge(session,p,Map.of(weight,4),evidence);
        assertThat(r.planned()).isEqualTo(2);assertThat(r.completed()).isEqualTo(1);assertThat(r.unknown()).isZero();
        assertThat(r.lower()).isEqualTo(ExactFraction.of(1,2));assertThat(r.upper()).isEqualTo(r.lower());
    }
    @Test void judgingSeparateHalfSessionsNeverCombinesTheirExercises() {
        UUID second=UUID.randomUUID();var p=plan(List.of(weight(weight,1),weight(second,1)),null);
        var a=InitialPlanCompletion.judge(session,p,Map.of(weight,1),Map.of());
        var b=InitialPlanCompletion.judge(UUID.randomUUID(),p,Map.of(second,1),Map.of());
        assertThat(a.lower()).isEqualTo(ExactFraction.of(1,2));assertThat(b.lower()).isEqualTo(a.lower());
        assertThat(a.completed()).isEqualTo(1);assertThat(b.completed()).isEqualTo(1);
    }
    @Test void emptyPlanIsNotAnExactSuccessfulCompletion() {
        var r=InitialPlanCompletion.judge(session,plan(List.of(),null),Map.of(),Map.of());
        assertThat(r.hasPlan()).isFalse();assertThat(r.isExact()).isFalse();assertThat(r.planned()).isZero();
        assertThat(r.lower()).isEqualTo(ExactFraction.ZERO);assertThat(r.upper()).isEqualTo(ExactFraction.ZERO);
    }
    @Test void damagedInputsCannotBecomeSuccessfulResults() {
        assertThatThrownBy(()->InitialPlanCompletion.judge(session,null,Map.of(),Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->InitialPlanCompletion.judge(session,new InitialPlan(2,null,null,null,null,List.of()),Map.of(),Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->InitialPlanCompletion.judge(session,plan(List.of(weight(weight,0)),null),Map.of(),Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->InitialPlanCompletion.judge(session,plan(List.of(weight(weight,1),weight(weight,1)),null),Map.of(),Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->InitialPlanCompletion.judge(session,plan(List.of(weight(weight,1)),null),Map.of(weight,-1),Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(cardio(goal("broken",null,null,null,null),100000L,"1",null).displayStatus()).isEqualTo(UNVERIFIABLE);
        assertThat(cardio(goal(null,"UNKNOWN","8",null,null),100000L,null,"8").displayStatus()).isEqualTo(FULL);
    }
    @ParameterizedTest @ValueSource(longs={-1,-100})
    void negativeCardioTimeIsDamagedEvidence(long ms) {
        assertThat(cardio(goal(null,null,null,null,null),ms,null,null).displayStatus()).isEqualTo(UNVERIFIABLE);
    }
}
