package com.overload.overload_server.workoutsession;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;
import java.util.stream.Collectors;
import static com.overload.overload_server.workoutsession.WorkoutAssessment.*;
import com.overload.overload_server.workoutsession.WorkoutSnapshotData.Plan;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.JSON;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.json;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.decimal;

@Repository
public class WorkoutBenchmarks {
    public record Item(UUID sessionExerciseId,Context context,String reasonCode,Benchmark benchmark) { }
    public record View(UUID userId,String dataGeneration,UUID sessionId,String version,String writerEpoch,List<Item> items) { }
    private record Placement(UUID id,UUID exerciseId,UUID manufacturerId,String loadType,int sets,int min,int max,String weight) {
        boolean matches(InitialPlan.Weight w) {
            return exerciseId.equals(w.standardExerciseId()) && Objects.equals(manufacturerId,w.manufacturerId())
                    && Objects.equals(loadType,w.loadType()) && sets==w.setCount() && min==w.minReps() && max==w.maxReps();
        }
    }

    private final JdbcTemplate jdbc;
    WorkoutBenchmarks(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    View active(WorkoutSession session) {
        var initial=InitialPlan.read(session.initialPlan);
        var applied=JSON.readValue(session.appliedPlan,Plan.class);
        var originals=initial.weightExercises().stream().collect(Collectors.toMap(InitialPlan.Weight::sessionExerciseId,w->w));
        var placements=new HashMap<UUID,Placement>();
        if(!session.deload() && !session.originalCombinationChanged && !originals.isEmpty()) {
            jdbc.query("""
                    SELECT p.id,p.standard_exercise_id,p.manufacturer_id,p.load_type,p.set_count,p.min_reps,p.max_reps,p.approved_weight
                    FROM routine_weight_placements p JOIN routines r ON r.id=p.routine_id
                    WHERE p.user_id=? AND p.data_generation=? AND p.routine_id=? AND p.deleted_at IS NULL AND r.deleted_at IS NULL
                    """, r->{
                var row=new Placement(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),
                        r.getString(4),r.getInt(5),r.getInt(6),r.getInt(7),decimal(r.getBigDecimal(8)));
                placements.put(row.id(),row);
            },session.userId,session.dataGeneration,session.sourceRoutineId);
        }
        var contexts=new LinkedHashMap<UUID,Context>();
        var exclusions=new HashMap<UUID,String>();
        for(var plan:applied.weightExercises()) {
            var id=plan.sessionExerciseId();
            var original=originals.get(id);
            var slot=original==null?null:placements.get(original.sourcePlacementId());
            String reason=null;
            if(session.deload()) reason="DELOAD_SESSION";
            else if(session.originalCombinationChanged) reason="SESSION_COMBINATION_CHANGED";
            else if(original==null) reason="NO_SOURCE_PLACEMENT";
            else if(!sameCombination(original,applied) || plan.setCount()!=original.setCount()
                    || plan.minReps()!=original.minReps() || plan.maxReps()!=original.maxReps()) reason="COMPARISON_CONTEXT_MISMATCH";
            else if(slot==null || !slot.matches(original)) reason="NO_APPROVED_CONTEXT";
            else contexts.put(id,new Context(initial.routineId(),slot.id(),slot.exerciseId(),slot.manufacturerId(),
                    slot.loadType(),slot.sets(),slot.min(),slot.max(),slot.weight(),"KG"));
            if(reason!=null) exclusions.put(id,reason);
        }
        var matches=find(session,contexts.values());
        var items=new ArrayList<Item>();
        for(var plan:applied.weightExercises()) {
            var id=plan.sessionExerciseId();
            var context=contexts.get(id);
            var evidence=context==null?null:matches.get(context);
            items.add(new Item(id,context,evidence==null?exclusions.getOrDefault(id,"NO_BENCHMARK"):null,evidence));
        }
        return new View(session.userId,Long.toString(session.dataGeneration),session.id,Long.toString(session.version),
                Long.toString(session.writerEpoch),List.copyOf(items));
    }

    Map<Context,Benchmark> find(WorkoutSession session,Collection<Context> contexts) {
        if(contexts.isEmpty()) return Map.of();
        var keys=contexts.stream().distinct().collect(Collectors.toMap(WorkoutBenchmarks::key,c->c));
        var results=new HashMap<Context,Benchmark>();
        // Ranking stores only the total. The selected record values come from the referenced sets.
        jdbc.query("""
                SELECT k.context_key, winner.session_id, winner.ended_at,
                       s.completion_assessment_snapshot->>'sessionVersion',
                       item->'evaluatedPerformedSetIds',
                       workout_evidence_reps(winner.session_id,item->'evaluatedPerformedSetIds',s.completion_assessment_snapshot->>'sessionVersion'),
                       winner.reps_sum, winner.rule_version
                FROM jsonb_array_elements_text(?::jsonb) AS k(context_key)
                CROSS JOIN LATERAL (
                    SELECT b.session_id,b.session_exercise_id,b.ended_at,b.reps_sum,b.rule_version
                    FROM workout_assessment_benchmarks b
                    JOIN workout_sessions live ON live.id=b.session_id
                    WHERE b.user_id=? AND b.data_generation=? AND b.context_key=k.context_key AND b.rule_version=?
                      AND b.ended_at<=? AND b.session_id<>?
                      AND live.status='FINISHED' AND live.deload_period_id IS NULL AND live.deleted_at IS NULL
                    ORDER BY b.reps_sum DESC,b.ended_at DESC,b.session_id ASC
                    LIMIT 1
                ) AS winner
                JOIN workout_sessions s ON s.id=winner.session_id
                CROSS JOIN LATERAL jsonb_array_elements(s.completion_assessment_snapshot->'exercises') item
                WHERE item->>'sessionExerciseId'=winner.session_exercise_id::text
                """, r->{
            var ids=JSON.readTree(r.getString(5)).valueStream().map(n->UUID.fromString(n.asString())).toList();
            var reps=JSON.readTree(r.getString(6)).valueStream().map(n->n.asInt()).toList();
            results.put(keys.get(r.getString(1)),new Benchmark(r.getObject(2,UUID.class),r.getString(4),
                    r.getTimestamp(3).toInstant(),ids,reps,r.getString(7),r.getString(8)));
        },json(keys.keySet()),session.userId,session.dataGeneration,RULE_VERSION,Timestamp.from(session.startedAt),session.id);
        return results;
    }

    void publish(WorkoutSession session,Result result) {
        var rows=result.exercises().stream().filter(ExerciseResult::eligible).map(e->new Object[]{
                session.userId,session.dataGeneration,session.id,e.sessionExerciseId(),key(e.comparisonContext()),
                result.ruleVersion(),Long.parseLong(e.repsSum()),Timestamp.from(session.endedAt)
        }).toList();
        if(!rows.isEmpty()) jdbc.batchUpdate("""
                INSERT INTO workout_assessment_benchmarks
                    (user_id,data_generation,session_id,session_exercise_id,kind,context_key,rule_version,reps_sum,ended_at)
                VALUES (?,?,?,?,'WEIGHT',?,?,?,?)
                """,rows);
    }

    private static String key(Context c) {
        return json(Arrays.asList(c.routineId(),c.sourcePlacementId(),c.standardExerciseId(),c.manufacturerId(),
                c.loadType(),c.plannedSetCount(),c.minReps(),c.maxReps(),c.approvedWeightKg(),c.unit()));
    }
}
