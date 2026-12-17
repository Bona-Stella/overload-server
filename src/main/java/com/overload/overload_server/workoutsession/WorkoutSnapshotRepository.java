package com.overload.overload_server.workoutsession;

import com.overload.overload_server.completion.InitialPlanCompletion;
import jakarta.persistence.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.overload.overload_server.catalog.StandardExercise;
import java.util.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;

@Repository
public class WorkoutSnapshotRepository {
    @PersistenceContext private EntityManager em;
    private final JdbcTemplate jdbc;
    private final com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog;

    WorkoutSnapshotRepository(JdbcTemplate jdbc, com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog) {
        this.jdbc = jdbc;
        this.cardioCatalog = cardioCatalog;
    }
    String assessmentReferences(WorkoutAssessment.Result assessment) {
        return jdbc.queryForObject("SELECT workout_assessment_references(?::jsonb)::text", String.class, json(assessment));
    }
    String reviewReferences(WorkoutReviewService.Frozen review) {
        return jdbc.queryForObject("SELECT workout_review_references(?::jsonb)::text", String.class, json(review));
    }
    String assessmentEvidence(UUID id) {
        return jdbc.queryForObject("""
                SELECT workout_assessment_evidence(id,completion_assessment_snapshot)::text FROM workout_sessions WHERE id=?
                """, String.class, id);
    }
    String reviewEvidence(UUID id) {
        return jdbc.queryForObject("""
                SELECT workout_review_evidence(id,completion_weight_review_snapshot)::text FROM workout_sessions WHERE id=?
                """, String.class, id);
    }
    UUID source(UUID owner, long generation, UUID session) {
        var rows = jdbc.query("SELECT source_routine_id FROM workout_sessions WHERE user_id=? AND data_generation=? AND id=?", (r, i) -> r.getObject(1, UUID.class), owner, generation, session);
        if (rows.isEmpty())throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.SESSION_NOT_FOUND);
        return rows.getFirst();
    }
    List<SessionExercise> exercises(UUID session) {
        return em.createQuery("select e from SessionExercise e where e.sessionId=:id order by e.id", SessionExercise.class).setParameter("id", session).getResultList();
    }
    Map<UUID, StandardExercise.LoadSemantics> loadSemantics(UUID session) {
        var result = new HashMap<UUID, StandardExercise.LoadSemantics>();
        em.createQuery("""
                select se.id, exercise.loadSemantics from SessionExercise se, StandardExercise exercise
                where se.sessionId = :session and se.kind = 'WEIGHT' and exercise.id = se.standardExerciseId
                """, Object[].class).setParameter("session", session).getResultList().forEach(row ->
                result.put((UUID) row[0], (StandardExercise.LoadSemantics) row[1]));
        return result;
    }

    List<PerformedSet> sets(UUID session) {
        return em.createQuery("select e from PerformedSet e where e.sessionId=:id order by e.id", PerformedSet.class).setParameter("id", session).getResultList();
    }
    List<CardioResult> cardio(UUID session) {
        return em.createQuery("select e from CardioResult e where e.sessionId=:id order by e.id", CardioResult.class).setParameter("id", session).getResultList();
    }
    List<WeightApprovalRequest> approvals(UUID session) {
        return em.createQuery("select e from WeightApprovalRequest e where e.sessionId=:id order by e.exerciseId,e.sequence", WeightApprovalRequest.class).setParameter("id", session).getResultList();
    }
    List<RecordChangeEvent> changes(UUID session) {
        return em.createQuery("select e from RecordChangeEvent e where e.sessionId=:id order by e.recordedAt,e.id",RecordChangeEvent.class).setParameter("id",session).getResultList();
    }
    boolean occupied(String table, UUID id) {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM "+table+" WHERE id=?)", Boolean.class, id);
    }
    void insert(Object value) {
        em.persist(value);
    }
    void flush() {
        em.flush();
    }
    boolean selectableCardio(com.overload.overload_server.routine.RoutineRequests.Plan plan) {
        return cardioCatalog.selectable(plan);
    }
    void validateManufacturers(Collection<UUID> ids) {
        var selected = ids.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (selected.isEmpty()) return;
        var found = em.createQuery("select m.id from Manufacturer m where m.id in :ids", UUID.class)
                .setParameter("ids", selected).getResultList();
        if (found.size() != selected.size()) throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.INVALID_SNAPSHOT);
    }
    Map<UUID, StandardExercise> definitions(UUID user, long generation, Collection<UUID> ids) {
        if (ids.isEmpty())return Map.of();
        var values = em.createQuery("select e from StandardExercise e where e.id in :ids order by e.id", StandardExercise.class)
        .setParameter("ids", ids).setLockMode(LockModeType.PESSIMISTIC_READ).getResultList();
        var result = new HashMap<UUID, StandardExercise>();
        values.forEach(e -> result.put(e.getId(), e));
        return result;
    }
    void initialize(WorkoutSession session) {
        var initial = InitialPlan.read(session.initialPlan);
        for (var p:initial.weightExercises())insert(new SessionExercise(session, new Exercise(p.sessionExerciseId(), "WEIGHT", p.standardExerciseId()), session.deload()?p.exerciseName():null));
        for (var p : initial.cardioActivities()) {
            var plan = p.plan();
            var item = new SessionExercise(session, new Exercise(p.sessionActivityId(), "CARDIO", plan.standardExerciseId()), null);
            if (plan.standardExerciseId() != null) item.captureCardio(plan.activityId(), plan.kind(), plan.name());
            insert(item);
        }
    }
    List<ApprovalResult> results(UUID session, List<WeightApprovalRequest> requests) {
        var events = new HashMap<UUID, UUID>();
        jdbc.query("SELECT approval_request_id,id FROM progress_change_events WHERE session_id=?", r -> {
            events.put(r.getObject(1, UUID.class), r.getObject(2, UUID.class));
            }, session);
        return requests.stream().map(r -> new ApprovalResult(r.id, r.exerciseId, Long.toString(r.sequence), r.status, r.reason, events.get(r.id),
            r.versionBefore==null?null:r.versionBefore.toString(), r.versionAfter==null?null:r.versionAfter.toString(), r.resolvedAt, r.resolvedBy)).toList();
    }
    InitialPlanCompletion.Replacement captureReplacement(UUID slot, UUID original, UUID candidate, java.time.Instant timestamp) {
        var evidence = new HashMap<UUID, InitialPlanCompletion.Classification>();
        jdbc.query("""
                SELECT e.id,e.front_back_split,e.ppl_split,e.reviewed_region_code,
                       (SELECT em.muscle_id FROM exercise_muscle em WHERE em.standard_exercise_id=e.id AND em.role='PRIMARY'
                         ORDER BY em.primary_order LIMIT 1)
                FROM standard_exercise e
                WHERE e.id IN (?,?) AND e.splits_reviewed AND e.muscle_targets_reviewed AND catalog_has_first_primary(e.id)
                """, (org.springframework.jdbc.core.RowCallbackHandler) row -> evidence.put(row.getObject(1, UUID.class),
                new InitialPlanCompletion.Classification(row.getString(2), row.getString(3), row.getString(4), row.getObject(5, UUID.class))),
                original, candidate);
        return new InitialPlanCompletion.Replacement(slot, evidence.get(original), evidence.get(candidate), timestamp);
    }

    Map<UUID, InitialPlanCompletion.Replacement> replacements(UUID sessionId) {
        var values = new HashMap<UUID, InitialPlanCompletion.Replacement>();
        for (var item : exercises(sessionId)) {
            if (item.replacementClassification != null) values.put(item.id,
                    JSON.readValue(item.replacementClassification, InitialPlanCompletion.Replacement.class));
        }
        return values;
    }

    InitialPlanCompletion.Result achievement(WorkoutSession session, View snapshot) {
        return InitialPlanCompletion.snapshot(session.id, InitialPlan.read(session.initialPlan),
                snapshot.state(), replacements(session.id));
    }

    Map<UUID, InitialPlanCompletion.Achievement> closedAchievements(UUID owner, long generation, List<WorkoutSession> sessions) {
        if (sessions.isEmpty()) return Map.of();
        var ids = sessions.stream().map(session -> session.id).toList();
        var args = new ArrayList<Object>(List.of(owner, generation));
        args.addAll(ids);
        String scope = " WHERE EXISTS (SELECT 1 FROM workout_sessions ws WHERE ws.id=f.session_id AND ws.user_id=? AND ws.data_generation=?) AND session_id IN ("
                + String.join(",", Collections.nCopies(ids.size(), "?")) + ")";
        var counts = new HashMap<UUID, Map<UUID, Integer>>();
        jdbc.query("SELECT session_id, session_exercise_id, count(*) FROM performed_sets f" + scope
                + " AND deleted_at IS NULL AND kind='WEIGHT' GROUP BY session_id, session_exercise_id",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> counts.computeIfAbsent(row.getObject(1, UUID.class), key -> new HashMap<>())
                        .put(row.getObject(2, UUID.class), row.getInt(3)), args.toArray());
        var cardio = new HashMap<UUID, Map<UUID, InitialPlanCompletion.CardioEvidence>>();
        jdbc.query("SELECT session_id, session_activity_id, active_ms, distance FROM cardio_results f" + scope
                + " AND deleted_at IS NULL AND status='COMPLETED'",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> cardio.computeIfAbsent(row.getObject(1, UUID.class), key -> new HashMap<>())
                        .put(row.getObject(2, UUID.class), new InitialPlanCompletion.CardioEvidence(row.getObject(3, Long.class),row.getBigDecimal(4),null)),
                args.toArray());
        var replacements = new HashMap<UUID, Map<UUID, InitialPlanCompletion.Replacement>>();
        jdbc.query("SELECT session_id,id,replacement_classification::text FROM session_exercises f" + scope + " AND replaces_initial_exercise_id IS NOT NULL",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> replacements.computeIfAbsent(row.getObject(1, UUID.class), key -> new HashMap<>())
                        .put(row.getObject(2, UUID.class), JSON.readValue(row.getString(3), InitialPlanCompletion.Replacement.class)), args.toArray());
        var result = new HashMap<UUID, InitialPlanCompletion.Achievement>();
        for (var session : sessions) if (session.deletedAt == null) result.put(session.id,
                InitialPlanCompletion.judge(session.id, InitialPlan.read(session.initialPlan), counts.getOrDefault(session.id, Map.of()),
                        cardio.getOrDefault(session.id, Map.of()), replacements.getOrDefault(session.id, Map.of())).achievement());
        return result;
    }

    View view(WorkoutSession session) {
        var requests = approvals(session.id);
        var sets = sets(session.id);
        var cardio = cardio(session.id);
        return new View(new State(exercises(session.id).stream().map(SessionExercise::value).toList(), JSON.readValue(session.appliedPlan, Plan.class),
            sets.stream().filter(s -> s.deletedAt==null).map(PerformedSet::value).toList(), cardio.stream().filter(s -> s.deletedAt==null).map(CardioResult::value).toList(),
            sets.stream().filter(s -> s.deletedAt!=null).map(s -> s.id).toList(), cardio.stream().filter(s -> s.deletedAt!=null).map(s -> s.id).toList(),
            requests.stream().map(WeightApprovalRequest::value).toList(),session.weightTiming==null?null:JSON.readValue(session.weightTiming,WeightTiming.class),session.originalCombinationChanged?Boolean.TRUE:null,WorkoutTiming.readTimeline(session.workoutTimeline)), results(session.id, requests),
            sets.stream().filter(s -> s.deletedAt==null).map(s -> new RecordedContext(s.id, s.approvalState, decimal(s.approvedWeight))).toList());
    }
}
