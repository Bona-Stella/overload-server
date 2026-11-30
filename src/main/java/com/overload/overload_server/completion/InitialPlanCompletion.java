package com.overload.overload_server.completion;

import com.overload.overload_server.workoutsession.InitialPlan;
import com.overload.overload_server.workoutsession.WorkoutSnapshotData;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Single-session judgment over the immutable initial plan and current effective facts. */
public final class InitialPlanCompletion {
    private InitialPlanCompletion() { }

    public enum Display { FULL, PARTIAL, BELOW, UNVERIFIABLE }
    public enum Reason { SETS_NOT_PERFORMED, SETS_BELOW_GOAL, CARDIO_NOT_PERFORMED, TIME_BELOW_GOAL,
                         DISTANCE_NOT_RECORDED, DISTANCE_BELOW_GOAL, EVIDENCE_UNAVAILABLE, REPLACEMENT_NOT_ELIGIBLE }
    public record CardioEvidence(Long activeMs, BigDecimal distance, BigDecimal actualSpeedKmh) { }
    public record Classification(String frontBack, String ppl, String region, UUID firstPrimary) {
        boolean complete() { return frontBack != null && ppl != null && region != null && firstPrimary != null; }
    }
    public record Replacement(UUID initialSlotId, Classification original, Classification candidate, Instant reviewedAt) {
        public boolean eligible() {
            return reviewedAt != null && original != null && original.complete() && original.equals(candidate);
        }
    }
    public record SlotDetail(UUID sessionExerciseId, UUID initialSlotId, String kind, Display status, boolean completionUnverifiable, List<Reason> reasonCodes) { }
    public record Result(UUID session, int completed, int unknown, int planned, int performed,
                         Display displayStatus, List<SlotDetail> details) {
        public boolean hasPlan() { return planned > 0; }
        public boolean isExact() { return hasPlan() && unknown == 0; }
        public ExactFraction lower() { return hasPlan() ? ExactFraction.of(completed, planned) : ExactFraction.ZERO; }
        public ExactFraction upper() { return hasPlan() ? ExactFraction.of(completed + unknown, planned) : ExactFraction.ZERO; }
        public Achievement achievement() {
            return new Achievement(Integer.toString(planned), Integer.toString(completed), Integer.toString(unknown),
                    Integer.toString(performed), displayStatus, counts("WEIGHT"), counts("CARDIO"));
        }
        private KindCounts counts(String kind) {
            int planned = 0, completed = 0, unknown = 0;
            for (var detail : details) {
                if (!detail.kind().equals(kind) || detail.reasonCodes().contains(Reason.REPLACEMENT_NOT_ELIGIBLE)) continue;
                planned++;
                if (detail.status() == Display.FULL) completed++;
                if (detail.completionUnverifiable()) unknown++;
            }
            return new KindCounts(planned, completed, unknown);
        }
    }
    public record KindCounts(int planned, int completed, int unknown) { }
    public record Achievement(String plannedExercises, String completedExercises, String unverifiableExercises,
                              String performedExercises, Display displayStatus, KindCounts weight, KindCounts cardio) { }

    public static Result judge(UUID session, InitialPlan initial, Map<UUID, Integer> sets, Map<UUID, CardioEvidence> cardio) {
        return judge(session, initial, sets, cardio, Map.of());
    }

    public static Result snapshot(UUID session, InitialPlan initial, WorkoutSnapshotData.State state,
                                  Map<UUID, Replacement> replacements) {
        var counts = new HashMap<UUID, Integer>();
        for (var set : state.performedSets()) counts.merge(set.sessionExerciseId(), 1, Integer::sum);
        var cardio = new HashMap<UUID, CardioEvidence>();
        for (var item : state.cardioResults()) {
            if (!"COMPLETED".equals(item.status())) continue;
            var value = item.result();
            cardio.put(item.sessionActivityId(), value == null ? new CardioEvidence(null, null, null) :
                    new CardioEvidence(value.activeMs(), number(value.distanceKm()), null));
        }
        return judge(session, initial, counts, cardio, replacements);
    }

