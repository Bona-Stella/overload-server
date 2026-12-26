package com.overload.overload_server.routine;

import com.overload.overload_server.catalog.StandardExercise;
import jakarta.persistence.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.*;
import java.util.stream.Collectors;

/** Aggregate-scoped persistence, always called inside workoutTransactionManager. */
@Repository
public class RoutineRepository {
	@PersistenceContext private EntityManager entityManager;
	private final JdbcTemplate jdbc;
    private final com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog;
	private final RoutinePlanHistory history;
	private final com.overload.overload_server.deload.DeloadPeriods periods;
	RoutineRepository(JdbcTemplate jdbc, RoutinePlanHistory history,com.overload.overload_server.deload.DeloadPeriods periods,
                      com.overload.overload_server.catalog.StandardCardioCatalog cardioCatalog) { this.cardioCatalog=cardioCatalog; this.jdbc = jdbc; this.history = history;this.periods=periods; }
	String resetGeneration(UUID owner) {
		return jdbc.queryForObject("SELECT recovery_reset_generation::text FROM users WHERE id = ?", String.class, owner);
	}
	void requireGeneralWrite(UUID owner, long generation) {
		if (generalWriteBlocked(owner, generation)) throw new RoutineFailure(RoutineFailure.Reason.DELOAD_ACTIVE_PERIOD);
	}
	boolean generalWriteBlocked(UUID owner, long generation) {
		return periods.generalWriteBlocked(owner, generation);
	}
	boolean generalTrainingDayBlocked(UUID owner, long generation) {
		return periods.generalTrainingDayBlocked(owner, generation);
	}
	/** Caller owns workoutTransactionManager. This scope does not start or commit a second transaction. */
	public ApprovalScope lockForWorkoutApproval(UUID owner,long generation,UUID id) {
		return new ApprovalScope(find(owner,generation,id,true));
	}
	public final class ApprovalScope {
		private final Routine routine;
		private final Map<UUID,RoutineWeightPlacement> placements=new HashMap<>();
		private boolean changed;
		private ApprovalScope(Routine r){routine=r;weights(r).forEach(p->placements.put(p.id,p));}
        public UUID approvalEventId(UUID placement) {
            return RoutineRepository.this.approvalEventId(routine.userId,routine.dataGeneration,routine.id,placement);
        }
        public long version(){return routine.version;}
		public boolean available(UUID id){var p=placements.get(id);return routine.deletedAt==null&&p!=null&&p.deletedAt==null;}
		public java.math.BigDecimal weight(UUID id){return placements.get(id).approvedWeight;}
		public boolean matchesCombination(UUID id,UUID exercise,UUID manufacturer,String load){var p=placements.get(id);return available(id)&&p.standardExerciseId.equals(exercise)&&Objects.equals(p.manufacturerId,manufacturer)&&Objects.equals(p.loadType,load);}
        public boolean matches(UUID id,UUID exercise,UUID manufacturer,String load,int sets,int min,int max){var p=placements.get(id);return matchesCombination(id,exercise,manufacturer,load)&&p.setCount==sets&&p.minReps==min&&p.maxReps==max;}
		public boolean changed(){return changed;}
		public void apply(UUID placement,UUID session,UUID exercise,UUID request,String routineName,String exerciseName,
				java.math.BigDecimal next,java.time.Instant occurred,java.time.Instant now){
			var p=placements.get(placement);
			if(p.approvedWeight.compareTo(next)!=0){
				insert(ProgressChangeEvent.workout(routine,p,session,exercise,request,routineName,exerciseName,next,occurred,now));
				p.approvedWeight=next;p.updatedAt=now;changed=true;
			}
		}
		public void complete(java.time.Instant now){if(changed){routine.changed(now);entityManager.flush();history.record(planForHistory(routine),now,false);}}
	}

