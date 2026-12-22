package com.overload.overload_server.statistics;

import com.overload.overload_server.deload.DeloadPeriods;
import com.overload.overload_server.routine.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Repository
class PlanningRepository {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final WorkoutCalendarRepository calendars;
    private final DeloadPeriods deloadPeriods;
    private final Clock clock;
    PlanningRepository(JdbcTemplate jdbc, WorkoutCalendarRepository calendars, DeloadPeriods deloadPeriods,
                       org.springframework.beans.factory.ObjectProvider<Clock> clocks) {
        this.jdbc=jdbc;
        this.calendars=calendars;
        this.deloadPeriods=deloadPeriods;
        this.clock=clocks.getIfAvailable(Clock::systemUTC);
    }
    PlanningCalculator.Result deload(UUID owner, long generation, StatisticsQuery query, StatisticsCalculator.Input facts) {
        var plans = new LinkedHashMap<LocalDate, RoutineResponses.Detail>();
        var due = new HashSet<LocalDate>();
        var active = new HashSet<LocalDate>();
        var now = clock.instant();
        // A started session keeps its dated planning origin even after the calendar slot is reassigned.
        jdbc.query("""
                SELECT DISTINCT ON (p.planned_date) p.id,
                    coalesce(ws.initial_plan_snapshot->>'routineVersion',p.version::text), p.planned_date,
                    coalesce(ws.initial_plan_snapshot->'deloadOrigin'->'content',p.current_plan)::text,
                    d.time_zone, EXISTS (SELECT 1 FROM workout_sessions open
                        WHERE open.deload_plan_id=p.id AND open.workout_date=p.planned_date
                          AND open.status='ACTIVE' AND open.deleted_at IS NULL AND open.abandoned_at IS NULL)
                FROM deload_temporary_plans p JOIN deload_periods d ON d.id=p.period_id
                LEFT JOIN workout_sessions ws ON ws.deload_plan_id=p.id AND ws.workout_date=p.planned_date
                    AND ws.abandoned_at IS NULL AND (ws.deleted_at IS NULL OR ws.had_deload_activity)
                WHERE d.user_id=? AND d.data_generation=? AND d.status IN ('ACTIVE','COMPLETED')
                  AND (p.deleted_at IS NULL OR ws.id IS NOT NULL) AND p.planned_date>=? AND p.planned_date<?
                  AND p.planned_date>=d.start_date AND p.planned_date<=coalesce(d.closed_date,d.maximum_end_date)
                ORDER BY p.planned_date, d.started_at DESC, d.id DESC, ws.started_at NULLS LAST, ws.id, p.id DESC
                """, row -> {
            var content = JSON.readValue(row.getString(4), com.overload.overload_server.deload.DeloadTemporaryPlans.Content.class);
            var date = row.getObject(3, LocalDate.class);
            plans.put(date, new RoutineResponses.Detail(owner, Long.toString(generation),
                    row.getObject(1, UUID.class), row.getString(2), content.label(), content.weights(), content.cardio(), content.tag(), null));
            if (!date.isAfter(DailyTrainingReviewService.dueDate(now, row.getString(5)))) due.add(date);
            if (row.getBoolean(6)) active.add(date);
        }, owner, generation, query.fromDate(), query.toDateExclusive());
        return PlanningCalculator.deload(query, facts, plans, due, active);
    }