    public static Result judge(UUID session, InitialPlan initial, Map<UUID, Integer> sets, Map<UUID, CardioEvidence> cardio,
                               Map<UUID, Replacement> replacements) {
        if (initial == null || initial.weightExercises() == null || initial.cardioActivities() == null
                || sets.values().stream().anyMatch(count -> count < 0))
            throw new IllegalArgumentException("Invalid completion input");
        var replacementsBySlot = new HashMap<UUID, List<Map.Entry<UUID, Replacement>>>();
        replacements.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                replacementsBySlot.computeIfAbsent(entry.getValue().initialSlotId(), ignored -> new ArrayList<>()).add(entry));
        int done = 0, unknown = 0, recognized = 0, possiblyRecognized = 0;
        long plannedSets = 0, acceptedSets = 0;
        var details = new ArrayList<SlotDetail>();
        var ids = new HashSet<UUID>();
        for (var weight : initial.weightExercises()) {
            UUID slot = weight.sessionExerciseId(), credited = slot;
            if (slot == null || weight.setCount() <= 0 || !ids.add(slot)) throw new IllegalArgumentException("Invalid InitialPlan weight");
            int count = sets.getOrDefault(slot, 0);
            plannedSets += weight.setCount();
            var rejected = new ArrayList<UUID>();
            for (var entry : replacementsBySlot.getOrDefault(slot, List.of())) {
                int candidate = sets.getOrDefault(entry.getKey(), 0);
                if (entry.getValue().eligible()) {
                    if (candidate > count) { count = candidate; credited = entry.getKey(); }
                } else if (candidate > 0) rejected.add(entry.getKey());
            }
            acceptedSets += Math.min(count, weight.setCount());
            boolean full = count >= weight.setCount(), partial = count >= Math.min(2, weight.setCount());
            if (full) done++;
            if (partial) recognized++;
            details.add(new SlotDetail(credited, slot, "WEIGHT", full ? Display.FULL : partial ? Display.PARTIAL : Display.BELOW,
                    false, full ? List.of() : List.of(count == 0 ? Reason.SETS_NOT_PERFORMED : Reason.SETS_BELOW_GOAL)));
            if (!full) for (UUID candidate : rejected)
                details.add(new SlotDetail(candidate, slot, "WEIGHT", Display.BELOW, false, List.of(Reason.REPLACEMENT_NOT_ELIGIBLE)));
        }
        for (var activity : initial.cardioActivities()) {
            UUID slot = activity.sessionActivityId();
            if (slot == null || !ids.add(slot)) throw new IllegalArgumentException("Invalid InitialPlan cardio");
            var actual = cardio.get(slot);
            var reasons = new ArrayList<Reason>();
            var goal = activity.plan();
            if (actual == null) {
                details.add(new SlotDetail(slot, slot, "CARDIO", Display.BELOW, false, List.of(Reason.CARDIO_NOT_PERFORMED)));
                continue;
            }
            boolean durationKnown = goal != null && goal.targetSeconds() > 0 && actual.activeMs() != null && actual.activeMs() > 0;
            boolean fullTime = durationKnown && actual.activeMs() >= goal.targetSeconds() * 1000L;
            boolean halfTime = durationKnown && actual.activeMs() * 2 >= goal.targetSeconds() * 1000L;
            boolean distanceRequired = goal != null && goal.targetDistanceKm() != null;
            BigDecimal target = distanceRequired ? number(goal.targetDistanceKm()) : null;
            boolean distanceKnown = !distanceRequired || target != null && target.signum() > 0
                    && (actual.distance() == null || actual.distance().signum() >= 0);
            boolean fullDistance = !distanceRequired || distanceKnown && actual.distance() != null && actual.distance().compareTo(target) >= 0;
            boolean halfDistance = !distanceRequired || distanceKnown && actual.distance() != null && actual.distance().multiply(BigDecimal.TWO).compareTo(target) >= 0;
            if (durationKnown && !fullTime) reasons.add(Reason.TIME_BELOW_GOAL);
            if (distanceRequired && distanceKnown && !fullDistance)
                reasons.add(actual.distance() == null ? Reason.DISTANCE_NOT_RECORDED : Reason.DISTANCE_BELOW_GOAL);
            if (!durationKnown || !distanceKnown) reasons.add(Reason.EVIDENCE_UNAVAILABLE);
            boolean full = fullTime && fullDistance, partial = halfTime && halfDistance;
            boolean possibleFull = (fullTime || !durationKnown) && (fullDistance || !distanceKnown);
            boolean possiblePartial = (halfTime || !durationKnown) && (halfDistance || !distanceKnown);
            if (full) done++;
            else if (possibleFull) unknown++;
            if (partial) recognized++;
            else if (possiblePartial) possiblyRecognized++;
            details.add(new SlotDetail(slot, slot, "CARDIO", full ? Display.FULL : partial ? Display.PARTIAL :
                    possiblePartial ? Display.UNVERIFIABLE : Display.BELOW, !full && possibleFull, List.copyOf(reasons)));
        }
        int planned = ids.size();
        boolean weightHalf = acceptedSets * 2 >= plannedSets;
        var low = display(done, recognized, planned, weightHalf);
        var high = display(done + unknown, recognized + possiblyRecognized, planned, weightHalf);
        var performed = new HashSet<>(sets.keySet());
        performed.addAll(cardio.keySet());
        return new Result(session, done, unknown, planned, performed.size(), low == high ? low : Display.UNVERIFIABLE, List.copyOf(details));
    }

    private static Display display(int done, int recognized, int planned, boolean weightHalf) {
        if (planned == 0) return Display.UNVERIFIABLE;
        if (done == planned) return Display.FULL;
        return recognized * 2L >= planned && weightHalf ? Display.PARTIAL : Display.BELOW;
    }

    private static BigDecimal number(String raw) {
        try { return raw == null ? null : new BigDecimal(raw); }
        catch (NumberFormatException invalid) { return null; }
    }
}