    private static final String LATEST_APPROVAL="ORDER BY approval_order DESC NULLS LAST,recorded_at DESC,id DESC LIMIT 1";
    private UUID approvalEventId(UUID owner,long generation,UUID routine,UUID placement) {
        return jdbc.query("SELECT id FROM progress_change_events WHERE user_id=? AND data_generation=? AND routine_id=? AND placement_id=? "+LATEST_APPROVAL,
                (r,i)->r.getObject(1,UUID.class),owner,generation,routine,placement).stream().findFirst().orElse(null);
    }
    public record CurrentPlacement(UUID exercise,UUID manufacturer,String load,java.math.BigDecimal weight,int sets,int min,int max,UUID approvalEventId) {
        public boolean matchesCombination(UUID exercise,UUID manufacturer,String load) {
            return this.exercise.equals(exercise)&&Objects.equals(this.manufacturer,manufacturer)&&Objects.equals(this.load,load);
        }
    }
    public Map<UUID,CurrentPlacement> currentPlacements(UUID owner,long generation,UUID routine) {
        var placements=new HashMap<UUID,CurrentPlacement>();
        jdbc.query("SELECT p.id,p.standard_exercise_id,p.manufacturer_id,p.load_type,p.approved_weight,p.set_count,p.min_reps,p.max_reps,"
                +"(SELECT e.id FROM progress_change_events e WHERE e.user_id=? AND e.data_generation=? AND e.routine_id=p.routine_id AND e.placement_id=p.id "+LATEST_APPROVAL+")"
                +" FROM routine_weight_placements p WHERE p.routine_id=? AND p.deleted_at IS NULL",
                (org.springframework.jdbc.core.RowCallbackHandler)r->placements.put(r.getObject(1,UUID.class),new CurrentPlacement(r.getObject(2,UUID.class),
                        r.getObject(3,UUID.class),r.getString(4),r.getBigDecimal(5),r.getInt(6),r.getInt(7),r.getInt(8),r.getObject(9,UUID.class))),owner,generation,routine);
        return placements;
    }

	RoutineResponses.Detail schedulePlan(UUID owner, long generation, UUID id) {
		var routine = find(owner, generation, id, false);
		if (routine.deletedAt != null) throw new RoutineFailure(RoutineFailure.Reason.ROUTINE_NOT_FOUND);
		return planForHistory(routine);
	}

	private RoutineResponses.Detail planForHistory(Routine routine) {
		var weights = weights(routine).stream().filter(p -> p.deletedAt == null).toList();
		var definitions = exercises(routine.userId, routine.dataGeneration, weights.stream().map(p -> p.standardExerciseId).collect(Collectors.toSet()), false);
		return new RoutineResponses.Detail(routine.userId, Long.toString(routine.dataGeneration), routine.id, Long.toString(routine.version), routine.name,
				weights.stream().map(p -> new RoutineResponses.Weight(p.id,p.standardExerciseId,definitions.get(p.standardExerciseId).getName(),p.manufacturerId,p.loadType,
						p.setCount,p.minReps,p.maxReps,RoutineResponses.decimal(p.initialWeight),RoutineResponses.decimal(p.approvedWeight),null)).toList(),
				cardio(routine).stream().filter(p -> p.deletedAt == null).map(RoutineResponses::cardio).toList());
	}

	/** START's existing workout transaction owns these locks through InitialPlan insertion and commit. */
	public Optional<RoutineResponses.Detail> planForWorkoutStart(UUID owner, long generation, UUID id) {
		var source = entityManager.createQuery("select r from Routine r where r.userId=:owner and r.dataGeneration=:generation and r.id=:id and r.deletedAt is null", Routine.class)
				.setParameter("owner", owner).setParameter("generation", generation).setParameter("id", id)
				.setLockMode(LockModeType.PESSIMISTIC_READ).getResultStream().findFirst();
		if (source.isEmpty()) return Optional.empty();
		var routine = source.get();
		var weights = weights(routine).stream().filter(p -> p.deletedAt == null).toList();
		var cardio = cardio(routine).stream().filter(p -> p.deletedAt == null).toList();
		var ids = new HashSet<UUID>(); weights.forEach(p -> ids.add(p.standardExerciseId));
		var definitions = exercises(owner, generation, ids, true);
		if (weights.stream().anyMatch(p -> !definitions.containsKey(p.standardExerciseId))) return Optional.empty();
		var result = weights.stream().map(p -> new RoutineResponses.Weight(p.id, p.standardExerciseId,
				definitions.get(p.standardExerciseId).getName(), p.manufacturerId, p.loadType, p.setCount, p.minReps, p.maxReps,
				RoutineResponses.decimal(p.initialWeight), RoutineResponses.decimal(p.approvedWeight), null)).toList();
		return Optional.of(new RoutineResponses.Detail(owner, Long.toString(generation), id, Long.toString(routine.version),
				routine.name, result, cardio.stream().map(RoutineResponses::cardio).toList(), routine.tag, routine.createdAt));
	}

