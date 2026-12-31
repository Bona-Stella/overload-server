package com.overload.overload_server.deload;

import com.overload.overload_server.routine.*;
import com.overload.overload_server.catalog.StandardExercise.LoadSemantics;
import com.overload.overload_server.workoutsession.WorkoutSessionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static com.overload.overload_server.deload.DeloadPlan.*;

/** Manages the account's deload routines and the active period's dated snapshots under the same owner lock. */
@Service
@Transactional(transactionManager="workoutTransactionManager",readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class DeloadTemporaryPlans {
    public record Content(String label,List<RoutineResponses.Weight> weights,List<RoutineResponses.Cardio> cardio,String tag) { }
    public record Executable(UUID periodId,UUID planId,String version,LocalDate date,String timeZone,Content content,JsonNode initialSource) { }
    record Write(long generation, long version, UUID request) { }
    record DeleteTarget(UUID id, long expectedVersion) { }
    record BulkDelete(Write write, List<DeleteTarget> routines) { }
    record Create(Write write, List<UUID> sourceRoutineIds, RoutineRequests.Create content, boolean automatic) { }
    record Edit(Write write, UUID routine, RoutineRequests.Create content) { }
    record Retain(Write write, UUID routine, boolean retained) { }
    record Assignment(LocalDate date, UUID routineId) { }
    record Schedule(Write write, List<Assignment> assignments) { }
    record ScheduleChange(Schedule schedule, boolean swap) { }
    record Change(long generation,long version,UUID request,Choice choice,String previewToken) {
        Change(long generation,long version,UUID request,Choice choice) { this(generation,version,request,choice,null); }
    }
    record MethodOptions(UUID userId,String dataGeneration,UUID periodId,String periodVersion,UUID sourcePresetId,
                         String sourcePresetVersion,LocalDate today,List<LocalDate> availableDates,List<Option> options) { }
    record MethodPreview(UUID userId,String dataGeneration,UUID periodId,String periodVersion,Source source,Choice choice,
                         Generated generated,String previewToken) { }
    private record Period(UUID id,String status,long version,LocalDate start,String zone,UUID last,String hash,String source) { }
    private record Item(UUID id,long version,LocalDate date,Instant deleted,Content content,String initial) { }
    private final JdbcTemplate jdbc;private final DeloadPeriodRepository periods;private final Clock clock;
    private final com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog;
    private final WorkoutSessionRepository sessions;
    private final RoutineRepository routines;
    private final DeloadPolicyRepository policies;
    DeloadTemporaryPlans(JdbcTemplate jdbc, DeloadPeriodRepository periods, ObjectProvider<Clock> clocks,
                         com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog, WorkoutSessionRepository sessions,
                         RoutineRepository routines, DeloadPolicyRepository policies) {
        this.jdbc = jdbc;
        this.periods = periods;
        this.cardioCatalog = cardioCatalog;
        this.sessions = sessions;
        this.routines = routines;
        this.policies = policies;
        clock = clocks.getIfAvailable(Clock::systemUTC);
    }
    private Set<LocalDate> performedDates(UUID period) {
        return new HashSet<>(jdbc.queryForList("""
            SELECT DISTINCT workout_date FROM workout_sessions
            WHERE deload_period_id=? AND had_deload_activity
            """, LocalDate.class, period));
    }
    /** The caller already owns FOR UPDATE in a workout transaction. */
    @Transactional(transactionManager="workoutTransactionManager",propagation=Propagation.MANDATORY)
    public Executable forStart(UUID owner,long generation,UUID plan,long expected,LocalDate date,String zone,Instant started) {
        var ids=jdbc.queryForList("SELECT period_id FROM deload_temporary_plans WHERE id=? AND user_id=? AND data_generation=?",UUID.class,plan,owner,generation);
        if(ids.isEmpty())throw DeloadPeriodFailure.conflict("DELOAD_PLAN_NOT_FOUND");
        var period=period(owner,generation,ids.getFirst());active(period);var item=item(period.id(),plan);unstarted(item);var today=today(period);
        if(item.version()!=expected)throw DeloadPeriodFailure.conflict("DELOAD_PLAN_VERSION_CONFLICT");
        if(!zone.equals(period.zone())||!date.equals(today)||!date.equals(item.date())||started.isBefore(period.start().atStartOfDay(ZoneId.of(zone)).toInstant())||date.isAfter(period.start().plusDays(9)))throw DeloadPeriodFailure.conflict("DELOAD_DATE_CONFLICT");
        var content=validateWeights(item.content(), item.content().weights());
        return new Executable(period.id(),plan,Long.toString(item.version()),item.date(),zone,content,DeloadPeriodRepository.JSON.readTree(item.initial()));
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object create(UUID owner, UUID id, Create input) {
        var write = input.write();
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("CREATE_ROUTINE", input));
        if (retry(period, write, hash)) return view(owner, write.generation());
        if (input.sourceRoutineIds().isEmpty()) {
            var content = requestedContent(input.content(), new Content("", List.of(), List.of(), null));
            periods.insertRoutine(owner, write.generation(), content, !input.automatic(), clock.instant());
        } else {
            var now = clock.instant();
            var reduction = policies.current(owner, write.generation()).policy().reduction();
            for (UUID sourceId : input.sourceRoutineIds()) {
                var source = routines.planForWorkoutStart(owner, write.generation(), sourceId)
                    .orElseThrow(() -> DeloadPeriodFailure.conflict("DELOAD_SOURCE_ROUTINE_NOT_AVAILABLE"));
                periods.insertRecommendedRoutine(owner, write.generation(), DeloadPlanGenerator.reducedRoutine(source, reduction), now);
            }
        }
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object edit(UUID owner, UUID id, Edit input) {
        var write = input.write();
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("EDIT_ROUTINE", input));
        if (retry(period, write, hash)) return view(owner, write.generation());
        var routine = periods.routine(owner, write.generation(), input.routine());
        var content = requestedContent(input.content(), routine.content());
        var encoded = DeloadPeriodRepository.JSON.writeValueAsString(content);
        jdbc.update("""
            UPDATE deload_routines SET content=?::jsonb,version=version+1,updated_at=greatest(updated_at,?)
            WHERE id=?
            """, encoded, Timestamp.from(clock.instant()), routine.id());
        jdbc.update("""
            UPDATE deload_temporary_plans p SET current_plan=?::jsonb,version=version+1
            WHERE p.period_id=? AND p.routine_id=? AND p.deleted_at IS NULL AND p.planned_date>=?
              AND NOT EXISTS (SELECT 1 FROM workout_sessions s WHERE s.deload_plan_id=p.id AND s.abandoned_at IS NULL)
            """, encoded, id, routine.id(), today(period));
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object retain(UUID owner, UUID id, Retain input) {
        var write = input.write();
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("RETAIN_ROUTINE", input));
        if (retry(period, write, hash)) return view(owner, write.generation());
        var routine = periods.routine(owner, write.generation(), input.routine());
        jdbc.update("""
            UPDATE deload_routines SET retained=?,version=version+1,updated_at=greatest(updated_at,?)
            WHERE id=? AND retained IS DISTINCT FROM ?
            """, input.retained(), Timestamp.from(clock.instant()), routine.id(), input.retained());
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object remove(UUID owner, UUID id, UUID routineId, Write write) {
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("DELETE_ROUTINE", routineId, write));
        if (retry(period, write, hash)) return view(owner, write.generation());
        periods.routine(owner, write.generation(), routineId);
        deleteRoutine(id, routineId, today(period), Timestamp.from(clock.instant()));
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object bulkDelete(UUID owner, UUID id, BulkDelete input) {
        var write = input.write();
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("DELETE_ROUTINES", input));
        if (retry(period, write, hash)) return view(owner, write.generation());
        for (var target : input.routines()) {
            var routine = periods.routine(owner, write.generation(), target.id());
            if (!routine.version().equals(Long.toString(target.expectedVersion()))) {
                throw DeloadPeriodFailure.conflict("DELOAD_ROUTINE_VERSION_CONFLICT");
            }
        }
        var today = today(period);
        var at = Timestamp.from(clock.instant());
        for (var target : input.routines()) deleteRoutine(id, target.id(), today, at);
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    private void deleteRoutine(UUID period, UUID routine, LocalDate today, Timestamp at) {
        jdbc.update("""
            UPDATE deload_temporary_plans p SET deleted_at=?,version=version+1
            WHERE p.period_id=? AND p.routine_id=? AND p.deleted_at IS NULL AND p.planned_date>=?
              AND NOT EXISTS (SELECT 1 FROM workout_sessions s WHERE s.deload_plan_id=p.id AND s.abandoned_at IS NULL)
            """, at, period, routine, today);
        jdbc.update("DELETE FROM deload_routines WHERE id=?", routine);
    }

    private Content requestedContent(RoutineRequests.Create r,Content priorContent) {
        var weights=r.weightPlacements().stream().map(w->new RoutineResponses.Weight(w.id(),w.standardExerciseId(),"",w.manufacturerId(),w.loadType(),w.setCount(),w.minReps(),w.maxReps(),w.initialWeightKg().toPlainString(),null,null)).toList();
        var cardio=r.cardioPlacements().stream().map(c->{var v=c.plan();return new RoutineResponses.Cardio(c.id(),new RoutineResponses.Plan(v.kind(),v.name(),v.targetSeconds(),decimal(v.targetDistanceKm()),v.intensityMode()==null?null:new RoutineResponses.Intensity(v.intensityMode(),decimal(v.intensityValue())),decimal(v.inclinePercent()),decimal(v.resistance()),v.activityId(),v.standardExerciseId(),v.heartRateBpm(),v.cadence()),null);}).toList();
        var existingCardio = new HashMap<UUID, RoutineResponses.Plan>();
        for (var prior : priorContent.cardio()) existingCardio.put(prior.id(), prior.plan());
        for (int i = 0; i < cardio.size(); i++) {
            var candidate = cardio.get(i);
            var prior = existingCardio.get(candidate.id());
            if (prior == null ? !cardioCatalog.selectable(r.cardioPlacements().get(i).plan())
                    : !candidate.plan().sameCardioIdentity(prior)) {
                throw DeloadPeriodFailure.conflict("DELOAD_EXERCISE_UNAVAILABLE");
            }
        }
        if (weights.isEmpty() && cardio.isEmpty()) throw DeloadPeriodFailure.invalid();
        return validateWeights(new Content(r.name(),weights,cardio,r.tag()),priorContent.weights());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object schedule(UUID owner, UUID id, ScheduleChange change) {
        var input = change.schedule();
        var write = input.write();
        var period = lock(owner, write.generation(), id);
        var hash = DeloadPeriodService.hash(List.of(change.swap() ? "SCHEDULE_SWAP" : "SCHEDULE", input));
        if (retry(period, write, hash)) return view(owner, write.generation());
        var at = clock.instant();
        var today = at.atZone(ZoneId.of(period.zone())).toLocalDate();
        if (change.swap()) {
            swap(period, input.assignments(), today, at);
        } else {
            replaceAssignments(owner, period, input, today, at);
        }
        finish(period, write.request(), hash);
        return view(owner, write.generation());
    }

    private void replaceAssignments(UUID owner, Period period, Schedule input, LocalDate today, Instant at) {
        var write = input.write();
        if (periods.activeWorkout(owner, write.generation())) throw DeloadPeriodFailure.conflict("ACTIVE_SESSION_EXISTS");
        var frozen = performedDates(period.id());
        var end = scheduleEnd(period, today);
        for (var assignment : input.assignments()) {
            if (assignment.date().isBefore(today) || assignment.date().isBefore(period.start()) || assignment.date().isAfter(end)) {
                throw DeloadPeriodFailure.conflict("DELOAD_DATE_CONFLICT");
            }
            if (frozen.contains(assignment.date())) throw DeloadPeriodFailure.conflict("DELOAD_PLAN_FROZEN");
            clearAssignment(owner, write.generation(), period, assignment.date(), at);
            if (assignment.routineId() != null) {
                var routine = periods.routine(owner, write.generation(), assignment.routineId());
                var content = routine.content();
                var snapshot = new Plan(content.label(), assignment.date(), content.weights().stream().map(w ->
                    new Weight(null, null, null, w, w.initialWeightKg(), w.setCount(), w.minReps(), w.maxReps())).toList(),
                    content.cardio().stream().map(c -> new Cardio(null, null, null, c, c.plan())).toList());
                periods.insertAssignment(owner, write.generation(), period.id(), period.start(), routine.id(), snapshot);
            }
        }
    }

    private record SwapOrigin(UUID id, UUID routineId) { }

    private void swap(Period period, List<Assignment> assignments, LocalDate today, Instant at) {
        if (today.isAfter(period.start().plusDays(9))) {
            throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_WINDOW_CLOSED");
        }
        var end = scheduleEnd(period, today);
        var firstDate = today.isAfter(period.start().plusDays(6)) ? period.start().plusDays(7) : period.start();
        var first = assignments.get(0);
        var second = assignments.get(1);
        for (var assignment : assignments) {
            if (assignment.date().isBefore(firstDate) || assignment.date().isAfter(end)) {
                throw DeloadPeriodFailure.conflict("DELOAD_DATE_CONFLICT");
            }
        }
        var left = swapOrigin(period.id(), first.date());
        var right = swapOrigin(period.id(), second.date());
        if ((left == null && right == null)
                || !Objects.equals(first.routineId(), right == null ? null : right.routineId())
                || !Objects.equals(second.routineId(), left == null ? null : left.routineId())) {
            throw DeloadPeriodFailure.invalid();
        }

        // Retire the assignments without calling the closed-session cleanup path.
        jdbc.update("""
            UPDATE deload_temporary_plans SET deleted_at=?,version=version+1
            WHERE period_id=? AND deleted_at IS NULL AND planned_date IN (?,?)
            """, Timestamp.from(at), period.id(), first.date(), second.date());
        if (right != null) copyAssignment(right.id(), period.start(), first.date());
        if (left != null) copyAssignment(left.id(), period.start(), second.date());
    }

    private SwapOrigin swapOrigin(UUID period, LocalDate date) {
        return jdbc.query("""
            SELECT id,routine_id FROM deload_temporary_plans
            WHERE period_id=? AND planned_date=? AND deleted_at IS NULL
            """, (row, index) -> new SwapOrigin(row.getObject("id", UUID.class), row.getObject("routine_id", UUID.class)),
            period, date).stream().findFirst().orElse(null);
    }

    private void copyAssignment(UUID origin, LocalDate start, LocalDate date) {
        var id = UUID.randomUUID();
        int position = Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(start, date));
        jdbc.update("""
            INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan,routine_id)
            SELECT ?,user_id,data_generation,period_id,?,?,
                jsonb_set(initial_plan,'{date}',to_jsonb(?::date)),routine_id
            FROM deload_temporary_plans WHERE id=?
            """, id, position, date, date, origin);
        // INSERT derives current_plan from initial_plan. Carry forward any later goal edits on the assignment.
        jdbc.update("""
            UPDATE deload_temporary_plans target SET current_plan=source.current_plan
            FROM deload_temporary_plans source
            WHERE target.id=? AND source.id=? AND target.current_plan IS DISTINCT FROM source.current_plan
            """, id, origin);
    }

    private void clearAssignment(UUID owner, long generation, Period period, LocalDate date, Instant at) {
        if (!sessions.abandonClosedDeloadSessions(owner, generation, period.id(), date, at))
            throw DeloadPeriodFailure.conflict("DELOAD_PLAN_FROZEN");
        jdbc.update("""
            UPDATE deload_temporary_plans SET deleted_at=?,version=version+1
            WHERE period_id=? AND planned_date=? AND deleted_at IS NULL
            """, Timestamp.from(at), period.id(), date);
    }

    MethodOptions methodOptions(UUID owner, UUID id) {
        long generation = periods.generation(owner, false);
        var period = period(owner, generation, id);
        var source = methodSource(owner, generation, period);
        var available = availableDates(period, source.today());
        var reduction = policies.current(owner, generation).policy().reduction();
        var options = DeloadPlanGenerator.options(source, reduction).stream().map(option -> {
            if (!option.method().schedulesWorkouts()) return option;
            var dates = suggestedDates(source, available, option.method(), option.suggestedDates());
            if (dates.isEmpty()) return new Option(option.method(), option.split(), List.of(), false,
                List.of(new Issue("DELOAD_INSUFFICIENT_DATES", null)));
            var preview = previewMethod(period, source, available, new Choice(option.method(), option.split(), dates), reduction);
            return new Option(option.method(), option.split(), dates, preview.generated().ready(), preview.generated().issues());
        }).toList();
        return new MethodOptions(owner, Long.toString(generation), id, Long.toString(period.version()),
            source.presetId(), source.presetVersion(), source.today(), available, options);
    }

    MethodPreview methodPreview(UUID owner, UUID id, DeloadPeriodRequests.MethodPreview input) {
        if (periods.generation(owner, false) != input.generation()) throw DeloadPeriodFailure.conflict("DATA_GENERATION_MISMATCH");
        var period = period(owner, input.generation(), id);
        if (period.version() != input.version()) throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_VERSION_CONFLICT");
        var source = methodSource(owner, input.generation(), period);
        var reduction = policies.current(owner, input.generation()).policy().reduction();
        return previewMethod(period, source, availableDates(period, source.today()), input.choice(), reduction);
    }

    private Source methodSource(UUID owner, long generation, Period p) {
        active(p);
        var today = today(p);
        if (today.isAfter(p.start().plusDays(9))) throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_WINDOW_CLOSED");
        if (periods.activeWorkout(owner, generation)) throw DeloadPeriodFailure.conflict("DELOAD_METHOD_FROZEN");
        var original = DeloadPeriodRepository.JSON.readValue(p.source(), Source.class);
        return new Source(owner, Long.toString(generation), p.zone(), today, original.presetId(), original.presetVersion(),
            original.days(), original.classifications(), original.scheduleVersion());
    }

    private List<LocalDate> availableDates(Period period, LocalDate today) {
        var frozen = performedDates(period.id());
        return today.datesUntil(scheduleEnd(period, today).plusDays(1)).filter(date -> !frozen.contains(date)).toList();
    }

    private static LocalDate scheduleEnd(Period period, LocalDate today) {
        var recommendedEnd = period.start().plusDays(6);
        return today.isAfter(recommendedEnd) ? period.start().plusDays(9) : recommendedEnd;
    }

    private static LocalDate originalDate(Source source, Day day) {
        return source.today().plusDays(Math.floorMod(day.weekday() - source.today().getDayOfWeek().getValue(), 7));
    }

    private static List<LocalDate> suggestedDates(Source source, List<LocalDate> available, Method method, List<LocalDate> suggested) {
        if (method == Method.KEEP)
            return source.days().stream().map(day -> originalDate(source, day)).filter(available::contains).toList();
        int count = method == Method.THREE ? 3 : 2;
        if (available.size() < count) return List.of();
        return available.containsAll(suggested) && suggested.size() == count ? suggested : available.subList(0, count);
    }

    private MethodPreview previewMethod(Period p, Source source, List<LocalDate> available, Choice choice, DeloadPolicy.Reduction reduction) {
        if (!DeloadPlanGenerator.allowed(source.days().size(), choice)) throw DeloadPeriodFailure.invalid();
        var dates = choice.dates();
        var generationSource = source;
        if (choice.method() == Method.KEEP) {
            var days = source.days().stream().filter(day -> available.contains(originalDate(source, day))).toList();
            if (days.isEmpty()) throw DeloadPeriodFailure.conflict("DELOAD_INSUFFICIENT_DATES");
            var originalDates = days.stream().map(day -> originalDate(source, day)).toList();
            if (dates.isEmpty()) dates = originalDates;
            if (!originalDates.equals(dates)) throw DeloadPeriodFailure.conflict("DELOAD_PREVIEW_STALE");
            generationSource = new Source(source.userId(), source.dataGeneration(), source.timeZone(), source.today(),
                source.presetId(), source.presetVersion(), days, source.classifications(), source.scheduleVersion());
        } else {
            int count = switch (choice.method()) { case THREE -> 3; case TWO -> 2; default -> 0; };
            if (dates.size() != count || new HashSet<>(dates).size() != count || !available.containsAll(dates))
                throw DeloadPeriodFailure.conflict("DELOAD_INSUFFICIENT_DATES");
        }
        var normalized = new Choice(choice.method(), choice.split(), dates);
        var generated = DeloadPlanGenerator.generate(generationSource, normalized, dates, reduction);
        var evidence = new ArrayList<Object>(List.of(DeloadPeriodService.PREVIEW_TOKEN_VERSION, p.id(), p.version(), source.today(), available, normalized, generated));
        if (choice.method().schedulesWorkouts()) evidence.add(reduction);
        String token = DeloadPeriodService.hash(evidence);
        return new MethodPreview(source.userId(), source.dataGeneration(), p.id(), Long.toString(p.version()),
            source, normalized, generated, token);
    }

    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object change(UUID owner, UUID id, Change input) {
        var period = lock(owner, input.generation(), id);
        var hash = DeloadPeriodService.hash(List.of("METHOD", input));
        if (retry(period, input.version(), input.request(), hash)) return view(owner, input.generation());
        var source = methodSource(owner, input.generation(), period);
        var available = availableDates(period, source.today());
        var reduction = policies.current(owner, input.generation()).policy().reduction();
        var preview = previewMethod(period, source, available, input.choice(), reduction);
        if (!preview.previewToken().equals(input.previewToken())) throw DeloadPeriodFailure.conflict("DELOAD_PREVIEW_STALE");
        if (!preview.generated().ready()) throw DeloadPeriodFailure.conflict("DELOAD_PLAN_REQUIRES_POLICY");
        var at = clock.instant();
        for (var date : available) clearAssignment(owner, input.generation(), period, date, at);
        periods.insertRecommendations(owner, input.generation(), id, period.start(), preview.generated(), at);
        jdbc.update("UPDATE deload_periods SET current_method=?,current_split=? WHERE id=?",
            input.choice().method().name(),input.choice().split().name(),id);
        finish(period, input.request(), hash);
        return view(owner, input.generation());
    }

    private Period lock(UUID owner,long generation,UUID id){if(periods.generation(owner,true)!=generation)throw DeloadPeriodFailure.conflict("DATA_GENERATION_MISMATCH");var p=period(owner,generation,id);active(p);if(today(p).isAfter(p.start().plusDays(9)))throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_WINDOW_CLOSED");return p;}
    private Period period(UUID owner,long generation,UUID id){return jdbc.query("SELECT * FROM deload_periods WHERE id=? AND user_id=? AND data_generation=?",(r,i)->new Period(id,r.getString("status"),r.getLong("version"),r.getObject("start_date",LocalDate.class),r.getString("time_zone"),r.getObject("last_change_id",UUID.class),r.getString("last_change_hash"),r.getString("source_snapshot")),id,owner,generation).stream().findFirst().orElseThrow(()->DeloadPeriodFailure.conflict("DELOAD_PERIOD_NOT_FOUND"));}
    private Item item(UUID period,UUID id){var item=jdbc.query("SELECT * FROM deload_temporary_plans WHERE id=? AND period_id=?",(r,i)->new Item(id,r.getLong("version"),r.getObject("planned_date",LocalDate.class),r.getTimestamp("deleted_at")==null?null:r.getTimestamp("deleted_at").toInstant(),DeloadPeriodRepository.JSON.readValue(r.getString("current_plan"),Content.class),r.getString("initial_plan")),id,period).stream().findFirst().orElseThrow(()->DeloadPeriodFailure.conflict("DELOAD_PLAN_NOT_FOUND"));if(item.deleted()!=null)throw DeloadPeriodFailure.conflict("DELOAD_PLAN_DELETED");return item;}
    private void unstarted(Item item){if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE deload_plan_id=? AND abandoned_at IS NULL)",Boolean.class,item.id())))throw DeloadPeriodFailure.conflict("DELOAD_PLAN_FROZEN");if(item.version()==Long.MAX_VALUE)throw DeloadPeriodFailure.conflict("WRITE_CONFLICT");}
    private void active(Period p){if(!p.status().equals("ACTIVE"))throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_NOT_ACTIVE");}
    private LocalDate today(Period p){return clock.instant().atZone(ZoneId.of(p.zone())).toLocalDate();}
    private boolean retry(Period period, Write write, String hash) {
        return retry(period, write.version(), write.request(), hash);
    }
    private boolean retry(Period p,long version,UUID request,String hash){if(request.equals(p.last())){if(!hash.equals(p.hash()))throw DeloadPeriodFailure.conflict("DELOAD_REQUEST_CONFLICT");return true;}if(p.version()!=version)throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_VERSION_CONFLICT");if(version==Long.MAX_VALUE)throw DeloadPeriodFailure.conflict("WRITE_CONFLICT");return false;}
    private void finish(Period p,UUID request,String hash){jdbc.update("UPDATE deload_periods SET version=version+1,last_change_id=?,last_change_hash=?,updated_at=greatest(updated_at,?) WHERE id=?",request,hash,Timestamp.from(clock.instant()),p.id());}
    private Object view(UUID owner,long generation){return new DeloadPeriodService.Current(owner,Long.toString(generation),periods.active(owner,generation).orElseThrow());}
    private static String decimal(java.math.BigDecimal n){return n==null?null:n.stripTrailingZeros().toPlainString();}
    private record CatalogWeight(String name, boolean selectable, LoadSemantics loadSemantics) { }

    private Content validateWeights(Content value, List<RoutineResponses.Weight> existingWeights) {
        var existing = new HashMap<UUID, UUID>();
        for (var weight : existingWeights) existing.put(weight.id(), weight.standardExerciseId());
        var ids = value.weights().stream().map(RoutineResponses.Weight::standardExerciseId).distinct().sorted().toList();
        var catalogWeights = new HashMap<UUID, CatalogWeight>();
        if (!ids.isEmpty()) {
            jdbc.query("""
                    SELECT id, name, is_active AND muscle_targets_reviewed AND splits_reviewed AND record_method='SETS_REPS'
                        AND front_back_split IS NOT NULL AND ppl_split IS NOT NULL AND reviewed_region_code IS NOT NULL
                        AND catalog_has_first_primary(id), load_semantics
                    FROM standard_exercise WHERE id IN (%s) ORDER BY id FOR SHARE
                    """.formatted(marks(ids.size())), (org.springframework.jdbc.core.RowCallbackHandler) row ->
                    catalogWeights.put(row.getObject(1, UUID.class), new CatalogWeight(row.getString(2), row.getBoolean(3), row.getString(4) == null ? null : LoadSemantics.valueOf(row.getString(4)))), ids.toArray());
        }
        var manufacturers=value.weights().stream().map(RoutineResponses.Weight::manufacturerId).filter(Objects::nonNull).distinct().toList();
        if(!manufacturers.isEmpty()&&jdbc.queryForList("SELECT id FROM manufacturer WHERE id IN("+marks(manufacturers.size())+")",UUID.class,manufacturers.toArray()).size()!=manufacturers.size())throw DeloadPeriodFailure.invalid();
        var weights=new ArrayList<RoutineResponses.Weight>();
        for(var w:value.weights()) {
            var definition = catalogWeights.get(w.standardExerciseId());
            boolean preserved = w.standardExerciseId().equals(existing.get(w.id()));
            if (definition == null || (!preserved && !definition.selectable())) {
                throw DeloadPeriodFailure.conflict("DELOAD_EXERCISE_UNAVAILABLE");
            }
            if (definition.loadSemantics() == null || !definition.loadSemantics().allows(w.loadType())) {
                throw DeloadPeriodFailure.invalid();
            }
            weights.add(new RoutineResponses.Weight(w.id(),w.standardExerciseId(),definition.name(),w.manufacturerId(),w.loadType(),w.setCount(),w.minReps(),w.maxReps(),w.initialWeightKg(),w.approvedWeightKg(),null,definition.loadSemantics()));
        }
        return new Content(value.label(),List.copyOf(weights),value.cardio(),value.tag());
    }
    private static String marks(int count){return String.join(",",Collections.nCopies(count,"?"));}
}
