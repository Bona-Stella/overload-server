package com.overload.overload_server.statistics;

import com.overload.overload_server.routine.*;
import com.overload.overload_server.workoutsession.InitialPlan;
import com.overload.overload_server.completion.ExactFraction;
import com.overload.overload_server.completion.InitialPlanCompletion;
import java.math.*;
import java.time.*;
import java.util.*;
import static com.overload.overload_server.statistics.StatisticsOverview.PlannedDay;

/** Schedule evidence supplies the denominator; each candidate is judged against its own InitialPlan. */
final class PlanningCalculator {
    record Revision(Instant recordedAt,boolean deleted,RoutineResponses.Detail plan) { }
    record Anchor(UUID id,LocalDate date,Instant startedAt,InitialPlan initial,Long scheduleVersion) { }
    record Daily(UUID firstSession,Instant firstMissed,String missedSchedule,UUID missedRoutine,String missedPlan,String state,long revision,boolean dirty) { }
    record Evidence(List<WeeklySchedule.Version> schedules,List<Revision> plans,List<Anchor> anchors,
                    Long boundaryVersion,Instant boundary,Map<LocalDate,Daily> daily,Set<LocalDate> activeDates,Set<LocalDate> returnedRestDates) { }
    record Result(List<PlannedDay> days,int knownPlannedDays,int unknownDays,int unverifiableDays,ExactFraction effective) { }
    static Result calculate(UUID owner,long generation,StatisticsQuery query,StatisticsCalculator.Input facts,Evidence evidence) {
        var result=new ArrayList<PlannedDay>();int planned=0,unknown=0,unverifiable=0;var effective=ExactFraction.ZERO;
        var sessionsByDay=new HashMap<LocalDate,List<StatisticsCalculator.Session>>();
        facts.sessions().stream().filter(StatisticsCalculator.Session::general).forEach(s->sessionsByDay.computeIfAbsent(s.date(),ignored->new ArrayList<>()).add(s));
        var counts=new HashMap<UUID,Map<UUID,Integer>>();
        facts.sets().forEach(s->counts.computeIfAbsent(s.sessionId(),ignored->new HashMap<>()).merge(s.exerciseId(),1,Integer::sum));
        var cardio=new HashMap<UUID,Map<UUID,InitialPlanCompletion.CardioEvidence>>();
        facts.cardio().forEach(c->cardio.computeIfAbsent(c.sessionId(),ignored->new HashMap<>()).put(c.activityId(),new InitialPlanCompletion.CardioEvidence(c.activeMs(),c.distance(),c.actualSpeedKmh())));
        var registration=evidence.schedules().stream().filter(s->s.version().equals("1")).map(WeeklySchedule.Version::effectiveFrom).findFirst().orElse(null);
        boolean neverRegistered=evidence.schedules().isEmpty();
        for(LocalDate date:query.fromDate().datesUntil(query.toDateExclusive()).toList()) {
            var daily=evidence.daily().get(date);
            var pinned=firstStart(evidence,date);
            var schedule=pinned!=null?atStart(evidence,pinned):daily!=null&&daily.firstMissed()!=null?
                    evidence.schedules().stream().filter(s->s.version().equals(daily.missedSchedule())).findFirst().orElse(null):atDayEnd(evidence,date);
            if (evidence.returnedRestDates().contains(date)) {
                result.add(rest(date, schedule == null ? null : schedule.version()));
                continue;
            }
            if(schedule==null){
                // No schedule existed yet, so there is no plan to verify. Only a gap after registration is missing evidence.
                if(neverRegistered||registration!=null&&date.isBefore(registration))
                    result.add(new PlannedDay(date,"BEFORE_REGISTRATION",null,null));
                else {unknown++;result.add(new PlannedDay(date,"UNKNOWN",null,null));}
                continue;
            }
            UUID routine=schedule.assignments().stream().filter(a->a.dayOfWeek()==date.getDayOfWeek().getValue()).map(WeeklySchedule.Assignment::routineId).findFirst().orElse(null);
            if(routine==null){result.add(rest(date,schedule.version()));continue;}
            RoutineResponses.Detail plan;
            if(pinned!=null) {
                var initial = pinned.initial();
                var tag = evidence.plans().stream().map(Revision::plan)
                        .filter(p -> p.id().equals(initial.routineId()) && p.version().equals(initial.routineVersion()))
                        .map(p -> Optional.ofNullable(p.tag())).findFirst().orElse(Optional.empty()).orElse(null);
                plan=detail(owner,generation,initial,tag);
            }
            else {
                Instant cutoff=date.plusDays(1).atStartOfDay(ZoneId.of(schedule.timeZone())).toInstant();
                var revision=evidence.plans().stream().filter(p->p.plan().id().equals(routine)&&p.recordedAt().isBefore(cutoff)
                            &&(daily==null||daily.firstMissed()==null||daily.missedPlan()==null||p.plan().version().equals(daily.missedPlan())))
                        .max(Comparator.comparing(Revision::recordedAt).thenComparing(p->new BigInteger(p.plan().version()))).orElse(null);
                if(revision==null){unknown++;result.add(new PlannedDay(date,"UNKNOWN",schedule.version(),null));continue;}
                plan=revision.plan();
            }
            planned++;
            var candidates=sessionsByDay.getOrDefault(date,List.of()).stream().filter(s->s.initial().routineId().equals(routine))
                    .map(s->InitialPlanCompletion.judge(s.id(),s.initial(),counts.getOrDefault(s.id(),Map.of()),cardio.getOrDefault(s.id(),Map.of()), facts.replacements().getOrDefault(s.id(), Map.of()))).filter(c->c.planned()>0).toList();
            var best=candidates.stream().max(Comparator.comparing(InitialPlanCompletion.Result::lower).thenComparing(c->c.session().toString())).orElse(null);
            var lower=best==null?ExactFraction.ZERO:best.lower();
            var upper=candidates.stream().map(InitialPlanCompletion.Result::upper).max(Comparator.naturalOrder()).orElse(ExactFraction.ZERO);
            int size=plan.weightPlacements().size()+plan.cardioPlacements().size();
            boolean pending=evidence.activeDates().contains(date);
            boolean known=!pending&&upper.compareTo(lower)==0&&size>0;
            if(!known)unverifiable++;else effective=effective.add(lower);
            String displayStatus = pending ? "PENDING" : displayStatus(candidates, size, daily);
            var fraction = known ? new StatisticsOverview.Fraction(lower.numerator().toString(), lower.denominator().toString()) : null;
            result.add(new PlannedDay(date,pending?"PENDING":known?"PLANNED":"UNVERIFIABLE",schedule.version(),plan,
                    daily==null?null:daily.dirty()?"PENDING":daily.state(),daily==null?null:Long.toString(daily.revision()),
                    new StatisticsOverview.Achievement(best==null?size:best.planned(), known?(best==null?0:best.completed()):null,
                            best==null?null:best.session(), fraction, displayStatus)));
        }
        return new Result(List.copyOf(result),planned,unknown,unverifiable,effective);
    }
    static Result deload(StatisticsQuery query, StatisticsCalculator.Input facts, Map<LocalDate, RoutineResponses.Detail> plans,
                         Set<LocalDate> due, Set<LocalDate> active) {
        var days = new ArrayList<PlannedDay>();
        int scheduled = 0, unverifiable = 0;
        var effective = ExactFraction.ZERO;
        for (var date : query.fromDate().datesUntil(query.toDateExclusive()).toList()) {
            var plan = plans.get(date);
            if (plan == null || plan.weightPlacements().isEmpty() && plan.cardioPlacements().isEmpty()) {
                days.add(rest(date, null));
                continue;
            }
            scheduled++;
            var candidates = facts.sessions().stream().filter(s -> date.equals(s.date()) && plan.id().equals(s.deloadPlanId()))
                    .map(session -> {
                        var sets = new HashMap<UUID, Integer>();
                        var cardio = new HashMap<UUID, InitialPlanCompletion.CardioEvidence>();
                        facts.sets().stream().filter(s -> s.sessionId().equals(session.id()))
                                .forEach(s -> sets.merge(s.exerciseId(), 1, Integer::sum));
                        facts.cardio().stream().filter(c -> c.sessionId().equals(session.id())).forEach(c ->
                                cardio.put(c.activityId(), new InitialPlanCompletion.CardioEvidence(c.activeMs(), c.distance(), c.actualSpeedKmh())));
                        return InitialPlanCompletion.judge(session.id(), session.initial(), sets, cardio,
                                facts.replacements().getOrDefault(session.id(), Map.of()));
                    }).filter(result -> result.planned() > 0).toList();
            var best = candidates.stream().max(Comparator.comparing(InitialPlanCompletion.Result::lower)
                    .thenComparing(result -> result.session().toString())).orElse(null);
            var lower = best == null ? ExactFraction.ZERO : best.lower();
            var upper = candidates.stream().map(InitialPlanCompletion.Result::upper).max(Comparator.naturalOrder()).orElse(ExactFraction.ZERO);
            boolean known = lower.compareTo(upper) == 0;
            if (known) effective = effective.add(lower);
            else unverifiable++;
            int size = plan.weightPlacements().size() + plan.cardioPlacements().size();
            var fraction = known ? new StatisticsOverview.Fraction(lower.numerator().toString(), lower.denominator().toString()) : null;
            String display = active.contains(date) ? "PENDING" : candidates.isEmpty() && due.contains(date)
                    ? "MISSED" : displayStatus(candidates, size, null);
            days.add(new PlannedDay(date, known ? "PLANNED" : "UNVERIFIABLE", null, plan, null, null,
                    new StatisticsOverview.Achievement(best == null ? size : best.planned(),
                            known ? best == null ? 0 : best.completed() : null, best == null ? null : best.session(),
                            fraction, display)));
        }
        return new Result(List.copyOf(days), scheduled, 0, unverifiable, effective);
    }