	long generation(UUID owner, boolean lock) {
		var values = jdbc.query("SELECT data_generation FROM users WHERE id=?" + (lock ? " FOR SHARE" : ""),
				(row, index) -> row.getLong(1), owner);
		if (values.isEmpty()) throw new RoutineFailure(RoutineFailure.Reason.AUTHENTICATION_REQUIRED);
		return values.getFirst();
	}
	long lockOwnerForScheduleChange(UUID owner) {
		var rows=jdbc.query("SELECT data_generation FROM users WHERE id=? FOR UPDATE",(r,i)->r.getLong(1),owner);
		if(rows.isEmpty())throw new RoutineFailure(RoutineFailure.Reason.AUTHENTICATION_REQUIRED);return rows.getFirst();
	}
	boolean tryLockOwnerForScheduleChange(UUID owner, long generation) {
		return !jdbc.query("""
				SELECT id FROM users WHERE id=? AND data_generation=? FOR UPDATE SKIP LOCKED
				""", (row, index) -> row.getObject(1, UUID.class), owner, generation).isEmpty();
	}
	void requireEditableSource(UUID owner,long generation,UUID routine) {
		if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM workout_sessions WHERE user_id=? AND data_generation=? AND source_routine_id=? AND status='ACTIVE')",
				Boolean.class,owner,generation,routine)))throw new RoutineFailure(RoutineFailure.Reason.ACTIVE_SESSION_EXISTS);
	}
	boolean selectableCardio(RoutineRequests.Plan plan) { return cardioCatalog.selectable(plan); }
	List<RoutineResponses.Summary> list(UUID owner, long generation) {
		return jdbc.query("""
				WITH active_routines AS (
				    SELECT id, user_id, data_generation, name, version, tag, created_at
				    FROM routines WHERE user_id=? AND data_generation=? AND deleted_at IS NULL
				), placements AS (
				    SELECT r.id AS routine_id, 0 AS kind, p.position, e.name, p.set_count
				    FROM active_routines r JOIN routine_weight_placements p
				      ON (p.routine_id,p.user_id,p.data_generation)=(r.id,r.user_id,r.data_generation)
				    JOIN standard_exercise e ON e.id=p.standard_exercise_id
				    WHERE p.deleted_at IS NULL
				    UNION ALL
				    SELECT r.id, 1, p.position, p.name, 0
				    FROM active_routines r JOIN routine_cardio_placements p
				      ON (p.routine_id,p.user_id,p.data_generation)=(r.id,r.user_id,r.data_generation)
				    WHERE p.deleted_at IS NULL
				), ranked AS (
				    SELECT *, row_number() OVER (PARTITION BY routine_id ORDER BY kind, position) AS ordinal
				    FROM placements
				), summaries AS MATERIALIZED (
				    SELECT routine_id, count(*) FILTER (WHERE kind=0) AS weights,
				           count(*) FILTER (WHERE kind=1) AS cardio, sum(set_count) AS planned_sets,
				           array_agg(name ORDER BY ordinal) FILTER (WHERE ordinal<=2) AS names,
				           (array_agg(name ORDER BY ordinal) FILTER (WHERE kind=1))[1] AS first_cardio
				    FROM ranked GROUP BY routine_id
				)
				SELECT r.id,r.name,r.version,r.tag,r.created_at,s.weights,s.cardio,s.planned_sets,s.names,s.first_cardio
				FROM active_routines r LEFT JOIN summaries s ON s.routine_id=r.id
				ORDER BY r.created_at DESC,r.id DESC
				""", (row, index) -> {
			var names = row.getArray("names");
			var summary = new RoutineResponses.ScheduleSummary(row.getInt("weights"), row.getInt("cardio"),
					Long.toString(row.getLong("planned_sets")),
					names == null ? List.of() : List.of((String[]) names.getArray()));
			return new RoutineResponses.Summary(row.getObject("id", UUID.class), row.getString("name"),
					row.getString("version"), row.getString("tag"), row.getTimestamp("created_at").toInstant(),
					summary, row.getString("first_cardio"));
		}, owner, generation);
	}
	Routine find(UUID owner, long generation, UUID id, boolean lock) {
		var query = entityManager.createQuery("select r from Routine r where r.userId=:owner and r.dataGeneration=:generation and r.id=:id", Routine.class)
				.setParameter("owner", owner).setParameter("generation", generation).setParameter("id", id);
		if (lock) query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
		return query.getResultStream().findFirst().orElseThrow(() -> new RoutineFailure(RoutineFailure.Reason.ROUTINE_NOT_FOUND));
	}
	Map<UUID, Routine> findAll(UUID owner, long generation, Collection<UUID> ids) {
		if (ids.isEmpty()) return Map.of();
		return entityManager.createQuery("select r from Routine r where r.userId=:owner and r.dataGeneration=:generation and r.id in :ids", Routine.class)
				.setParameter("owner", owner).setParameter("generation", generation).setParameter("ids", ids)
				.getResultStream().collect(Collectors.toMap(value -> value.id, value -> value));
	}
	record ImportRequest(String hash, RoutineFile.Imported result) {}

	Optional<ImportRequest> importRequest(UUID owner, long generation, UUID requestId) {
		return jdbc.query("""
				SELECT import_request_hash, import_result FROM routines
				WHERE user_id=? AND data_generation=? AND import_request_id=?
				""", (row, index) -> new ImportRequest(row.getString(1),
				RoutineFile.JSON.readValue(row.getString(2), RoutineFile.Imported.class)),
				owner, generation, requestId).stream().findFirst();
	}

	void recordImport(UUID firstRoutine, UUID requestId, String hash, RoutineFile.Imported result) {
		jdbc.update("UPDATE routines SET import_request_id=?, import_request_hash=?, import_result=?::jsonb WHERE id=?",
				requestId, hash, RoutineFile.JSON.writeValueAsString(result), firstRoutine);
	}

	boolean occupied(String table, UUID id) {
		// Only fixed internal table names supplied by this aggregate service, never request strings.
		return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table + " WHERE id=?)", Boolean.class, id);
	}
	List<RoutineWeightPlacement> weights(Routine routine) {
		return entityManager.createQuery("select p from RoutineWeightPlacement p where p.userId=:owner and p.dataGeneration=:generation and p.routineId=:id order by p.position,p.id", RoutineWeightPlacement.class)
				.setParameter("owner", routine.userId).setParameter("generation", routine.dataGeneration).setParameter("id", routine.id).getResultList();
	}
	List<RoutineCardioPlacement> cardio(Routine routine) {
		return entityManager.createQuery("select p from RoutineCardioPlacement p where p.userId=:owner and p.dataGeneration=:generation and p.routineId=:id order by p.position,p.id", RoutineCardioPlacement.class)
				.setParameter("owner", routine.userId).setParameter("generation", routine.dataGeneration).setParameter("id", routine.id).getResultList();
	}
	Map<UUID, List<RoutineWeightPlacement>> activeWeights(UUID owner, long generation, Collection<UUID> routines) {
		if (routines.isEmpty()) return Map.of();
		return entityManager.createQuery("select p from RoutineWeightPlacement p where p.userId=:owner and p.dataGeneration=:generation and p.routineId in :ids and p.deletedAt is null order by p.position,p.id", RoutineWeightPlacement.class)
				.setParameter("owner", owner).setParameter("generation", generation).setParameter("ids", routines)
				.getResultStream().collect(Collectors.groupingBy(value -> value.routineId));
	}
	Map<UUID, List<RoutineCardioPlacement>> activeCardio(UUID owner, long generation, Collection<UUID> routines) {
		if (routines.isEmpty()) return Map.of();
		return entityManager.createQuery("select p from RoutineCardioPlacement p where p.userId=:owner and p.dataGeneration=:generation and p.routineId in :ids and p.deletedAt is null order by p.position,p.id", RoutineCardioPlacement.class)
				.setParameter("owner", owner).setParameter("generation", generation).setParameter("ids", routines)
				.getResultStream().collect(Collectors.groupingBy(value -> value.routineId));
	}
	Map<UUID, StandardExercise> exercises(UUID owner, long generation, Set<UUID> ids, boolean lock) {
		if (ids.isEmpty()) return Map.of();
		var query = entityManager.createQuery("select e from StandardExercise e where e.id in :ids order by e.id", StandardExercise.class)
				.setParameter("ids", ids);
		if (lock) query.setLockMode(LockModeType.PESSIMISTIC_READ);
		var result = new HashMap<UUID, StandardExercise>();
		query.getResultList().forEach(value -> result.put(value.getId(), value));
		return result;
	}
	void insert(Object value) { entityManager.persist(value); }
	boolean manufacturerAvailable(UUID id, boolean preserved) {
		var value = entityManager.find(com.overload.overload_server.catalog.Manufacturer.class, id, LockModeType.PESSIMISTIC_READ);
		return value != null && (preserved || value.isActive());
	}
	void flush() { entityManager.flush(); }
}
