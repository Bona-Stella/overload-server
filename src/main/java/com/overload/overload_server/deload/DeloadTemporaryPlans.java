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

/** One owner/version boundary for the small, period-scoped plan aggregate. No general routines are created. */
@Service
@Transactional(transactionManager="workoutTransactionManager",readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class DeloadTemporaryPlans {
    public record Content(String label,List<RoutineResponses.Weight> weights,List<RoutineResponses.Cardio> cardio) { }
    public record Executable(UUID periodId,UUID planId,String version,LocalDate date,String timeZone,Content content,JsonNode initialSource) { }
    record Create(long generation,long version,UUID request,LocalDate date,UUID routineId,RoutineRequests.Create content) { }
    record RestDay(long generation,long version,UUID request,LocalDate date,boolean rest) { }
    record Edit(long generation,long version,UUID request,UUID plan,RoutineRequests.Create content) { }
    record Move(long generation,long version,UUID request,UUID plan,LocalDate date,UUID swap) { }
    record Remove(long generation,long version,UUID request,UUID plan) { }
    record Change(long generation,long version,UUID request,Choice choice,String previewToken) {
        Change(long generation,long version,UUID request,Choice choice) { this(generation,version,request,choice,null); }
    }
    private record MethodRequest(long generation,long version,UUID request,Choice choice) { }
    record MethodOptions(UUID userId,String dataGeneration,UUID periodId,String periodVersion,UUID sourcePresetId,
                         String sourcePresetVersion,LocalDate today,LocalDate lastPlanDate,List<Option> options) { }
    record MethodPreview(UUID userId,String dataGeneration,UUID periodId,String periodVersion,Source source,Choice choice,
                         Generated generated,String previewToken) { }
    private record Period(UUID id,String status,long version,LocalDate start,String zone,UUID last,String hash,String source,Method method) { }
    private record Item(UUID id,long version,LocalDate date,Instant deleted,Content content,String initial) { }
    private final JdbcTemplate jdbc;private final DeloadPeriodRepository periods;private final Clock clock;
    private final com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog;
    private final WorkoutSessionRepository sessions;
    private final RoutineRepository routines;
    DeloadTemporaryPlans(JdbcTemplate jdbc, DeloadPeriodRepository periods, ObjectProvider<Clock> clocks,
                         com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog, WorkoutSessionRepository sessions,
                         RoutineRepository routines) {
        this.jdbc = jdbc;
        this.periods = periods;
        this.cardioCatalog = cardioCatalog;
        this.sessions = sessions;
        this.routines = routines;
        clock = clocks.getIfAvailable(Clock::systemUTC);
    }
    public boolean hasActivity(UUID owner,long generation,UUID period) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE user_id=? AND data_generation=? AND deload_period_id=? AND first_deload_activity_at IS NOT NULL)",Boolean.class,owner,generation,period));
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
    Object edit(UUID owner,UUID id,Edit input) {
        var p=lock(owner,input.generation(),id);String hash=DeloadPeriodService.hash(Arrays.asList("EDIT",input));if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        var item=item(id,input.plan());unstarted(item);
        if(p.method()==Method.FREE)validDate(p,item.date());
        var content=requestedContent(input.content(),item.content());
        jdbc.update("UPDATE deload_temporary_plans SET current_plan=?::jsonb,version=version+1 WHERE id=?",DeloadPeriodRepository.JSON.writeValueAsString(content),item.id());finish(p,input.request(),hash);return view(owner,input.generation());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object create(UUID owner,UUID id,Create input) {
        var p=lock(owner,input.generation(),id);
        var hash=DeloadPeriodService.hash(List.of("CREATE_PLAN",input));
        if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        freeDate(p,input.date());
        requireUnassigned(id,input.date());

        Content content;
        String sourceVersion=null;
        Integer sourceWeekday=null;
        if(input.routineId()!=null) {
            var routine=routines.planForWorkoutStart(owner,input.generation(),input.routineId())
                .orElseThrow(()->DeloadPeriodFailure.conflict("DELOAD_SOURCE_ROUTINE_NOT_AVAILABLE"));
            content=validateWeights(new Content(routine.name(),routine.weightPlacements(),routine.cardioPlacements()),routine.weightPlacements());
            sourceVersion=routine.version();
            sourceWeekday=input.date().getDayOfWeek().getValue();
        } else {
            content=requestedContent(input.content(),new Content("",List.of(),List.of()));
        }
        if(content.weights().isEmpty()&&content.cardio().isEmpty())throw DeloadPeriodFailure.invalid();
        var version=sourceVersion;
        var weekday=sourceWeekday;
        var generated=new Plan(content.label(),input.date(),content.weights().stream().map(w->new Weight(
            weekday,input.routineId(),version,w,w.approvedWeightKg()==null?w.initialWeightKg():w.approvedWeightKg(),
            w.setCount(),w.minReps(),w.maxReps())).toList(),
            content.cardio().stream().map(c->new Cardio(weekday,input.routineId(),version,c,c.plan())).toList());
        int position=jdbc.queryForObject("""
            SELECT min(slot) FROM generate_series(0,9) AS slot
            WHERE NOT EXISTS (SELECT 1 FROM deload_temporary_plans WHERE period_id=? AND position=slot AND deleted_at IS NULL)
            """,Integer.class,id);
        jdbc.update("""
            INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan)
            VALUES (?,?,?,?,?,?,?::jsonb)
            """,UUID.randomUUID(),owner,input.generation(),id,position,input.date(),DeloadPeriodRepository.JSON.writeValueAsString(generated));
        clearRest(id,input.date());
        finish(p,input.request(),hash);
        return view(owner,input.generation());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object restDay(UUID owner,UUID id,RestDay input) {
        var p=lock(owner,input.generation(),id);
        var hash=DeloadPeriodService.hash(List.of("REST_DAY",input));
        if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        freeDate(p,input.date());
        requireUnassigned(id,input.date());
        if(input.rest())jdbc.update("INSERT INTO deload_free_rest_days(period_id,rest_date) VALUES (?,?) ON CONFLICT DO NOTHING",id,input.date());
        else clearRest(id,input.date());
        finish(p,input.request(),hash);
        return view(owner,input.generation());
    }
    private void freeDate(Period p,LocalDate date) {
        if(p.method()!=Method.FREE)throw DeloadPeriodFailure.conflict("DELOAD_FREE_REQUIRED");
        validDate(p,date);
    }
    private void requireUnassigned(UUID period,LocalDate date) {
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM deload_temporary_plans WHERE period_id=? AND live_date=?)",
                Boolean.class,period,date)))throw DeloadPeriodFailure.conflict("DELOAD_DATE_OCCUPIED");
    }
    private void clearRest(UUID period,LocalDate date) {
        jdbc.update("DELETE FROM deload_free_rest_days WHERE period_id=? AND rest_date=?",period,date);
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
        return validateWeights(new Content(r.name(),weights,cardio),priorContent.weights());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object move(UUID owner,UUID id,Move input) {
        var p=lock(owner,input.generation(),id);String hash=DeloadPeriodService.hash(Arrays.asList("MOVE",input));if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        var item=item(id,input.plan());unstarted(item);validDate(p,input.date());
        if(p.method()==Method.FREE)validDate(p,item.date());
        var occupied=jdbc.queryForList("SELECT id FROM deload_temporary_plans WHERE period_id=? AND planned_date=? AND deleted_at IS NULL AND id<>?",UUID.class,id,input.date(),item.id());
        if(input.swap()==null&&!occupied.isEmpty()||input.swap()!=null&&(occupied.size()!=1||!occupied.getFirst().equals(input.swap())))throw DeloadPeriodFailure.conflict("DELOAD_DATE_OCCUPIED");
        if(input.swap()!=null){var other=item(id,input.swap());unstarted(other);validDate(p,item.date());jdbc.update("UPDATE deload_temporary_plans SET planned_date=?,version=version+1 WHERE id=?",item.date(),other.id());}
        jdbc.update("UPDATE deload_temporary_plans SET planned_date=?,version=version+1 WHERE id=?",input.date(),item.id());
        if(p.method()==Method.FREE)clearRest(id,input.date());
        finish(p,input.request(),hash);return view(owner,input.generation());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object remove(UUID owner,UUID id,Remove input) {
        var p=lock(owner,input.generation(),id);String hash=DeloadPeriodService.hash(Arrays.asList("DELETE",input));if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        var item=item(id,input.plan());unstarted(item);
        if(p.method()==Method.FREE)validDate(p,item.date());
        jdbc.update("UPDATE deload_temporary_plans SET deleted_at=?,version=version+1 WHERE id=?",Timestamp.from(clock.instant()),item.id());finish(p,input.request(),hash);return view(owner,input.generation());
    }
    MethodOptions methodOptions(UUID owner,UUID id) {
        long generation=periods.generation(owner,false);
        var p=period(owner,generation,id);
        var source=methodSource(owner,generation,p);
        var last=p.start().plusDays(6);
        var options=DeloadPlanGenerator.options(source).stream().map(option -> {
            if(!option.method().schedulesWorkouts())return option;
            var dates=option.suggestedDates();
            if(option.method()==Method.KEEP) {
                var remaining=remainingOriginalDays(source,last);
                if(remaining.days().isEmpty())return noDates(option);
                var preview=previewMethod(p,source,new Choice(Method.KEEP,Split.ORIGINAL,List.of()));
                return new Option(option.method(),option.split(),preview.choice().dates(),preview.generated().ready(),preview.generated().issues());
            }
            if(dates.stream().anyMatch(date->date.isAfter(last))&&!source.today().plusDays(dates.size()-1L).isAfter(last))
                dates=source.today().datesUntil(source.today().plusDays(dates.size())).toList();
            if(dates.stream().anyMatch(date->date.isAfter(last)))return noDates(option);
            return new Option(option.method(),option.split(),dates,option.available(),option.issues());
        }).toList();
        return new MethodOptions(owner,Long.toString(generation),id,Long.toString(p.version()),source.presetId(),source.presetVersion(),source.today(),last,options);
    }
    private static Option noDates(Option option) {
        return new Option(option.method(),option.split(),List.of(),false,List.of(new Issue("DELOAD_INSUFFICIENT_DATES",null)));
    }
    MethodPreview methodPreview(UUID owner,UUID id,DeloadPeriodRequests.MethodPreview input) {
        if(periods.generation(owner,false)!=input.generation())throw DeloadPeriodFailure.conflict("DATA_GENERATION_MISMATCH");
        var p=period(owner,input.generation(),id);
        if(p.version()!=input.version())throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_VERSION_CONFLICT");
        return previewMethod(p,methodSource(owner,input.generation(),p),input.choice());
    }
    private Source methodSource(UUID owner,long generation,Period p) {
        active(p);
        var today=today(p);
        if(today.isAfter(p.start().plusDays(9)))throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_WINDOW_CLOSED");
        if(hasActivity(owner,generation,p.id())||periods.activeWorkout(owner,generation))
            throw DeloadPeriodFailure.conflict("DELOAD_METHOD_FROZEN");
        var original=DeloadPeriodRepository.JSON.readValue(p.source(),Source.class);
        return new Source(owner,Long.toString(generation),p.zone(),today,original.presetId(),original.presetVersion(),original.days(),original.classifications(),original.scheduleVersion());
    }
    private MethodPreview previewMethod(Period p,Source source,Choice choice) {
        var last=p.start().plusDays(6);
        if(choice.method().schedulesWorkouts()&&source.today().isAfter(last))
            throw DeloadPeriodFailure.conflict("DELOAD_GENERATION_WINDOW_CLOSED");
        var generationSource=source;
        var generationChoice=choice;
        if(choice.method()==Method.KEEP) {
            if(choice.split()!=Split.ORIGINAL)throw DeloadPeriodFailure.invalid();
            generationSource=remainingOriginalDays(source,last);
            if(generationSource.days().isEmpty())throw DeloadPeriodFailure.conflict("DELOAD_INSUFFICIENT_DATES");
            generationChoice=new Choice(Method.KEEP,Split.ORIGINAL,List.of());
        }
        var dates=DeloadPlanGenerator.dates(generationSource,generationChoice);
        if(choice.method()==Method.KEEP&&!choice.dates().isEmpty()&&!choice.dates().equals(dates))
            throw DeloadPeriodFailure.conflict("DELOAD_PREVIEW_STALE");
        if(dates.stream().anyMatch(date->date.isAfter(last)))throw DeloadPeriodFailure.conflict("DELOAD_INSUFFICIENT_DATES");
        var generated=DeloadPlanGenerator.generate(generationSource,generationChoice);
        var normalized=new Choice(choice.method(),choice.split(),dates);
        String token=DeloadPeriodService.hash(List.of(p.id(),p.version(),source.today(),normalized,generated));
        return new MethodPreview(source.userId(),source.dataGeneration(),p.id(),Long.toString(p.version()),source,normalized,generated,token);
    }
    private static Source remainingOriginalDays(Source source,LocalDate last) {
        var days=source.days().stream().filter(day->!source.today()
            .plusDays(Math.floorMod(day.weekday()-source.today().getDayOfWeek().getValue(),7)).isAfter(last)).toList();
        return new Source(source.userId(),source.dataGeneration(),source.timeZone(),source.today(),source.presetId(),source.presetVersion(),
            days,source.classifications(),source.scheduleVersion());
    }
    @Transactional(transactionManager="workoutTransactionManager",isolation=Isolation.READ_COMMITTED,readOnly=false)
    Object change(UUID owner,UUID id,Change input) {
        var p=lock(owner,input.generation(),id);
        String hash=input.previewToken()==null?DeloadPeriodService.hash(List.of("METHOD",new MethodRequest(input.generation(),input.version(),input.request(),input.choice())))
            :DeloadPeriodService.hash(List.of("METHOD_PREVIEW",input));
        if(retry(p,input.version(),input.request(),hash))return view(owner,input.generation());
        var source=methodSource(owner,input.generation(),p);
        var preview=previewMethod(p,source,input.choice());
        if(input.previewToken()!=null&&!preview.previewToken().equals(input.previewToken()))throw DeloadPeriodFailure.conflict("DELOAD_PREVIEW_STALE");
        var generated=preview.generated();
        if(!generated.ready())throw DeloadPeriodFailure.conflict("DELOAD_PLAN_REQUIRES_POLICY");
        if(p.method()==Method.FREE&&input.choice().method()==Method.FREE) {
            finish(p,input.request(),hash);
            return view(owner,input.generation());
        }
        var at=clock.instant();
        if(!sessions.abandonClosedDeloadSessions(owner,input.generation(),id,at))throw DeloadPeriodFailure.conflict("WRITE_CONFLICT");
        jdbc.update("UPDATE deload_temporary_plans SET deleted_at=?,version=version+1 WHERE period_id=? AND deleted_at IS NULL AND planned_date>=?",Timestamp.from(at),id,source.today());
        if(p.method()==Method.FREE)jdbc.update("DELETE FROM deload_free_rest_days WHERE period_id=? AND rest_date>=?",id,source.today());
        var occupied=new HashSet<>(jdbc.queryForList("SELECT position FROM deload_temporary_plans WHERE period_id=? AND deleted_at IS NULL",Integer.class,id));
        int position=0;
        for(var plan:generated.plans()){
            while(occupied.contains(position))position++;
            jdbc.update("INSERT INTO deload_temporary_plans(id,user_id,data_generation,period_id,position,planned_date,initial_plan) VALUES (?,?,?,?,?,?,?::jsonb)",UUID.randomUUID(),owner,input.generation(),id,position++,plan.date(),DeloadPeriodRepository.JSON.writeValueAsString(plan));
        }
        jdbc.update("UPDATE deload_periods SET current_method=?,current_split=? WHERE id=?",input.choice().method().name(),input.choice().split().name(),id);finish(p,input.request(),hash);return view(owner,input.generation());
    }
    private Period lock(UUID owner,long generation,UUID id){if(periods.generation(owner,true)!=generation)throw DeloadPeriodFailure.conflict("DATA_GENERATION_MISMATCH");var p=period(owner,generation,id);active(p);if(today(p).isAfter(p.start().plusDays(9)))throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_WINDOW_CLOSED");return p;}
    private Period period(UUID owner,long generation,UUID id){return jdbc.query("SELECT * FROM deload_periods WHERE id=? AND user_id=? AND data_generation=?",(r,i)->new Period(id,r.getString("status"),r.getLong("version"),r.getObject("start_date",LocalDate.class),r.getString("time_zone"),r.getObject("last_change_id",UUID.class),r.getString("last_change_hash"),r.getString("source_snapshot"),Method.valueOf(r.getString("current_method"))),id,owner,generation).stream().findFirst().orElseThrow(()->DeloadPeriodFailure.conflict("DELOAD_PERIOD_NOT_FOUND"));}
    private Item item(UUID period,UUID id){var item=jdbc.query("SELECT * FROM deload_temporary_plans WHERE id=? AND period_id=?",(r,i)->new Item(id,r.getLong("version"),r.getObject("planned_date",LocalDate.class),r.getTimestamp("deleted_at")==null?null:r.getTimestamp("deleted_at").toInstant(),DeloadPeriodRepository.JSON.readValue(r.getString("current_plan"),Content.class),r.getString("initial_plan")),id,period).stream().findFirst().orElseThrow(()->DeloadPeriodFailure.conflict("DELOAD_PLAN_NOT_FOUND"));if(item.deleted()!=null)throw DeloadPeriodFailure.conflict("DELOAD_PLAN_DELETED");return item;}
    private void unstarted(Item item){if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE deload_plan_id=? AND abandoned_at IS NULL)",Boolean.class,item.id())))throw DeloadPeriodFailure.conflict("DELOAD_PLAN_FROZEN");if(item.version()==Long.MAX_VALUE)throw DeloadPeriodFailure.conflict("WRITE_CONFLICT");}
    private void active(Period p){if(!p.status().equals("ACTIVE"))throw DeloadPeriodFailure.conflict("DELOAD_PERIOD_NOT_ACTIVE");}
    private LocalDate today(Period p){return clock.instant().atZone(ZoneId.of(p.zone())).toLocalDate();}
    private void validDate(Period p,LocalDate date){if(date.isBefore(today(p))||date.isBefore(p.start())||date.isAfter(p.start().plusDays(9)))throw DeloadPeriodFailure.conflict("DELOAD_DATE_CONFLICT");}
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
        return new Content(value.label(),List.copyOf(weights),value.cardio());
    }
    private static String marks(int count){return String.join(",",Collections.nCopies(count,"?"));}
}