    PlanningCalculator.Evidence read(UUID owner,long generation,StatisticsQuery query, StatisticsRepository.PeriodRead period) {
        var calendar=calendars.control(owner,generation);long boundary=calendar.map(WorkoutCalendarRepository.Control::baselineVersion).orElse(Long.MAX_VALUE);
        String calendarZone=calendar.map(WorkoutCalendarRepository.Control::timeZone).orElse("UTC");
        var named=new NamedParameterJdbcTemplate(jdbc);var params=new HashMap<String,Object>();
        params.put("owner",owner);params.put("generation",generation);params.put("boundary",boundary);params.put("zone",calendarZone);
        var originVersions = period.anchors().stream().map(PlanningCalculator.Anchor::scheduleVersion)
                .filter(Objects::nonNull).distinct().toList();
        params.put("originVersions", originVersions.isEmpty() ? List.of(-1L) : originVersions);
        params.put("from",query.fromDate());params.put("to",query.toDateExclusive());
        params.put("fromInstant",java.sql.Timestamp.from(query.fromDate().atStartOfDay(ZoneId.of(calendarZone)).toInstant()));
        params.put("toInstant",java.sql.Timestamp.from(query.toDateExclusive().atStartOfDay(ZoneId.of(calendarZone)).toInstant()));
        var schedules=named.query("""
            WITH scoped AS NOT MATERIALIZED (SELECT * FROM weekly_schedule_versions WHERE user_id=:owner AND data_generation=:generation),
            legacy AS (SELECT DISTINCT ON(effective_from) * FROM scoped WHERE version<:boundary AND effective_from<:to
                AND(effective_from>=:from OR effective_from=(SELECT max(effective_from) FROM scoped WHERE version<:boundary AND effective_from<:from)) ORDER BY effective_from,version DESC),
            modern AS (SELECT DISTINCT ON((recorded_at AT TIME ZONE time_zone)::date) * FROM scoped WHERE version>=:boundary AND recorded_at<:toInstant
                AND(recorded_at>=:fromInstant OR recorded_at=(SELECT max(recorded_at) FROM scoped WHERE version>=:boundary AND recorded_at<:fromInstant))
                ORDER BY (recorded_at AT TIME ZONE time_zone)::date,recorded_at DESC,version DESC),
            origins AS (SELECT missed_schedule_version FROM daily_training_assessments
                WHERE user_id=:owner AND data_generation=:generation AND workout_date>=:from AND workout_date<:to),
            relevant AS (SELECT * FROM legacy UNION SELECT * FROM modern UNION SELECT * FROM scoped
                WHERE version=1 OR version=:boundary OR version IN (:originVersions) OR version IN (SELECT * FROM origins))
            SELECT version,effective_from,time_zone,recorded_at,assignments::text FROM relevant ORDER BY recorded_at,version
            """,params,(r,i)->new WeeklySchedule.Version(r.getString(1),r.getObject(2,LocalDate.class),r.getString(3),r.getTimestamp(4).toInstant(),List.of(JSON.readValue(r.getString(5),WeeklySchedule.Assignment[].class))));
        var ids=schedules.stream().flatMap(s->s.assignments().stream()).map(WeeklySchedule.Assignment::routineId).distinct().toList();
        List<PlanningCalculator.Revision> plans=List.of();
        if(!ids.isEmpty()) {
            String zone=schedules.getFirst().timeZone();var args=new ArrayList<Object>();args.add(zone);args.add(owner);args.add(generation);args.addAll(ids);args.add(query.toDateExclusive());args.add(query.fromDate());args.add(query.fromDate());
            String sql="""
                    WITH source AS (
                      SELECT
                        routine_id,routine_version,recorded_at,deleted,plan,(recorded_at AT TIME ZONE ?)::date AS local_day
                      FROM routine_plan_history WHERE user_id=? AND data_generation=? AND routine_id IN (
                    """+String.join(",",Collections.nCopies(ids.size(),"?"))+"""
                      )
                    ), daily AS (
                      SELECT DISTINCT ON (routine_id,local_day) * FROM source WHERE local_day<?
                      ORDER BY routine_id,local_day,recorded_at DESC,routine_version DESC
                    ) SELECT recorded_at,deleted,plan::text FROM daily d WHERE local_day>=?
                      OR local_day=(SELECT max(local_day) FROM daily p WHERE p.routine_id=d.routine_id AND p.local_day<?)
                    ORDER BY recorded_at,routine_version
                    """;
            plans=jdbc.query(sql,(r,i)->new PlanningCalculator.Revision(r.getTimestamp(1).toInstant(),r.getBoolean(2),JSON.readValue(r.getString(3),RoutineResponses.Detail.class)),args.toArray());
        }
        var daily=new HashMap<LocalDate,PlanningCalculator.Daily>();
        jdbc.query("SELECT * FROM daily_training_assessments WHERE user_id=? AND data_generation=? AND workout_date>=? AND workout_date<?",r->{
            var missed=r.getTimestamp("first_missed_at");daily.put(r.getObject("workout_date",LocalDate.class),new PlanningCalculator.Daily(r.getObject("first_session_id",UUID.class),missed==null?null:missed.toInstant(),r.getString("missed_schedule_version"),r.getObject("missed_routine_id",UUID.class),r.getString("missed_plan_version"),r.getString("state"),r.getLong("revision"),r.getBoolean("needs_recheck")));
        },owner,generation,query.fromDate(),query.toDateExclusive());
        var frozen=named.query("""
            SELECT DISTINCT p.recorded_at,p.deleted,p.plan::text FROM routine_plan_history p JOIN daily_training_assessments d
            ON p.user_id=d.user_id AND p.data_generation=d.data_generation AND p.routine_id=d.missed_routine_id AND p.routine_version=d.missed_plan_version
            WHERE d.user_id=:owner AND d.data_generation=:generation AND d.workout_date>=:from AND d.workout_date<:to
            UNION
            SELECT p.recorded_at,p.deleted,p.plan::text FROM routine_plan_history p JOIN workout_sessions ws
            ON p.user_id=ws.user_id AND p.data_generation=ws.data_generation
              AND p.routine_id::text=ws.initial_plan_snapshot->>'routineId'
              AND p.routine_version::text=ws.initial_plan_snapshot->>'routineVersion'
            WHERE ws.user_id=:owner AND ws.data_generation=:generation AND ws.workout_date>=:from AND ws.workout_date<:to
              AND ws.deload_period_id IS NULL
            """,params,(r,i)->new PlanningCalculator.Revision(r.getTimestamp(1).toInstant(),r.getBoolean(2),JSON.readValue(r.getString(3),RoutineResponses.Detail.class)));
        if(!frozen.isEmpty()){plans=new ArrayList<>(plans);plans.addAll(frozen);}
        var restDays = deloadPeriods.returnedRestDates(owner, generation, query.fromDate(), query.toDateExclusive());
        return new PlanningCalculator.Evidence(schedules,plans,period.anchors(),calendar.isEmpty()?null:boundary,calendar.map(WorkoutCalendarRepository.Control::boundary).orElse(null),daily,period.activeDates(),restDays);
    }
}
