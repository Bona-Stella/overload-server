package com.overload.overload_server.workoutsession;

import com.overload.overload_server.persistence.TransactionExecution;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;
import static com.overload.overload_server.workoutsession.WorkoutRecordData.*;
import static com.overload.overload_server.workoutsession.WorkoutSessionFailure.Reason.*;

@Service
public class WorkoutRecordService {
    private final WorkoutSessionRepository sessions;
    private final WorkoutSnapshotRepository data;
    private final WorkoutAssessment assessments;
    private final WorkoutBenchmarks benchmarks;
    private final Clock clock;
    private final TransactionTemplate writes,reads;

    WorkoutRecordService(WorkoutSessionRepository sessions,WorkoutSnapshotRepository data,WorkoutAssessment assessments,WorkoutBenchmarks benchmarks,
            ObjectProvider<Clock> clocks,@Qualifier("workoutTransactionManager") PlatformTransactionManager manager) {
        this.sessions=sessions;this.data=data;this.assessments=assessments;this.benchmarks=benchmarks;clock=clocks.getIfAvailable(Clock::systemUTC);
        writes=new TransactionTemplate(manager);reads=new TransactionTemplate(manager);
        reads.setReadOnly(true);reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    WorkoutRecordData.Ack edit(UUID owner,UUID id,Edit input) {
        return TransactionExecution.observe("workout-record", "workout.record_edit", writes, ()->{
            var session=lock(owner,id,input.scope());var events=new ArrayList<UUID>();
            var sets=index(data.sets(id),s->s.id);var cardio=index(data.cardio(id),c->c.id);
            for(var correction:input.setCorrections()) {
                var row=present(sets,correction.id());alive(row.deletedAt);
                var before = row.value();
                var load = correction.bodyweightLoad() == null ? before.bodyweightLoad() : correction.bodyweightLoad();
                WorkoutSnapshotRequests.validateBodyweightLoad(row.loadType, load);
                var after = new SetValue(row.id, row.exerciseId, row.ordinal, correction.weightKg(), correction.reps(),
                        row.completedAt, before.weightContext(), row.manufacturerId, row.loadType, load);
                if(!before.equals(after)) {
                    audit(session,"SET",row.id,"CORRECTED",before,after,events);row.apply(after);
                }
            }
            for(var correction:input.cardioCorrections()) {
                var row=present(cardio,correction.id());alive(row.deletedAt);
                if(!row.status.equals("COMPLETED"))throw failure(INVALID_SNAPSHOT);
                var before = row.value();
                var result = CardioMeasurements.correct(before.result(), correction.values());
                var after = new Cardio(row.id, row.activityId, row.status, row.startedAt, row.occurredAt, result);
                WorkoutSnapshotService.validateCardio(session,after,cardioPlan(session,row.activityId));
                if(!before.equals(after)) {
                    audit(session,"CARDIO",row.id,"CORRECTED",before,after,events);row.apply(after);
                }
            }
            for(UUID key:input.deletedPerformedSetIds()) {
                var row=present(sets,key);
                if(row.deletedAt==null) { audit(session,"SET",key,"DELETED",row.value(),null,events);row.deletedAt=now(); }
            }
            for(UUID key:input.deletedCardioResultIds()) {
                var row=present(cardio,key);
                if(row.deletedAt==null) { audit(session,"CARDIO",key,"DELETED",row.value(),null,events);row.deletedAt=now(); }
            }
            changed(session,!events.isEmpty());data.flush();return ack(session,events);
        });
    }

    WorkoutRecordData.Ack delete(UUID owner,UUID id,Scope scope) {
        return TransactionExecution.observe("workout-record", "workout.record_delete", writes, ()->{
            var session=lock(owner,id,scope);var events=new ArrayList<UUID>();
            var at=now();var before=new LinkedHashMap<String,Object>();before.put("deletedAt",null);
            audit(session,"SESSION",id,"DELETED",before,Map.of("deletedAt",at),events);
            session.deletedAt=at;changed(session,true);data.flush();return ack(session,events);
        });
    }

    ProgressAssessment progressAssessment(UUID owner,UUID id) {
        return reads.execute(tx->{
            var session=find(owner,id);
            if(!session.status.equals("ACTIVE"))throw failure(SESSION_NOT_ACTIVE);
            return new ProgressAssessment(owner,Long.toString(session.dataGeneration),id,session.status,Long.toString(session.version),
                    Long.toString(session.writerEpoch),Long.toString(session.localRevision),"PROVISIONAL",
                    session.deload()?List.of("DELOAD_SESSION"):List.of(),session.deload()?null:assessments.progress(session,now()));
        });
    }
    WorkoutBenchmarks.View benchmarks(UUID owner,UUID id) {
        return reads.execute(tx->{
            var session=find(owner,id);
            if(!session.status.equals("ACTIVE")) throw failure(SESSION_NOT_ACTIVE);
            return benchmarks.active(session);
        });
    }
    Changes changes(UUID owner,UUID id) {
        return reads.execute(tx->{
            var session=find(owner,id);
            var events=data.changes(id).stream().map(e->new Change(e.id,e.recordKind,e.recordId,e.changeKind,
                    tree(e.beforeValue),tree(e.afterValue),tree(e.changeContext),e.recordedAt)).toList();
            return new Changes(owner,Long.toString(session.dataGeneration),id,Long.toString(session.version),events);
        });
    }

    private JsonNode cardioPlan(WorkoutSession session,UUID activity) {
        var plan=JSON.readValue(session.appliedPlan,Plan.class).cardioActivities().stream().filter(p->p.sessionActivityId().equals(activity)).findFirst();
        if(plan.isPresent())return plan.get().plan();
        return InitialPlan.read(session.initialPlan).cardioActivities().stream().filter(p->p.sessionActivityId().equals(activity))
                .<JsonNode>map(p->JSON.valueToTree(p.plan())).findFirst().orElseThrow(()->failure(INVALID_SNAPSHOT));
    }
    private WorkoutSession lock(UUID owner,UUID id,Scope scope) {
        if(sessions.generation(owner,true)!=scope.dataGeneration())throw failure(DATA_GENERATION_MISMATCH);
        var session=sessions.find(owner,scope.dataGeneration(),id,true).orElseThrow(()->failure(SESSION_NOT_FOUND));
        sessions.requireSessionWrite(session);closed(session,scope.expectedVersion());return session;
    }
    private WorkoutSession find(UUID owner,UUID id) {
        return sessions.find(owner,sessions.generation(owner,false),id,false).orElseThrow(()->failure(SESSION_NOT_FOUND));
    }
    static void closed(WorkoutSession session,long expected) {
        if(session.deletedAt!=null)throw failure(SESSION_DELETED);
        requireClosed(session);
        if(session.version!=expected)throw failure(SESSION_VERSION_CONFLICT);
    }
    private static void requireClosed(WorkoutSession session) {
        if(!Set.of("FINISHED","AUTO_CLOSED").contains(session.status))throw failure(SESSION_NOT_CLOSED);
    }
    private void changed(WorkoutSession session,boolean changed) {
        if(changed) { if(session.version==Long.MAX_VALUE)throw failure(WRITE_CONFLICT);session.version++;session.updatedAt=now(); }
    }
    private void audit(WorkoutSession session,String kind,UUID record,String change,Object before,Object after,List<UUID> ids) {
        if(session.version==Long.MAX_VALUE)throw failure(WRITE_CONFLICT);
        var context=new LinkedHashMap<String,Object>();context.put("schemaVersion",1);context.put("sessionVersion",Long.toString(session.version+1));
        var event=new RecordChangeEvent(session.id,kind,record,change,before,after,context,now());data.insert(event);ids.add(event.id);
    }
    private WorkoutRecordData.Ack ack(WorkoutSession session,List<UUID> events) {
        return new WorkoutRecordData.Ack(session.userId,Long.toString(session.dataGeneration),session.id,session.status,Long.toString(session.version),
                !events.isEmpty(),List.copyOf(events),session.deletedAt, session.deletedAt == null ? data.achievement(session, data.view(session)).achievement() : null);
    }
    private static void alive(Instant deletedAt) { if(deletedAt!=null)throw failure(RECORD_DELETED); }
    private static <T>T present(Map<UUID,T> items,UUID id) { if(!items.containsKey(id))throw failure(RECORD_NOT_FOUND);return items.get(id); }
    private static <T>Map<UUID,T> index(List<T> items,Function<T,UUID> id) { return items.stream().collect(Collectors.toMap(id,Function.identity())); }
    private static JsonNode tree(String value) { return value==null?null:JSON.readTree(value); }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private static WorkoutSessionFailure failure(WorkoutSessionFailure.Reason reason) { return new WorkoutSessionFailure(reason); }
}
