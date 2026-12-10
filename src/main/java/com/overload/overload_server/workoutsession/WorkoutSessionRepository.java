package com.overload.overload_server.workoutsession;

import jakarta.persistence.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.time.Instant;
import java.time.LocalDate;

@Repository
public class WorkoutSessionRepository {
    @PersistenceContext private EntityManager entityManager;
    private final JdbcTemplate jdbc;
    private final com.overload.overload_server.deload.DeloadPeriods periods;
    WorkoutSessionRepository(JdbcTemplate jdbc,com.overload.overload_server.deload.DeloadPeriods periods) { this.jdbc = jdbc;this.periods=periods; }
    void requireGeneralStart(UUID owner,WorkoutSessionRequests.Start input) {
        if(periods.generalStartBlocked(owner,input.dataGeneration(),input.startedAt()))
            throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.DELOAD_ACTIVE_PERIOD);
    }
    void requireSessionWrite(WorkoutSession session) {
        if(!session.deload()&&periods.generalWriteBlocked(session.userId,session.dataGeneration))
            throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.DELOAD_ACTIVE_PERIOD);
    }
    boolean hadActivity(UUID session){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT first_deload_activity_at IS NOT NULL FROM workout_sessions WHERE id=?",Boolean.class,session));}
    List<WorkoutSession> period(UUID owner,long generation,UUID period) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM deload_periods WHERE user_id=? AND data_generation=? AND id=?)",Boolean.class,owner,generation,period)))throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.SESSION_NOT_FOUND);
        return entityManager.createQuery("select s from WorkoutSession s where s.userId=:u and s.dataGeneration=:g and s.deloadPeriodId=:p and s.abandonedAt is null order by s.startedAt,s.id",WorkoutSession.class).setParameter("u",owner).setParameter("g",generation).setParameter("p",period).getResultList();
    }

    @Transactional(transactionManager = "workoutTransactionManager", propagation = Propagation.MANDATORY)
    public boolean abandonClosedDeloadSessions(UUID owner, long generation, UUID period, Instant at) {
        return abandonClosedDeloadSessions(owner, generation, period, null, at);
    }

    /** Called under the owner lock, with a date for schedule changes or the whole period for cancellation. */
    @Transactional(transactionManager = "workoutTransactionManager", propagation = Propagation.MANDATORY)
    public boolean abandonClosedDeloadSessions(UUID owner, long generation, UUID period, LocalDate date, Instant at) {
        var query = entityManager.createQuery("""
                select s from WorkoutSession s
                where s.userId = :owner and s.dataGeneration = :generation and s.deloadPeriodId = :period
                  and s.status in ('FINISHED', 'AUTO_CLOSED') and s.abandonedAt is null
                """ + (date == null ? "" : " and s.workoutDate = :date ") + " order by s.id", WorkoutSession.class)
                .setParameter("owner", owner).setParameter("generation", generation).setParameter("period", period);
        if (date != null) query.setParameter("date", date);
        var closed = query.setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        for (var session : closed) {
            if (session.firstDeloadActivityAt != null || session.version == Long.MAX_VALUE || at.isBefore(session.startedAt)) {
                return false;
            }
        }
        for (var session : closed) session.markDeloadAbandoned(at);
        entityManager.flush();
        return true;
    }

    record ExpiryCandidate(UUID owner, long generation, UUID session) { }
    Optional<Long> currentGeneration(UUID owner) {
        return jdbc.query("SELECT data_generation FROM users WHERE id=? FOR SHARE",(r,i)->r.getLong(1),owner).stream().findFirst();
    }
    boolean exists(UUID owner,long generation,UUID id) {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE user_id=? AND data_generation=? AND id=?)",Boolean.class,owner,generation,id);
    }
    Set<UUID> correctedSessions(UUID owner, long generation, List<UUID> sessions) {
        if (sessions.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.query("""
                SELECT s.id FROM workout_sessions s
                WHERE s.user_id=? AND s.data_generation=? AND s.id=ANY(?)
                    AND EXISTS (SELECT 1 FROM record_change_events e WHERE e.session_id=s.id
                        AND e.record_kind IN ('SET','CARDIO'))
                """, (row,index) -> row.getObject(1,UUID.class), owner,generation,sessions.toArray(UUID[]::new)));
    }

    Map<UUID, Long> cardioActiveBySession(UUID owner, long generation, List<UUID> sessions) {
        var totals = new HashMap<UUID, Long>();
        if (sessions.isEmpty()) return totals;
        jdbc.query("""
                SELECT c.session_id, sum(c.active_ms) FROM cardio_results c
                JOIN workout_sessions s ON s.id = c.session_id
                WHERE s.user_id=? AND s.data_generation=? AND c.session_id=ANY(?)
                    AND c.deleted_at IS NULL AND c.status='COMPLETED'
                GROUP BY c.session_id
                """, (org.springframework.jdbc.core.RowCallbackHandler) row ->
                totals.put(row.getObject(1,UUID.class),row.getLong(2)),owner,generation,sessions.toArray(UUID[]::new));
        return totals;
    }

    List<ExpiryCandidate> expiryCandidates(Instant cutoff, Instant demoCutoff) {
        // No row locks here. Every candidate transaction locks its owner before its session.
        return jdbc.query("""
                SELECT user_id,data_generation,id FROM workout_sessions
                WHERE status='ACTIVE' AND (last_workout_synced_at<=? OR (user_id=? AND last_workout_synced_at<=?))
                ORDER BY last_workout_synced_at,id LIMIT 1000
                """, (r,i)->new ExpiryCandidate(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class)),
                java.sql.Timestamp.from(cutoff), com.overload.overload_server.account.PublicDemoAccount.ID, java.sql.Timestamp.from(demoCutoff));
    }
    Optional<UUID> activeId(UUID owner,long generation) {
        return jdbc.query("SELECT id FROM workout_sessions WHERE user_id=? AND data_generation=? AND status='ACTIVE'",
                (r,i)->r.getObject(1,UUID.class),owner,generation).stream().findFirst();
    }
    boolean activeNotDue(UUID owner,long generation,Instant cutoff) {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE user_id=? AND data_generation=? AND status='ACTIVE' AND last_workout_synced_at>?)",
                Boolean.class,owner,generation,java.sql.Timestamp.from(cutoff));
    }
    Optional<WorkoutSession> lockSkippingBusy(ExpiryCandidate candidate) {
        var ids=jdbc.query("SELECT id FROM workout_sessions WHERE user_id=? AND data_generation=? AND id=? FOR UPDATE SKIP LOCKED",
                (r,i)->r.getObject(1,UUID.class),candidate.owner(),candidate.generation(),candidate.session());
        return ids.isEmpty()?Optional.empty():find(candidate.owner(),candidate.generation(),candidate.session(),false);
    }

    long generation(UUID owner, boolean lock) {
        var values = jdbc.query("SELECT data_generation FROM users WHERE id=?" + (lock ? " FOR SHARE" : ""),
                (row, index) -> row.getLong(1), owner);
        if (values.isEmpty()) throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.AUTHENTICATION_REQUIRED);
        return values.getFirst();
    }
    long lockOwnerForStart(UUID owner) {
        var values=jdbc.query("SELECT data_generation FROM users WHERE id=? FOR UPDATE",(row,index)->row.getLong(1),owner);
        if(values.isEmpty())throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.AUTHENTICATION_REQUIRED);
        return values.getFirst();
    }
    Optional<WorkoutSession> find(UUID owner, long generation, UUID id, boolean lock) {
        var query = entityManager.createQuery("select s from WorkoutSession s where s.userId=:owner and s.dataGeneration=:generation and s.id=:id", WorkoutSession.class)
                .setParameter("owner", owner).setParameter("generation", generation).setParameter("id", id);
        if (lock) query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        return query.getResultStream().findFirst();
    }
    Optional<WorkoutSession> active(UUID owner, long generation) {
        return entityManager.createQuery("select s from WorkoutSession s where s.userId=:owner and s.dataGeneration=:generation and s.status='ACTIVE'", WorkoutSession.class)
                .setParameter("owner", owner).setParameter("generation", generation).getResultStream().findFirst();
    }
    boolean occupied(UUID id) {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE id=?)", Boolean.class, id);
    }
    void insert(WorkoutSession value) { entityManager.persist(value); }
    void flush() { entityManager.flush(); }
}
