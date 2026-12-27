package com.overload.overload_server.workoutsession;

import com.overload.overload_server.observability.JobObservability;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.persistence.TransactionExecution;
import com.overload.overload_server.routine.RoutineRepository;
import com.overload.overload_server.routine.WorkoutCalendarRepository;
import com.overload.overload_server.deload.DeloadAnalysisService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import static com.overload.overload_server.workoutsession.WorkoutSessionFailure.Reason.*;

@Service
public class WorkoutSessionService {
    private final WorkoutSessionRepository sessions;
    private final ClosedRecordRepository closedRecords;
    private final RoutineRepository routines;
    private final WorkoutSnapshotRepository snapshots;
    private final Clock clock;
    private final WorkoutCalendarRepository calendars;
    private final DeloadAnalysisService analysis;
    private final com.overload.overload_server.deload.DeloadTemporaryPlans temporary;
    private final TransactionTemplate starts, writes, reads;

    WorkoutSessionService(WorkoutSessionRepository sessions, ClosedRecordRepository closedRecords, RoutineRepository routines, WorkoutSnapshotRepository snapshots,WorkoutCalendarRepository calendars,ObjectProvider<Clock> clocks,DeloadAnalysisService analysis,
                          @Qualifier("workoutTransactionManager") PlatformTransactionManager manager,com.overload.overload_server.deload.DeloadTemporaryPlans temporary) {
        this.temporary=temporary;
        this.closedRecords = closedRecords;
        this.sessions = sessions; this.routines = routines; this.snapshots=snapshots;this.calendars=calendars;this.analysis=analysis; this.clock = clocks.getIfAvailable(Clock::systemUTC);
        starts = new TransactionTemplate(manager); starts.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        writes = new TransactionTemplate(manager);
        reads = new TransactionTemplate(manager); reads.setReadOnly(true); reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    WorkoutSessionResponses.Started startDeload(UUID owner,WorkoutSessionRequests.DeloadStart request) {
        return TransactionExecution.observe("workout-session", "workout.start_deload", starts,()->{
            var input=request.facts();if(sessions.lockOwnerForStart(owner)!=input.dataGeneration())throw new WorkoutSessionFailure(DATA_GENERATION_MISMATCH);
            if(sessions.exists(owner,input.dataGeneration(),input.id())) {
                var old=find(owner,input.dataGeneration(),input.id(),true);
                if(!old.deload()||!old.deloadPlanId.equals(request.planId())||!old.startedDeviceId.equals(input.editorDeviceId())||!old.startedAt.equals(input.startedAt())||!old.workoutDate.equals(input.workoutDate())||!old.startedTimeZone.equals(input.startedTimeZone())||!InitialPlan.read(old.initialPlan).routineVersion().equals(Long.toString(request.planVersion())))throw new WorkoutSessionFailure(SESSION_ID_CONFLICT);
                sessions.expireIfDue(old, clock.instant());sessions.flush();return new WorkoutSessionResponses.Started(false,response(old));
            }
            requireStartClock(input);
            if(sessions.occupied(input.id()))throw new WorkoutSessionFailure(SESSION_ID_CONFLICT);
            var active=sessions.activeId(owner,input.dataGeneration());
            if(active.isPresent()&&sessions.activeNotDue(owner,input.dataGeneration(),clock.instant()))throw new WorkoutSessionFailure(ACTIVE_SESSION_EXISTS);
            var plan=temporary.forStart(owner,input.dataGeneration(),request.planId(),request.planVersion(),input.workoutDate(),input.startedTimeZone(),input.startedAt());
            if(active.isPresent()){var old=find(owner,input.dataGeneration(),active.get(),true);sessions.expireIfDue(old, clock.instant());sessions.flush();if(old.status.equals("ACTIVE"))throw new WorkoutSessionFailure(ACTIVE_SESSION_EXISTS);}
            var session=WorkoutSession.start(owner,input,InitialPlan.deload(plan),clock.instant());session.deloadPeriodId=plan.periodId();session.deloadPlanId=plan.planId();
            sessions.insert(session);sessions.flush();snapshots.initialize(session);sessions.flush();return new WorkoutSessionResponses.Started(true,response(session));
        }, value -> value.created() ? "APPLIED" : "CONFIRMED_EXISTING");
    }
    Object period(UUID owner,UUID id){return TransactionExecution.execute(reads,()->{long g=sessions.generation(owner,false);return java.util.Map.of("userId",owner,"dataGeneration",Long.toString(g),"periodId",id,"sessions",sessions.period(owner,g,id).stream().map(this::response).toList());});}
    WorkoutSessionResponses.Detail abandon(UUID owner,UUID id,WorkoutSessionRequests.Abandon input) {
        return TransactionExecution.observe("workout-session", "workout.abandon", starts,()->{
            if(sessions.lockOwnerForStart(owner)!=input.generation())throw new WorkoutSessionFailure(DATA_GENERATION_MISMATCH);
            var session=find(owner,input.generation(),id,true);
            if(!session.editorDeviceId.equals(input.device())||session.writerEpoch!=input.epoch())throw new WorkoutSessionFailure(EDITOR_OWNERSHIP_LOST);
            if(session.localRevision!=input.revision())throw new WorkoutSessionFailure(REVISION_STALE);
            if(session.deload()?session.abandonedAt!=null:session.cancelled()){if(input.version()==Long.MAX_VALUE||session.version!=input.version()+1)throw new WorkoutSessionFailure(SESSION_VERSION_CONFLICT);return response(session);}
            if(!session.deload()&&session.deletedAt!=null)throw new WorkoutSessionFailure(SESSION_DELETED);
            if(!session.deload()&&!session.status.equals("ACTIVE"))throw new WorkoutSessionFailure(session.status.equals("AUTO_CLOSED")?SESSION_AUTO_CLOSED:SESSION_NOT_ACTIVE);
            if(session.version!=input.version())throw new WorkoutSessionFailure(SESSION_VERSION_CONFLICT);
            if(session.deload()&&sessions.hadActivity(id))throw new WorkoutSessionFailure(DELOAD_ACTIVITY_RECORDED);
            if(session.version==Long.MAX_VALUE)throw new WorkoutSessionFailure(WRITE_CONFLICT);
            var at=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if(!session.deload()){
                session.cancel(at);sessions.flush();
                // The deletion trigger erased the stored plan and performances. Answer with what is left.
                sessions.refresh(session);
                return response(session);
            }
            session.markDeloadAbandoned(at);
            sessions.flush();
            return response(session);
        });
    }

    WorkoutSessionResponses.Started start(UUID owner, WorkoutSessionRequests.Start input) {
        return TransactionExecution.observe("workout-session", "workout.start", starts, () -> {
            // Serialize START with source/schedule management before reading any source state.
            if(sessions.lockOwnerForStart(owner)!=input.dataGeneration())throw new WorkoutSessionFailure(DATA_GENERATION_MISMATCH);
            if (sessions.exists(owner,input.dataGeneration(),input.id())) {
                var previous=find(owner,input.dataGeneration(),input.id(),true);
                if (!previous.sameStart(input)) throw new WorkoutSessionFailure(SESSION_ID_CONFLICT);
                sessions.expireIfDue(previous, clock.instant()); sessions.flush();
                return new WorkoutSessionResponses.Started(false, response(previous));
            }
            requireStartClock(input);
            sessions.requireGeneralStart(owner,input);
            if (sessions.occupied(input.id())) throw new WorkoutSessionFailure(SESSION_ID_CONFLICT);
            var active=sessions.activeId(owner,input.dataGeneration());
            if (active.isPresent()&&sessions.activeNotDue(owner,input.dataGeneration(),clock.instant()))
                throw new WorkoutSessionFailure(ACTIVE_SESSION_EXISTS);
            // Preserve routine -> definition -> session order, including expiry during a new START.
            var source = routines.planForWorkoutStart(owner, input.dataGeneration(), input.routineId())
                    .orElseThrow(() -> new WorkoutSessionFailure(ROUTINE_NOT_FOUND));
            if (active.isPresent()) {
                var previous=find(owner,input.dataGeneration(),active.get(),true);
                sessions.expireIfDue(previous, clock.instant()); sessions.flush();
                if (previous.status.equals("ACTIVE")) throw new WorkoutSessionFailure(ACTIVE_SESSION_EXISTS);
            }
            var session = WorkoutSession.start(owner, input, InitialPlan.copy(source), clock.instant());
            session.scheduleVersionAtStart=calendars.origin(owner,input.dataGeneration(),input.startedAt());
            analysis.bindForStart(owner,input.dataGeneration(),input.startedTimeZone());
            sessions.insert(session); sessions.flush();
            calendars.recordStart(owner,input.dataGeneration(),session.id,session.scheduleVersionAtStart,session.workoutDate,session.sourceRoutineId);
            snapshots.initialize(session);sessions.flush();
            return new WorkoutSessionResponses.Started(true, response(session));
        }, value -> value.created() ? "APPLIED" : "CONFIRMED_EXISTING");
    }
    /** A workout started in the future could never save a set, so refuse it before it opens. */
    private void requireStartClock(WorkoutSessionRequests.Start input) {
        if (input.startedAt().isAfter(clock.instant().plus(WorkoutTiming.CLOCK_SKEW))) throw new WorkoutSessionFailure(CLOCK_CONTEXT_INVALID);
    }
    WorkoutSessionResponses.Active active(UUID owner) {
        expireForRead(owner,null);
        return TransactionExecution.execute(reads, () -> {
            long generation = sessions.generation(owner, false);
            return new WorkoutSessionResponses.Active(owner, Long.toString(generation),
                    sessions.active(owner, generation).map(this::response).orElse(null));
        });
    }
    WorkoutSessionResponses.Detail detail(UUID owner, UUID id) {
        expireForRead(owner,id);
        return TransactionExecution.execute(reads, () -> response(find(owner, sessions.generation(owner, false), id, false)));
    }
    WorkoutSessionResponses.ClosedPage closed(UUID owner, ClosedRecordQuery query) {
        return TransactionExecution.execute(reads, () -> {
            long generation = sessions.generation(owner, false);
            ZoneId scheduleZone = query.view() == ClosedRecordQuery.View.RECENT_7_DAYS
                    ? calendars.control(owner, generation).map(c -> ZoneId.of(c.timeZone())).orElse(null) : null;
            var range = query.range(clock, scheduleZone);
            var cursor = query.position(owner, generation, range);
            var rows = closedRecords.page(owner, generation, query, range, cursor);
            var pageRows = rows.stream().limit(query.limit()).toList();
            var ids = pageRows.stream().map(s -> s.id).toList();
            var cardio = sessions.cardioActiveBySession(owner, generation, ids);
            var corrected = sessions.correctedSessions(owner, generation, ids);
            var achievements = snapshots.closedAchievements(owner, generation, pageRows);
            var values = pageRows.stream().map(s -> {
                var plan = InitialPlan.read(s.initialPlan);
                var recordDate = range.timeZone() == null ? s.workoutDate
                        : LocalDate.ofInstant(position(s).orderAt(), range.timeZone());
                return new WorkoutSessionResponses.ClosedSummary(s.id, Long.toString(s.version), plan.routineId(),
                        plan.routineName(), s.status, s.startedAt, s.endedAt, s.closedAt, s.workoutDate, recordDate,
                        s.startedTimeZone, achievements.get(s.id), WorkoutTiming.summarize(s, cardio.getOrDefault(s.id, 0L)),
                        corrected.contains(s.id));
            }).toList();
            String next = rows.size() > query.limit()
                    ? query.encode(owner, generation, range, position(pageRows.getLast())) : null;
            return new WorkoutSessionResponses.ClosedPage(owner, Long.toString(generation), range, values, next);
        });
    }

    WorkoutSessionResponses.RoutineCandidates routineCandidates(UUID owner, ClosedRecordQuery.Routines query) {
        return TransactionExecution.execute(reads, () -> {
            long generation = sessions.generation(owner, false);
            var term = closedRecords.normalize(query.term());
            var rows = closedRecords.routineCandidates(owner, generation, query, term, query.position(owner, generation, term));
            var page = rows.stream().limit(query.limit()).map(ClosedRecordRepository.RoutineCandidate::item).toList();
            var next = rows.size() > query.limit()
                    ? query.encode(owner, generation, term, rows.get(query.limit() - 1).position()) : null;
            return new WorkoutSessionResponses.RoutineCandidates(owner, Long.toString(generation), page, next);
        });
    }

    private static ClosedRecordQuery.Position position(WorkoutSession session) {
        return new ClosedRecordQuery.Position(session.endedAt == null ? session.closedAt : session.endedAt, session.id);
    }

    WorkoutSessionResponses.Detail takeover(UUID owner, UUID id, WorkoutSessionRequests.Takeover input) {
        var result=TransactionExecution.observe("workout-session", "workout.editor_transfer", writes, () -> {
            owner(owner, input.dataGeneration());
            var session = find(owner, input.dataGeneration(), id, true);
            sessions.requireSessionWrite(session);
            if(session.deletedAt!=null)throw new WorkoutSessionFailure(SESSION_DELETED);
            if (sessions.expireIfDue(session, clock.instant())) { sessions.flush(); return null; }
            if (session.status.equals("AUTO_CLOSED")) return null;
            session.takeover(input, clock.instant()); sessions.flush();
            return response(session);
        });
        if (result==null) throw new WorkoutSessionFailure(SESSION_AUTO_CLOSED);
        return result;
    }
    private void expireForRead(UUID owner,UUID id) {
        // Reads are frequent and rarely find a session to close, so look before taking the write locks.
        if(!sessions.hasExpiryCandidate(owner,clock.instant()))return;
        TransactionExecution.execute(writes,()->{
            long generation=sessions.generation(owner,true);
            var target=id==null?sessions.activeId(owner,generation):java.util.Optional.of(id);
            target.flatMap(value->sessions.find(owner,generation,value,true)).ifPresent(value->sessions.expireIfDue(value, clock.instant()));
            sessions.flush(); return null;
        });
    }
    /** Close only the editor whose authenticated DEMO membership has reached its deadline. */
    public void expireDemoDevice(UUID device) {
        if (device == null) return;
        TransactionExecution.execute(writes, () -> {
            long generation = sessions.generation(PublicDemoAccount.ID, true);
            sessions.activeId(PublicDemoAccount.ID, generation)
                .flatMap(id -> sessions.find(PublicDemoAccount.ID, generation, id, true))
                .filter(session -> device.equals(session.editorDeviceId))
                .ifPresent(session -> sessions.expireIfDue(session, clock.instant(), true));
            sessions.flush();
            return null;
        });
    }

    int expireBatch() {
        int closed=0;
        var now = clock.instant();
        var candidates=sessions.expiryCandidates(now.minus(PublicDemoAccount.NORMAL_IDLE_TIMEOUT));
        for (var candidate:candidates) {
            try {
                boolean changed=Boolean.TRUE.equals(TransactionExecution.execute(writes,()->{
                    var generation=sessions.currentGeneration(candidate.owner());
                    if (generation.isEmpty()||generation.get()!=candidate.generation()) return false;
                    var session=sessions.lockSkippingBusy(candidate);
                    boolean expired=session.isPresent()&&sessions.expireIfDue(session.get(), clock.instant(), true);
                    sessions.flush(); return expired;
                }));
                if (changed) closed++;
            } catch (RuntimeException failure) {
                JobObservability.rollback("workout-expiry", failure);
            }
        }
        return closed;
    }
    private WorkoutSessionResponses.Detail response(WorkoutSession value) {
        boolean corrected = !value.status.equals("ACTIVE")
                && sessions.correctedSessions(value.userId,value.dataGeneration,java.util.List.of(value.id)).contains(value.id);
        var view = snapshots.view(value);
        var assessment = value.completionAssessment == null ? null : WorkoutSnapshotData.JSON.readTree(snapshots.assessmentEvidence(value.id));
        return WorkoutSessionResponses.detail(value, view, corrected,
                value.deletedAt == null ? snapshots.achievement(value, view) : null, snapshots.loadSemantics(value.id), assessment);
    }
    private void owner(UUID owner, long expected) {
        if (sessions.generation(owner, true) != expected) throw new WorkoutSessionFailure(DATA_GENERATION_MISMATCH);
    }
    private WorkoutSession find(UUID owner, long generation, UUID id, boolean lock) {
        return sessions.find(owner, generation, id, lock).orElseThrow(() -> new WorkoutSessionFailure(SESSION_NOT_FOUND));
    }
}
