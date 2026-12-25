package com.overload.overload_server.statistics;

import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.sql.Timestamp;
import com.overload.overload_server.workoutsession.PerformedFacts;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import com.overload.overload_server.workoutsession.InitialPlan;
import com.overload.overload_server.workoutsession.WorkoutSnapshotData;
import com.overload.overload_server.workoutsession.WorkoutTiming;
import java.util.*;
import java.time.*;
import com.overload.overload_server.completion.InitialPlanCompletion.CardioEvidence;
import com.overload.overload_server.completion.InitialPlanCompletion.Replacement;
import static com.overload.overload_server.statistics.StatisticsCalculator.*;

/** Fixed-count reads in the same workout transaction, with owner/generation in every fact query. */
@Repository
public class StatisticsRepository {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OWNER_RANGE = " ws.user_id=? AND ws.data_generation=? AND ws.workout_date>=? AND ws.workout_date<? ";
    /** A cancelled workout was closed and deleted at one instant and counts as never started. */
    private static final String NOT_CANCELLED = " AND (ws.status<>'AUTO_CLOSED' OR ws.deleted_at IS DISTINCT FROM ws.closed_at)";
    private static final String OWNER_DATES = OWNER_RANGE + " AND ws.deleted_at IS NULL ";
    private static final String SCOPE = OWNER_RANGE + " AND " + PerformedFacts.CLOSED + " ";
    private static final String SET_ROWS = """
            JOIN performed_sets ps ON ps.session_id=ws.id
            JOIN session_exercises se ON se.id=ps.session_exercise_id AND se.session_id=ws.id
                AND se.user_id=ws.user_id AND se.data_generation=ws.data_generation
            """;
    private static final String SET_SOURCE = " FROM workout_sessions ws " + SET_ROWS;
    private static final String WEIGHT_SET = " WHERE " + PerformedFacts.WEIGHT + " AND ";
    static final String ALIASES = """
            LEFT JOIN LATERAL (
                SELECT array_agg(a.alias ORDER BY a.normalized_alias) AS names,
                       bool_or(strpos(normalize_workout_record_name(a.alias), b.term)>0) AS matches
                FROM exercise_alias a WHERE a.standard_exercise_id=e.id
            ) aliases ON true
            """;
    static final String CANDIDATE_MUSCLES = """
            LEFT JOIN LATERAL (
                SELECT (array_agg(m.name ORDER BY em.primary_order)
                    FILTER (WHERE em.role='PRIMARY'))[1] AS primary_name,
                    bool_or(strpos(normalize_workout_record_name(m.name), b.term)>0) AS matches
                FROM exercise_muscle em JOIN muscle m ON m.id=em.muscle_id AND m.is_active
                WHERE em.standard_exercise_id=e.id
            ) muscles ON true
            """;
    static final String HAS_MUSCLES = """
            EXISTS (SELECT 1 FROM exercise_muscle em JOIN muscle m ON m.id=em.muscle_id AND m.is_active
                    WHERE em.standard_exercise_id=e.id)
            """;
    private static final String WEIGHT_CANDIDATES = """
            SELECT 'WEIGHT' kind, se.standard_exercise_id, %s AS name,
                CASE WHEN b.combination THEN ps.manufacturer_id END AS manufacturer_id,
                CASE WHEN b.combination THEN ps.load_type END AS load_type,
                NULL::uuid AS activity_id, NULL::text AS cardio_kind, ps.completed_at AS performed_at
            FROM scoped ws JOIN session_exercises se ON %s
            JOIN performed_sets ps ON %s AND %s
            CROSS JOIN bounds b
            """.formatted(PerformedFacts.WEIGHT_LABEL, PerformedFacts.EXERCISE_SESSION, PerformedFacts.WEIGHT_EXERCISE, PerformedFacts.WEIGHT);
    private static final String CARDIO_CANDIDATES = """
            SELECT 'CARDIO' kind, se.standard_exercise_id, %s AS name,
                NULL::uuid AS manufacturer_id, NULL::text AS load_type,
                %s AS activity_id,
                %s AS cardio_kind, c.occurred_at AS performed_at
            FROM scoped ws JOIN session_exercises se ON %s
            JOIN cardio_results c ON %s AND %s
            %s
            """.formatted(PerformedFacts.CARDIO_LABEL, PerformedFacts.CARDIO_ACTIVITY, PerformedFacts.CARDIO_KIND,
                PerformedFacts.EXERCISE_SESSION, PerformedFacts.CARDIO_EXERCISE, PerformedFacts.CARDIO,
                PerformedFacts.HISTORICAL_CARDIO);
    private final JdbcTemplate jdbc;
    StatisticsRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    long generation(UUID owner) {
        var rows = jdbc.query("SELECT data_generation FROM users WHERE id=?", (r, i) -> r.getLong(1), owner);
        if (rows.isEmpty()) throw new StatisticsFailure(401, "AUTHENTICATION_REQUIRED");
        return rows.getFirst();
    }
    boolean hasCompletedWorkout(UUID owner, long generation) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM workout_sessions ws WHERE ws.user_id=? AND ws.data_generation=? AND "
                        + PerformedFacts.CLOSED + ")", Boolean.class, owner, generation));
    }
    String normalizeSearch(String query) {
        return query.isEmpty() ? query : jdbc.queryForObject("SELECT normalize_workout_record_name(?)", String.class, query);
    }

    List<ActivityResponse.Candidate> performed(UUID owner, long generation, ActivityQuery.Candidates query,
                                                String term, ActivityQuery.Position cursor) {
        var args = new ArrayList<Object>(List.of(owner, generation, term, query.groupBy() == ActivityQuery.GroupBy.COMBINATION));
        String predicate = "";
        if (query.range().fromDate() != null) {
            predicate = " AND ws.workout_date>=? AND ws.workout_date<? ";
            args.add(query.range().fromDate());
            args.add(query.range().toDateExclusive());
        }
        predicate += query.sessionScope().predicate();
        String sources = switch (query.kind()) {
            case WEIGHT -> WEIGHT_CANDIDATES;
            case CARDIO -> CARDIO_CANDIDATES;
            case ALL -> WEIGHT_CANDIDATES + " UNION ALL " + CARDIO_CANDIDATES;
        };
        args.add(query.region());
        if (cursor != null) {
            args.add(Timestamp.from(cursor.at()));
            args.add(Timestamp.from(cursor.at()));
            args.add(cursor.key());
        }
        args.add(query.limit() + 1);
        return jdbc.query("""
            WITH bounds AS (SELECT ?::uuid owner, ?::bigint generation, ?::text term, ?::boolean combination),
            scoped AS MATERIALIZED (
                SELECT ws.id,ws.user_id,ws.data_generation,ws.initial_plan_snapshot,ws.applied_plan_snapshot
                FROM workout_sessions ws CROSS JOIN bounds b
                WHERE ws.user_id=b.owner AND ws.data_generation=b.generation AND
            """ + PerformedFacts.CLOSED + predicate + "), facts AS (" + sources + """
            ), grouped AS (
                SELECT kind, standard_exercise_id, manufacturer_id, load_type, activity_id,
                    CASE WHEN standard_exercise_id IS NULL THEN name END AS historical_name,
                    CASE WHEN standard_exercise_id IS NULL THEN cardio_kind END AS historical_kind,
                    max(performed_at) AS performed_at,
                    bool_or(strpos(normalize_workout_record_name(name), b.term)>0) AS matches
                FROM facts CROSS JOIN bounds b
                WHERE standard_exercise_id IS NOT NULL OR name IS NOT NULL
                GROUP BY kind, standard_exercise_id, manufacturer_id, load_type, activity_id, historical_name, historical_kind
            ), candidates AS (
                SELECT
            """ + PerformedFacts.candidateKey("g.kind,g.standard_exercise_id,g.manufacturer_id,g.load_type,g.activity_id,g.historical_name,g.historical_kind") + """
                    AS key,
                    g.kind,g.standard_exercise_id,coalesce(e.name,g.historical_name) AS name,
                    coalesce(aliases.names, ARRAY[]::text[]) AS aliases,
                    g.manufacturer_id,g.load_type,g.activity_id,e.reviewed_region_code,
            """ + HAS_MUSCLES + """
                    AS has_muscles, muscles.primary_name, g.performed_at
                FROM grouped g CROSS JOIN bounds b LEFT JOIN standard_exercise e ON e.id=g.standard_exercise_id
            """ + ALIASES + CANDIDATE_MUSCLES + """
                CROSS JOIN (SELECT ?::text region) filter
                WHERE (filter.region IS NULL OR e.reviewed_region_code=filter.region)
                  AND (b.term='' OR g.matches OR aliases.matches OR muscles.matches
                    OR strpos(normalize_workout_record_name(e.name),b.term)>0
                    OR strpos(CASE e.reviewed_region_code
                        WHEN 'CHEST' THEN '가슴' WHEN 'BACK' THEN '등' WHEN 'SHOULDERS' THEN '어깨'
                        WHEN 'ARMS' THEN '팔' WHEN 'LEGS' THEN '하체' WHEN 'CORE' THEN '코어'
                    END, b.term)>0)
            )
            SELECT * FROM candidates
            """ + (cursor == null ? "" : " WHERE performed_at<? OR (performed_at=? AND key>?) ")
                + " ORDER BY performed_at DESC,key LIMIT ?",
                (row, index) -> new ActivityResponse.Candidate(row.getString("key"), ActivityQuery.Kind.valueOf(row.getString("kind")),
                        row.getObject("standard_exercise_id", UUID.class), row.getString("name"), aliases(row.getArray("aliases")),
                        row.getObject("manufacturer_id", UUID.class), row.getString("load_type"),
                        row.getObject("activity_id", UUID.class), row.getString("reviewed_region_code"),
                        row.getBoolean("has_muscles"), row.getString("primary_name"), row.getTimestamp("performed_at").toInstant()), args.toArray());
    }

    static List<String> aliases(java.sql.Array value) throws java.sql.SQLException {
        return List.of((String[]) value.getArray());
    }

    record DayVolume(LocalDate date, long sets, BigDecimal volume) { }

    List<DayVolume> trend(UUID owner, long generation, ActivityQuery.Trend query) {
        var period = query.range();
        var args = new ArrayList<Object>(List.of(owner, generation, period.fromDate(), period.toDateExclusive()));
        String dimension = switch (query.dimension()) {
            case ALL -> "";
            case EXERCISE -> " AND se.standard_exercise_id=?";
            case FRONT_BACK -> " AND e.front_back_split=?";
            case PPL -> " AND e.ppl_split=?";
            case REGION -> " AND e.reviewed_region_code=?";
            case MUSCLE -> """
                AND EXISTS (SELECT 1 FROM exercise_muscle em JOIN muscle m ON m.id=em.muscle_id AND m.is_active
                    WHERE em.standard_exercise_id=se.standard_exercise_id AND m.id=?)
                """;
        };
        switch (query.dimension()) {
            case ALL -> { }
            case EXERCISE, MUSCLE -> args.add(query.targetId());
            default -> args.add(query.target());
        }
        if (query.dimension() == ActivityQuery.Dimension.MUSCLE
                && !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM muscle WHERE id=? AND is_active)", Boolean.class, query.targetId())))
            throw StatisticsQuery.invalid();
        if (query.dimension() == ActivityQuery.Dimension.EXERCISE
                && !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM standard_exercise WHERE id=? AND record_method='SETS_REPS')", Boolean.class, query.targetId())))
            throw StatisticsQuery.invalid();
        return jdbc.query("""
                WITH scoped AS MATERIALIZED (
                    SELECT ws.id,ws.user_id,ws.data_generation,ws.workout_date FROM workout_sessions ws WHERE
                """ + SCOPE + query.sessionScope().predicate() + """
                )
                SELECT ws.workout_date, count(*),
                    sum(ps.reps * CASE WHEN e.load_semantics='ASSISTANCE' THEN 0
                        WHEN ps.load_type='BODYWEIGHT'
                        THEN (ps.bodyweight_load->>'additionalWeightKg')::numeric ELSE ps.weight END)
                FROM scoped ws
                """ + SET_ROWS + " JOIN standard_exercise e ON e.id=se.standard_exercise_id WHERE " + PerformedFacts.WEIGHT + "\n" + dimension
                + " GROUP BY ws.workout_date ORDER BY ws.workout_date",
                (row, index) -> new DayVolume(row.getObject(1, LocalDate.class), row.getLong(2), row.getBigDecimal(3)),
                args.toArray());
    }

    List<LocalDate> deloadRecordDates(UUID owner, long generation) {
        return jdbc.query("""
                SELECT DISTINCT ws.workout_date FROM workout_sessions ws
                WHERE ws.user_id=? AND ws.data_generation=? AND ws.deload_period_id IS NOT NULL AND
                """ + PerformedFacts.CLOSED + """
                AND (EXISTS (SELECT 1 FROM performed_sets ps WHERE ps.session_id=ws.id AND
                """ + PerformedFacts.WEIGHT + """
                ) OR EXISTS (SELECT 1 FROM cardio_results c WHERE c.session_id=ws.id AND c.active_ms>0 AND
                """ + PerformedFacts.CARDIO + ")) ORDER BY ws.workout_date",
                (row, index) -> row.getObject(1, LocalDate.class), owner, generation);
    }

    record PresetPlacement(String presetVersion, String scheduleVersion, Integer day, UUID routineId,
                           String routineVersion, UUID standardExerciseId, int setCount, boolean hasCardio) { }

    List<PresetPlacement> presetPlacements(UUID owner, long generation, UUID presetId) {
        return jdbc.query("""
                SELECT p.preset_version, s.state_version, assignment."dayOfWeek", r.id, r.version,
                       w.standard_exercise_id, w.set_count,
                       EXISTS (SELECT 1 FROM routine_cardio_placements c WHERE c.routine_id=r.id
                           AND c.user_id=r.user_id AND c.data_generation=r.data_generation AND c.deleted_at IS NULL)
                FROM weekly_schedule_presets p
                JOIN weekly_schedule_state s USING (user_id, data_generation)
                LEFT JOIN LATERAL jsonb_to_recordset(p.assignments) AS assignment("dayOfWeek" integer, "routineId" uuid) ON true
                LEFT JOIN routines r ON r.user_id=p.user_id AND r.data_generation=p.data_generation
                    AND r.id=assignment."routineId" AND r.deleted_at IS NULL
                LEFT JOIN routine_weight_placements w ON w.user_id=r.user_id AND w.data_generation=r.data_generation
                    AND w.routine_id=r.id AND w.deleted_at IS NULL
                WHERE p.user_id=? AND p.data_generation=? AND p.id=?
                ORDER BY assignment."dayOfWeek", w.position
                """, (row, index) -> new PresetPlacement(row.getString(1), row.getString(2), row.getObject(3, Integer.class),
                row.getObject(4, UUID.class), row.getString(5), row.getObject(6, UUID.class), row.getInt(7), row.getBoolean(8)),
                owner, generation, presetId);
    }

    Map<UUID, Long> classifiedActualSetCounts(UUID owner, long generation, StatisticsQuery period) {
        return jdbc.query("SELECT se.standard_exercise_id, count(*) " + SET_SOURCE + WEIGHT_SET + SCOPE
                + " GROUP BY se.standard_exercise_id", rows -> {
            var counts = new HashMap<UUID, Long>();
            while (rows.next()) counts.put(rows.getObject(1, UUID.class), rows.getLong(2));
            return counts;
        }, owner, generation, period.fromDate(), period.toDateExclusive());
    }

    record PeriodRead(Input facts, List<PlanningCalculator.Anchor> anchors, Set<LocalDate> activeDates) { }

    PeriodRead read(UUID owner, long generation, StatisticsQuery period, boolean generalOnly) {
        return read(owner, generation, period, generalOnly ? ActivityQuery.SessionScope.GENERAL : ActivityQuery.SessionScope.ALL);
    }

    PeriodRead read(UUID owner, long generation, StatisticsQuery period, ActivityQuery.SessionScope sessionScope) {
        String scope = SCOPE + sessionScope.predicate();
        Object[] args = {owner, generation, period.fromDate(), period.toDateExclusive()};
        var sessions = new ArrayList<Session>();
        var anchors = new ArrayList<PlanningCalculator.Anchor>();
        var activeDates = new HashSet<LocalDate>();
        jdbc.query("""
                SELECT ws.id, ws.workout_date, ws.initial_plan_snapshot::text, ws.applied_plan_snapshot::text,
                       ws.deload_period_id IS NULL AS general, ws.workout_timeline::text, ws.status, ws.ended_at,
                       ws.timing_completed_at_checkpoint, ws.started_at, ws.schedule_version_at_start, ws.deload_plan_id,
                """ + PerformedFacts.CLOSED + " AS closed FROM workout_sessions ws WHERE " + OWNER_RANGE
                + sessionScope.predicate() + " AND (ws.deload_period_id IS NULL OR (" + PerformedFacts.CLOSED + "))"
                + NOT_CANCELLED, row -> {
            var id = row.getObject(1, UUID.class);
            var day = row.getObject(2, LocalDate.class);
            var initial = JSON.readValue(row.getString(3), InitialPlan.class);
            boolean general = row.getBoolean(5);
            var status = row.getString(7);
            // Deleted and active sessions still anchor the immutable plan at first start.
            if (general) {
                anchors.add(new PlanningCalculator.Anchor(id, day, row.getTimestamp(10).toInstant(), initial, row.getObject(11, Long.class)));
                if ("ACTIVE".equals(status)) activeDates.add(day);
            }
            if (row.getBoolean(13)) {
                var endedAt = row.getObject(8, OffsetDateTime.class);
                sessions.add(new Session(id, day, initial, JSON.readValue(row.getString(4), WorkoutSnapshotData.Plan.class), general,
                        WorkoutTiming.officialMs(row.getString(6), status, endedAt == null ? null : endedAt.toInstant(), row.getBoolean(9)), row.getObject(12, UUID.class)));
            }
        }, args);
        var sets = sets(scope,args);
        var cardio = cardio(scope,args);
        var categories = new HashMap<UUID, String>();
        if (!cardio.isEmpty()) jdbc.query("SELECT id, category FROM cardio_activity_catalog",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> categories.put(row.getObject(1, UUID.class), row.getString(2)));
        return new PeriodRead(new Input(sessions, sets, cardio, categories, replacements(scope, args)), anchors, activeDates);
    }
    private List<SetFact> sets(String scope,Object[] args) {
        return jdbc.query("""
                SELECT ps.id,ps.session_id,ps.session_exercise_id,se.standard_exercise_id,coalesce(se.name_at_addition,e.name),ps.weight,ps.reps,ps.load_type,(ps.bodyweight_load->>'additionalWeightKg')::numeric,e.load_semantics='ASSISTANCE'
                """ + SET_SOURCE + " JOIN standard_exercise e ON e.id=se.standard_exercise_id "
                + WEIGHT_SET + scope + " ORDER BY ps.id", (r, i) -> new SetFact(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class), r.getObject(4, UUID.class), r.getString(5), r.getBigDecimal(6), r.getInt(7), r.getString(8),r.getBigDecimal(9),r.getBoolean(10)), args);
    }
    private List<CardioFact> cardio(String scope,Object[] args) {
        return jdbc.query("SELECT c.session_id,c.session_activity_id,c.active_ms,c.distance,(c.measurement->>'actualSpeedKmh')::numeric,c.measurement->>'distanceSource' FROM workout_sessions ws JOIN cardio_results c ON c.session_id=ws.id WHERE c.deleted_at IS NULL AND c.status='COMPLETED' AND " + scope + " ORDER BY c.id",
                (r, i) -> new CardioFact(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getLong(3), r.getBigDecimal(4),r.getBigDecimal(5),r.getString(6)), args);
    }
    private Map<UUID, Map<UUID, Replacement>> replacements(String scope, Object[] args) {
        var replacements = new HashMap<UUID, Map<UUID, Replacement>>();
        jdbc.query("""
                SELECT ws.id,se.id,se.replacement_classification::text
                FROM workout_sessions ws JOIN session_exercises se
                  ON se.session_id=ws.id AND se.user_id=ws.user_id AND se.data_generation=ws.data_generation
                WHERE se.replaces_initial_exercise_id IS NOT NULL AND
                """ + scope, (org.springframework.jdbc.core.RowCallbackHandler) row ->
                replacements.computeIfAbsent(row.getObject(1, UUID.class), key -> new HashMap<>())
                        .put(row.getObject(2, UUID.class), JSON.readValue(row.getString(3), Replacement.class)), args);
        return replacements;
    }
    /** Raw immutable plan JSON is decoded by the completion consumer so damage can be reported as pending. */
    public record CompletionSession(UUID id,LocalDate date,Instant startedAt,String status,
            long version,long localRevision,String snapshotHash,String initialJson,Map<UUID,Integer> sets,
            Map<UUID,CardioEvidence> cardio, Map<UUID, Replacement> replacements) { }
    /** Same fact queries as general statistics, without muscle/recent/schedule reads or a routine restriction. */
    public List<CompletionSession> completionFacts(UUID owner,long generation,LocalDate from,LocalDate to,
            Instant onFrom,Instant onUntil) {
        String scope=OWNER_DATES+" AND ws.status IN ('ACTIVE','FINISHED','AUTO_CLOSED') AND ws.deload_period_id IS NULL AND ws.started_at>=?";
        var params=new ArrayList<Object>(List.of(owner,generation,from,to,java.sql.Timestamp.from(onFrom)));
        if(onUntil!=null){scope+=" AND ws.started_at<?";params.add(java.sql.Timestamp.from(onUntil));}
        var args=params.toArray();
        var counts=new HashMap<UUID,Map<UUID,Integer>>();
        sets(scope,args).forEach(s->counts.computeIfAbsent(s.sessionId(),ignored->new HashMap<>()).merge(s.exerciseId(),1,Integer::sum));
        var activities=new HashMap<UUID,Map<UUID,CardioEvidence>>();
        cardio(scope,args).forEach(c->activities.computeIfAbsent(c.sessionId(),ignored->new HashMap<>()).put(c.activityId(),
                new CardioEvidence(c.activeMs(),c.distance(),c.actualSpeedKmh())));
        var replacements = replacements(scope, args);
        return jdbc.query("SELECT ws.id,ws.workout_date,ws.started_at,ws.status,ws.version,ws.local_revision,ws.last_snapshot_hash,ws.initial_plan_snapshot::text FROM workout_sessions ws WHERE "+scope+" ORDER BY ws.workout_date,ws.id",(r,i)-> {
            UUID id=r.getObject(1,UUID.class);
            return new CompletionSession(id,r.getObject(2,LocalDate.class),r.getTimestamp(3).toInstant(),r.getString(4),r.getLong(5),r.getLong(6),r.getString(7),r.getString(8),
                    Map.copyOf(counts.getOrDefault(id,Map.of())),Map.copyOf(activities.getOrDefault(id,Map.of())), replacements.getOrDefault(id, Map.of()));
        },args);
    }
}
