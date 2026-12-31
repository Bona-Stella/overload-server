package com.overload.overload_server.workoutsession;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static com.overload.overload_server.workoutsession.WorkoutSessionFailure.Reason.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

public final class WorkoutTiming {
    static final int MAX_INTERVALS = 10_000;
    /** Device clocks may run this far ahead of the server. START and every later save share the limit. */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(2);

    public enum Phase { PREPARE_OR_MOVE, WEIGHT, REST, CARDIO, COMPLETED_WAIT }
    public record Interval(Phase phase, Instant startedAt, Instant endedAt, UUID sessionExerciseId) { }
    public record Timeline(int schemaVersion, Instant throughAt, boolean complete, List<Interval> phases) { }
    public enum Status { COMPLETE, PARTIAL, UNAVAILABLE }
    public record Summary(String officialWorkoutMs, String knownWorkoutMs, Status timingStatus, String observedWeightMs, String cardioActiveMs, String nonPerformingMs) { }

    private WorkoutTiming() { }

    static Timeline readTimeline(String json) {
        return json == null ? null : JSON.readValue(json, Timeline.class);
    }

    static WeightTiming readWeight(String json) {
        return json == null ? null : JSON.readValue(json, WeightTiming.class);
    }

    static Summary summarize(WorkoutSession session, long cardioActiveMs) {
        var timeline = readTimeline(session.workoutTimeline);
        Long official = officialMs(timeline, session.status, session.endedAt, session.timingCompletedAtCheckpoint);
        Long known = official;
        if (known == null && timeline != null) {
            long included = includedMs(timeline);
            if (included > 0) known = included;
        }
        Status status = official != null ? Status.COMPLETE : known != null ? Status.PARTIAL : Status.UNAVAILABLE;
        var weight = readWeight(session.weightTiming);
        Long observed = weight != null && (weight.complete() || !weight.intervals().isEmpty()) ? weight.intervals().stream()
                .mapToLong(row -> Duration.between(row.startedAt(), row.endedAt()).toMillis()).sum() : null;
        if (observed == null && weight == null && InitialPlan.read(session.initialPlan).weightExercises().isEmpty()
                && JSON.readValue(session.appliedPlan, Plan.class).weightExercises().isEmpty()) observed = 0L;
        Long nonPerforming = null;
        if (timeline != null) {
            long measured = timeline.phases().stream().filter(row -> row.phase() == Phase.PREPARE_OR_MOVE || row.phase() == Phase.REST)
                    .mapToLong(row -> Duration.between(row.startedAt(), row.endedAt()).toMillis()).sum();
            if (official != null || measured > 0) nonPerforming = measured;
        }
        return new Summary(Long.toString(official == null ? 0 : official), counter(known), status, counter(observed), Long.toString(cardioActiveMs), counter(nonPerforming));
    }

    public static long officialMs(String timeline, String status, Instant endedAt, boolean completedAtCheckpoint) {
        Long measured = officialMs(readTimeline(timeline), status, endedAt, completedAtCheckpoint);
        return measured == null ? 0 : measured;
    }

    private static Long officialMs(Timeline timeline, String status, Instant endedAt, boolean completedAtCheckpoint) {
        if (timeline == null || !timeline.complete()) return null;
        if ("FINISHED".equals(status) && timeline.throughAt().equals(endedAt)) return includedMs(timeline);
        // The last ACK may land exactly at completion, before a positive-length wait is observed.
        if ("AUTO_CLOSED".equals(status) && completedAtCheckpoint) return includedMs(timeline);
        return null;
    }

    static boolean completedAtCheckpoint(State snapshot, Instant through) {
        var plan = snapshot.appliedPlan();
        if (plan.weightExercises().isEmpty() && plan.cardioActivities().isEmpty()) return false;
        var sets = new HashMap<UUID, Integer>();
        snapshot.performedSets().stream().filter(row -> !row.completedAt().isAfter(through)).forEach(row ->
                sets.merge(row.sessionExerciseId(), 1, Integer::sum));
        var activities = new HashSet<UUID>();
        snapshot.cardioResults().stream().filter(row -> !row.occurredAt().isAfter(through)).forEach(row ->
                activities.add(row.sessionActivityId()));
        return plan.weightExercises().stream().allMatch(row -> sets.getOrDefault(row.sessionExerciseId(), 0) >= row.setCount())
                && plan.cardioActivities().stream().allMatch(row -> activities.contains(row.sessionActivityId()));
    }

    private static long includedMs(Timeline timeline) {
        return timeline.phases().stream().filter(row -> row.phase() != Phase.COMPLETED_WAIT)
                .mapToLong(row -> Duration.between(row.startedAt(), row.endedAt()).toMillis()).sum();
    }

    private static String counter(Long count) {
        return count == null ? null : count.toString();
    }

