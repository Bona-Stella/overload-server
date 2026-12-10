package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.routine.BaselineScheduleFixture;
import com.overload.overload_server.routine.RoutineRequests;
import com.overload.overload_server.routine.RoutineService;
import com.overload.overload_server.routine.WeeklySchedule;
import com.overload.overload_server.routine.WeeklyScheduleService;
import com.overload.testfixture.EmailOtpFixtures;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

import static com.overload.overload_server.workoutsession.BaselineTrainingPlan.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

final class BaselineTrainingReplay {
    record Results(Map<String, Integer> outcomes, Map<String, Integer> performedByRoutine,
                   int strengthSessions, int cardioSessions, int mixedSessions,
                   int sets, int cardio, long cardioMs, long timeMs, int approvals, String volumeKg) { }

    private final ApplicationContext context;
    private final BaselineTrainingPlan source;
    private final Account owner;
    private final UUID device;
    private final Consumer<Instant> setTime;

    BaselineTrainingReplay(ApplicationContext context, BaselineTrainingPlan source, Account owner) {
        this(context, source, owner, BaselineTrainingReplay::clock);
    }

    BaselineTrainingReplay(ApplicationContext context, BaselineTrainingPlan source, Account owner, Consumer<Instant> setTime) {
        this.context = context;
        this.source = source;
        this.owner = owner;
        this.setTime = setTime;
        device = fixtureId(owner.id() + "/device");
    }