    private static String displayStatus(List<InitialPlanCompletion.Result> candidates, int planned, Daily daily) {
        if (candidates.stream().anyMatch(c -> c.displayStatus() == InitialPlanCompletion.Display.FULL)) return "FULL";
        if (candidates.stream().anyMatch(c -> c.displayStatus() == InitialPlanCompletion.Display.PARTIAL)) return "PARTIAL";
        if (planned == 0 || candidates.stream().anyMatch(c -> c.displayStatus() == InitialPlanCompletion.Display.UNVERIFIABLE))
            return "UNVERIFIABLE";
        if (candidates.isEmpty()) return daily != null && "MISSED".equals(daily.state()) ? "MISSED" : "SCHEDULED";
        return "BELOW";
    }
    private static PlannedDay rest(LocalDate day,String version){return new PlannedDay(day,"REST",version,null);}
    static Anchor firstStart(Evidence e,LocalDate day){
        var d=e.daily().get(day);
        if(d!=null&&d.firstSession()!=null)return e.anchors().stream().filter(a->a.id().equals(d.firstSession())).findFirst().orElse(null);
        if(d!=null&&d.firstMissed()!=null)return null;
        return e.anchors().stream().filter(a->a.date().equals(day)&&scheduled(e,a)).min(Comparator.comparing(Anchor::startedAt).thenComparing(Anchor::id)).orElse(null);
    }
    private static UUID assigned(WeeklySchedule.Version s,LocalDate day){return s==null?null:s.assignments().stream().filter(a->a.dayOfWeek()==day.getDayOfWeek().getValue()).map(WeeklySchedule.Assignment::routineId).findFirst().orElse(null);}
    private static WeeklySchedule.Version legacy(Evidence e,LocalDate day){return e.schedules().stream().filter(s->(e.boundaryVersion()==null||Long.parseLong(s.version())<e.boundaryVersion())&&!s.effectiveFrom().isAfter(day)).max(Comparator.comparing(WeeklySchedule.Version::effectiveFrom).thenComparing(s->new BigInteger(s.version()))).orElse(null);}
    private static WeeklySchedule.Version atStart(Evidence e,Anchor a){
        if(a.scheduleVersion()!=null)return e.schedules().stream().filter(s->s.version().equals(a.scheduleVersion().toString())).findFirst().orElse(null);
        return e.boundary()==null||a.startedAt().isBefore(e.boundary())?legacy(e,a.date()):null;
    }
    private static boolean scheduled(Evidence e,Anchor a){return a.initial().routineId().equals(assigned(atStart(e,a),a.date()));}
    private static WeeklySchedule.Version atDayEnd(Evidence e,LocalDate day){
        if(e.boundaryVersion()==null)return legacy(e,day);
        String zone=e.schedules().stream().filter(s->s.version().equals(e.boundaryVersion().toString())).map(WeeklySchedule.Version::timeZone).findFirst().orElse("UTC");
        Instant end=day.plusDays(1).atStartOfDay(ZoneId.of(zone)).toInstant();
        if(!end.isAfter(e.boundary()))return legacy(e,day);
        return e.schedules().stream().filter(s->Long.parseLong(s.version())>=e.boundaryVersion()&&s.recordedAt().isBefore(end)).max(Comparator.comparing(WeeklySchedule.Version::recordedAt).thenComparing(s->new BigInteger(s.version()))).orElse(null);
    }
    private static RoutineResponses.Detail detail(UUID owner,long generation,InitialPlan initial,String tag) {
        return new RoutineResponses.Detail(owner,Long.toString(generation),initial.routineId(),initial.routineVersion(),initial.routineName(),
                initial.weightExercises().stream().map(w->new RoutineResponses.Weight(w.sourcePlacementId(),w.standardExerciseId(),w.exerciseName(),w.manufacturerId(),w.loadType(),w.setCount(),w.minReps(),w.maxReps(),w.initialWeightKg(),w.approvedWeightKg(),null)).toList(),
                initial.cardioActivities().stream().map(c->new RoutineResponses.Cardio(c.sourcePlacementId(),c.plan(),null)).toList(),tag,null);
    }
}