    static void validateTimeline(WorkoutSession session, Timeline old, Timeline next,
            Map<UUID, SessionExercise> exercises, Instant latest) {
        if (next == null) {
            require(old == null);
            return;
        }
        Instant through = next.throughAt();
        if (through.isBefore(session.startedAt) || through.isAfter(latest)) throw failure(CLOCK_CONTEXT_INVALID);
        Instant end = session.startedAt;
        for (var row : next.phases()) {
            if (row.startedAt().isBefore(session.startedAt)) throw failure(CLOCK_CONTEXT_INVALID);
            require(!next.complete() || end.equals(row.startedAt()));
            end = row.endedAt();
            var exercise = row.sessionExerciseId() == null ? null : exercises.get(row.sessionExerciseId());
            require(row.sessionExerciseId() == null || exercise != null);
            require(switch (row.phase()) {
                case WEIGHT, REST -> exercise != null && exercise.kind.equals("WEIGHT");
                case CARDIO -> exercise != null && exercise.kind.equals("CARDIO");
                case PREPARE_OR_MOVE -> true;
                case COMPLETED_WAIT -> exercise == null;
            });
        }
        require(!next.complete() || end.equals(through));

        boolean firstInEpoch = firstAfterTakeover(session) || old == null && session.timingEditorStartedAt != null;
        Instant appendFrom = old == null ? session.startedAt : old.throughAt();
        if (firstInEpoch && session.timingEditorStartedAt.isAfter(appendFrom)) appendFrom = session.timingEditorStartedAt;
        if (firstInEpoch) require(!through.isBefore(appendFrom));
        int prefix = old == null ? 0 : old.phases().size();
        if (old != null) {
            require(!through.isBefore(old.throughAt()) && (!next.complete() || old.complete()) && next.phases().size() >= prefix);
            for (int i = 0; i < prefix; i++) {
                var a = old.phases().get(i);
                var b = next.phases().get(i);
                if (a.equals(b)) continue;
                require(!firstInEpoch && i == prefix - 1 && a.endedAt().equals(old.throughAt())
                        && a.phase() == b.phase() && Objects.equals(a.sessionExerciseId(), b.sessionExerciseId())
                        && a.startedAt().equals(b.startedAt()) && b.endedAt().isAfter(a.endedAt())
                        && belongsToCurrentEditor(session,a.startedAt()));
            }
        }
        if (next.phases().size() > prefix) require(!next.phases().get(prefix).startedAt().isBefore(appendFrom));
    }

    static void validateWeight(WorkoutSession session, Timeline previousTimeline, Timeline timeline,
            WeightTiming old, WeightTiming next, Map<UUID, SessionExercise> exercises,
            List<SetValue> sets, Instant latest) {
        if (next == null) {
            require(old == null);
            return;
        }
        var recorded = new HashMap<UUID, SetValue>();
        sets.forEach(set -> recorded.put(set.id(), set));
        var attempts = new HashMap<UUID, WeightInterval>();
        int phaseIndex = 0;
        for (var row : next.intervals()) {
            if (row.startedAt().isBefore(session.startedAt) || row.endedAt().isAfter(latest)) throw failure(CLOCK_CONTEXT_INVALID);
            var exercise = exercises.get(row.sessionExerciseId());
            require(exercise != null && exercise.kind.equals("WEIGHT"));
            var first = attempts.putIfAbsent(row.attemptId(), row);
            require(first == null || first.sessionExerciseId().equals(row.sessionExerciseId()) && first.setOrdinal() == row.setOrdinal()
                    && (!belongsToCurrentEditor(session,row.startedAt()) || belongsToCurrentEditor(session,first.startedAt())));
            var set = recorded.get(row.attemptId());
            require(set == null || set.sessionExerciseId().equals(row.sessionExerciseId())
                    && set.ordinal() == row.setOrdinal() && !row.endedAt().isAfter(set.completedAt()));
            if (timeline != null) {
                var phases = timeline.phases();
                Instant covered = row.startedAt();
                while (covered.isBefore(row.endedAt())) {
                    while (phaseIndex < phases.size() && !phases.get(phaseIndex).endedAt().isAfter(covered)) phaseIndex++;
                    require(phaseIndex < phases.size());
                    var phase = phases.get(phaseIndex);
                    require(!phase.startedAt().isAfter(covered) && phase.phase() == Phase.WEIGHT
                            && row.sessionExerciseId().equals(phase.sessionExerciseId()));
                    covered = phase.endedAt();
                }
            }
        }
        int prefix = old == null ? 0 : old.intervals().size();
        boolean firstInEpoch = firstAfterTakeover(session);
        if (old != null) {
            require((old.complete() || !next.complete()) && next.intervals().size() >= prefix);
            for (int i = 0; i < prefix; i++) {
                var a = old.intervals().get(i);
                var b = next.intervals().get(i);
                if (a.equals(b)) continue;
                require(!firstInEpoch && i == prefix - 1
                        && (previousTimeline == null || a.endedAt().equals(previousTimeline.throughAt()))
                        && a.startedAt().equals(b.startedAt()) && b.endedAt().isAfter(a.endedAt())
                        && Objects.equals(a.sessionExerciseId(),b.sessionExerciseId()) && a.setOrdinal() == b.setOrdinal()
                        && Objects.equals(a.attemptId(),b.attemptId()) && belongsToCurrentEditor(session,a.startedAt()));
            }
        }
        if (next.intervals().size() > prefix) {
            Instant start = next.intervals().get(prefix).startedAt();
            require(previousTimeline == null || !start.isBefore(previousTimeline.throughAt()));
            require(!firstInEpoch || !start.isBefore(session.timingEditorStartedAt));
        }
    }

    private static boolean belongsToCurrentEditor(WorkoutSession session, Instant startedAt) {
        return session.timingEditorStartedAt == null || !startedAt.isBefore(session.timingEditorStartedAt);
    }

    private static boolean firstAfterTakeover(WorkoutSession session) {
        return session.timingEditorStartedAt != null && session.localRevision == 0;
    }

    private static void require(boolean valid) {
        if (!valid) throw failure(INVALID_SNAPSHOT);
    }

    private static WorkoutSessionFailure failure(WorkoutSessionFailure.Reason reason) {
        return new WorkoutSessionFailure(reason);
    }
}