    Optional<Results> apply(BaselineTrainingPlan.Plan plan) {
        var jdbc = context.getBean(JdbcTemplate.class);
        long generation = jdbc.queryForObject("SELECT data_generation FROM users WHERE id=? FOR UPDATE", Long.class, owner.id());
        require(generation == owner.dataGeneration(), "Fixture owner generation changed");
        var present = jdbc.query("SELECT id,status,deleted_at FROM workout_sessions WHERE user_id=? AND data_generation=?",
                (rs, index) -> {
                    require("FINISHED".equals(rs.getString("status")) && rs.getTimestamp("deleted_at") == null,
                            "Fixture target has unfinished or deleted sessions");
                    return rs.getObject("id", UUID.class);
                }, owner.id(), generation);
        if (!present.isEmpty()) {
            require(sessionIds(plan).equals(new HashSet<>(present)), "Fixture target already contains a different history");
            return Optional.empty();
        }
        require(jdbc.queryForObject("SELECT count(*) FROM routines WHERE user_id=? AND data_generation=?",
                Integer.class, owner.id(), generation) == 0, "Fixture target already has routines");
        var routines = context.getBean(RoutineService.class);
        var sessions = context.getBean(WorkoutSessionService.class);
        var snapshots = context.getBean(WorkoutSnapshotService.class);
        var routineIds = new LinkedHashMap<String, UUID>();
        var firstSessions = new LinkedHashMap<String, Session>();
        plan.days().forEach(day -> day.sessions().forEach(s -> firstSessions.putIfAbsent(s.routine(), s)));
        var firstDate = plan.days().getFirst().date();
        setTime.accept(firstDate.atStartOfDay(source.zone).toInstant());
        for (var routine : source.routines.values()) {
            UUID routineId = fixtureId(owner.id() + "/" + generation + "/" + routine.name());
            var first = firstSessions.get(routine.name());
            var weights = new ArrayList<RoutineRequests.Weight>();
            for (int i = 0; i < routine.weights().size(); i++) {
                var w = routine.weights().get(i);
                var initial = first == null ? w.goal() : first.weights().get(i).before();
                weights.add(new RoutineRequests.Weight(RoutineRequests.Mode.NEW, fixtureId(routineId + "/weight/" + i),
                        w.exercise(), w.manufacturer(), w.load(), w.sets(), w.min(), w.max(), initial));
            }
            var cardio = new ArrayList<RoutineRequests.Cardio>();
            for (int i = 0; i < routine.cardio().size(); i++) {
                cardio.add(new RoutineRequests.Cardio(RoutineRequests.Mode.NEW, fixtureId(routineId + "/cardio/" + i),
                        RoutineRequests.readCanonicalCardioPlan(routine.cardio().get(i))));
            }
            routines.create(owner.id(), new RoutineRequests.Create(routineId, owner.dataGeneration(), routine.name(), weights, cardio, routine.tag()));
            routineIds.put(routine.name(), routineId);
        }
        var assignments = source.week.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new WeeklySchedule.Assignment(e.getKey(), routineIds.get(e.getValue()))).toList();
        BaselineScheduleFixture.apply(context.getBean(WeeklyScheduleService.class), owner.id(), owner.dataGeneration(),
                source.zone.getId(), source.presetName, assignments);
        BaselineScheduleFixture.selectManufacturers(context, owner.id(), owner.dataGeneration(), source.selectedManufacturers);
        var outcomes = new TreeMap<String, Integer>();
        var performed = new TreeMap<String, Integer>();
        int strengthSessions = 0, cardioSessions = 0, mixedSessions = 0;
        int sets = 0, cardio = 0, approvals = 0;
        long cardioMs = 0, timeMs = 0;
        var totalVolume = BigDecimal.ZERO;
        for (var day : plan.days()) {
            for (var sample : day.sessions()) {
                var date = day.date();
                var at = date.atTime(sample.hour(), sample.minute()).atZone(source.zone).toInstant();
                var id = sessionId(plan.version(), day, sample);
                setTime.accept(at);
                var started = sessions.start(owner.id(), new WorkoutSessionRequests.Start(id, owner.dataGeneration(),
                        routineIds.get(sample.routine()), device, at, date, source.zone.getId())).session();
                var facts = facts(started, sample);
                // A restored historical session is imported in one transaction. Its terminal snapshot
                // represents the original workout, not a live editor sitting idle between requests.
                if (PublicDemoAccount.is(owner.id()) && !facts.endedAt.isBefore(at.plus(PublicDemoAccount.IDLE_TIMEOUT))) {
                    var repository = context.getBean(WorkoutSessionRepository.class);
                    var historical = repository.find(owner.id(), generation, id, true).orElseThrow();
                    historical.lastWorkoutSyncedAt = facts.endedAt;
                    repository.flush();
                }
                setTime.accept(facts.endedAt);
                var request = WorkoutSnapshotRequests.finish(BaselineTrainingPlan.JSON.writeValueAsString(Map.of(
                        "dataGeneration", Long.toString(owner.dataGeneration()), "editorDeviceId", device,
                        "writerEpoch", "0", "localRevision", "1", "snapshot", facts.state, "endedAt", facts.endedAt)));
                var ack = snapshots.finish(owner.id(), id, request);
                require(ack.approvalResults().stream().allMatch(r -> r.status().equals("APPLIED")), "Unapplied fixture approval " + date);
                outcomes.merge(ack.achievement().displayStatus().name(), 1, Integer::sum);
                performed.merge(sample.routine(), 1, Integer::sum);
                boolean weight = !facts.state.performedSets().isEmpty();
                boolean endurance = !facts.state.cardioResults().isEmpty();
                if (weight) strengthSessions++;
                if (endurance) cardioSessions++;
                if (weight && endurance) mixedSessions++;
                sets += facts.state.performedSets().size();
                cardio += facts.state.cardioResults().size();
                cardioMs += facts.state.cardioResults().stream().mapToLong(c -> c.result().activeMs()).sum();
                timeMs += Duration.between(at, facts.endedAt).toMillis();
                approvals += ack.approvalResults().size();
                totalVolume = totalVolume.add(facts.volume);
            }
        }
        setTime.accept(plan.today().atStartOfDay(source.zone).plusHours(12).toInstant());
        for (var e : routineIds.entrySet()) {
            var actual = routines.detail(owner.id(), e.getValue(), false).weightPlacements();
            var expected = source.routines.get(e.getKey()).weights();
            for (int i = 0; i < actual.size(); i++) {
                require(new BigDecimal(actual.get(i).approvedWeightKg()).compareTo(expected.get(i).goal()) == 0,
                        "Final approval differs for " + e.getKey() + " slot " + (i + 1));
            }
        }
        return Optional.of(new Results(outcomes, performed, strengthSessions, cardioSessions, mixedSessions,
                sets, cardio, cardioMs, timeMs, approvals, kg(totalVolume)));
    }

    private UUID sessionId(int version, Day day, Session sample) {
        return fixtureId(owner.id() + "/" + owner.dataGeneration() + "/" + version + "/" + day.date() + "/" + sample.routine() + "/" + sample.hour() + "/" + sample.minute());
    }

    Set<UUID> sessionIds(BaselineTrainingPlan.Plan plan) {
        var ids = new HashSet<UUID>();
        plan.days().forEach(d -> d.sessions().forEach(s -> ids.add(sessionId(plan.version(), d, s))));
        return ids;
    }

    private record Facts(State state, Instant endedAt, BigDecimal volume) { }

    private Facts facts(WorkoutSessionResponses.Detail started, Session sample) {
        var initial = started.initialPlan();
        var original = started.snapshot().state();
        var routine = source.routines.get(sample.routine());
        var time = new TimelineBuilder(started.startedAt());
        var sets = new ArrayList<SetValue>();
        var requests = new ArrayList<Approval>();
        var weightTiming = new ArrayList<WeightInterval>();
        var cardio = new ArrayList<WorkoutSnapshotData.Cardio>();
        var volume = BigDecimal.ZERO;
        time.add(WorkoutTiming.Phase.PREPARE_OR_MOVE, 110 + sample.hour(), null);
        for (int i = 0; i < initial.weightExercises().size(); i++) {
            var slot = initial.weightExercises().get(i);
            var pattern = sample.weights().get(i);
            var exercise = slot.sessionExerciseId();
            require(new BigDecimal(slot.approvedWeightKg()).compareTo(pattern.before()) == 0,
                    "Approval continuity failed for " + sample.routine() + " slot " + (i + 1));
            var approval = fixtureId(started.id() + "/approval/" + i);
            boolean change = pattern.before().compareTo(pattern.after()) != 0;
            for (int set = 0; set < pattern.sets().size(); set++) {
                int ordinal = set + 1;
                var actual = pattern.sets().get(set);
                var id = fixtureId(started.id() + "/weight/" + i + "/" + ordinal);
                Instant from = time.at;
                time.add(WorkoutTiming.Phase.WEIGHT, actual.seconds(), exercise);
                weightTiming.add(new WeightInterval(from, time.at, exercise, ordinal, id));
                var approved = set > 0 ? pattern.after() : pattern.before();
                boolean matches = actual.weight().compareTo(approved) == 0;
                var ctx = !matches ? new Context("TODAY_ONLY", null)
                        : set > 0 && change ? new Context("APPROVAL_REQUEST", approval) : new Context("INITIAL_APPROVED", null);
                boolean bodyweight = "BODYWEIGHT".equals(slot.loadType());
                sets.add(new SetValue(id, exercise, ordinal, kg(actual.weight()), actual.reps(), time.at, ctx, slot.manufacturerId(),
                        slot.loadType(), bodyweight ? new BodyweightLoad(kg(actual.weight())) : null));
                if (!routine.weights().get(i).assistance()) volume = volume.add(actual.weight().multiply(BigDecimal.valueOf(actual.reps())));
                time.add(WorkoutTiming.Phase.REST, actual.restSeconds(), exercise);
                if (set == 0 && change) {
                    requests.add(new Approval(approval, exercise, 1, null, Long.parseLong(initial.routineVersion()),
                            kg(pattern.before()), kg(pattern.after()), time.at));
                }
            }
        }
        for (int i = 0; i < sample.cardioCount(); i++) {
            var slot = initial.cardioActivities().get(i);
            var goal = slot.plan();
            var exercise = slot.sessionActivityId();
            time.add(WorkoutTiming.Phase.PREPARE_OR_MOVE, 70 + i * 16, null);
            Instant from = time.at;
            int seconds = goal.targetSeconds() + 30 + (sample.hour() + 13 * i) % 45;
            time.add(WorkoutTiming.Phase.CARDIO, seconds, exercise);
            var distance = goal.targetDistanceKm() == null ? null : kg(new BigDecimal(goal.targetDistanceKm()).add(new BigDecimal("0.08")));
            var measurement = distance == null ? null : new CardioMeasurement(null, "MANUAL", null);
            var value = new CardioValue(seconds * 1000L, seconds * 1000L, false, distance, 118 + i * 7, measurement);
            cardio.add(new WorkoutSnapshotData.Cardio(fixtureId(started.id() + "/cardio/" + i), exercise, "COMPLETED", from, time.at, value));
        }
        var state = new State(original.sessionExercises(), original.appliedPlan(), sets, cardio, List.of(), List.of(),
                requests, weightTiming.isEmpty() ? null : new WeightTiming(1, true, weightTiming), null,
                new WorkoutTiming.Timeline(1, time.at, true, time.intervals));
        return new Facts(state, time.at, volume);
    }

    private static final class TimelineBuilder {
        Instant at;
        final List<WorkoutTiming.Interval> intervals = new ArrayList<>();
        TimelineBuilder(Instant at) { this.at = at; }
        void add(WorkoutTiming.Phase phase, int seconds, UUID slot) {
            var end = at.plusSeconds(seconds);
            intervals.add(new WorkoutTiming.Interval(phase, at, end, slot));
            at = end;
        }
    }

    static void clock(Instant instant) {
        EmailOtpFixtures.CLOCK.advance(Duration.between(EmailOtpFixtures.CLOCK.instant(), instant));
    }
}
