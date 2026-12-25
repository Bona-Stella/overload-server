package com.overload.overload_server.statistics;

import com.overload.overload_server.workoutsession.InitialPlan;
import com.overload.overload_server.workoutsession.WorkoutSnapshotData;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.overload.overload_server.statistics.StatisticsResponse.*;

/** Aggregates current facts; never changes plans, approval state or performed records. */
final class StatisticsCalculator {
    record Session(UUID id, LocalDate date, InitialPlan initial, WorkoutSnapshotData.Plan applied,boolean general,long officialWorkoutMs, UUID deloadPlanId) {
        Session(UUID id,LocalDate date,InitialPlan initial,WorkoutSnapshotData.Plan applied,boolean general){this(id,date,initial,applied,general,0,null);}
        Session(UUID id,LocalDate date,InitialPlan initial,WorkoutSnapshotData.Plan applied){this(id,date,initial,applied,true);}
    }
    record SetFact(UUID id, UUID sessionId, UUID exerciseId, UUID standardId, String name,
                   BigDecimal weight, int reps, String loadType, BigDecimal additionalWeight, boolean assisted) {
        SetFact(UUID id,UUID sessionId,UUID exerciseId,UUID standardId,String name,BigDecimal weight,int reps,String loadType){this(id,sessionId,exerciseId,standardId,name,weight,reps,loadType,null,false);}
        SetFact(UUID id, UUID sessionId, UUID exerciseId, UUID standardId, String name,
                BigDecimal weight, int reps, String loadType, BigDecimal additionalWeight) {
            this(id, sessionId, exerciseId, standardId, name, weight, reps, loadType, additionalWeight, false);
        }
        BigDecimal volume() {
            if (assisted) return BigDecimal.ZERO;
            var load = "BODYWEIGHT".equals(loadType) ? additionalWeight : weight;
            return load == null ? null : load.multiply(BigDecimal.valueOf(reps));
        }
    }
    record CardioFact(UUID sessionId, UUID activityId, long activeMs, BigDecimal distance,BigDecimal actualSpeedKmh,String distanceSource) {
        CardioFact(UUID sessionId,UUID activityId,long activeMs,BigDecimal distance){this(sessionId,activityId,activeMs,distance,null,null);}
    }
    record Input(List<Session> sessions, List<SetFact> sets, List<CardioFact> cardio, Map<UUID, String> cardioCategories,
                 Map<UUID, Map<UUID, com.overload.overload_server.completion.InitialPlanCompletion.Replacement>> replacements) {
        Input(List<Session> sessions, List<SetFact> sets, List<CardioFact> cardio) {
            this(sessions, sets, cardio, Map.of(), Map.of());
        }
        Input within(StatisticsQuery period) {
            var kept = sessions.stream().filter(s -> period.contains(s.date())).toList();
            if (kept.size() == sessions.size()) return this;
            var ids = kept.stream().map(Session::id).collect(java.util.stream.Collectors.toSet());
            return new Input(kept, sets.stream().filter(s -> ids.contains(s.sessionId())).toList(),
                    cardio.stream().filter(c -> ids.contains(c.sessionId())).toList(), cardioCategories, replacements);
        }
    }
    record PlannedWeight(LocalDate date, UUID standardId, String name, int sets) { }
    private record CardioKey(String kind, String name) { }

    static StatisticsResponse calculate(UUID owner, long generation, StatisticsQuery query, Input input, List<PlannedWeight> plans) {
        var total = new Count();
        var dayWeights = new TreeMap<LocalDate, Count>();
        var dayCardio = new HashMap<LocalDate, Long>();
        query.fromDate().datesUntil(query.toDateExclusive()).forEach(date -> dayWeights.put(date, new Count()));
        var sessions = new HashMap<UUID, Session>();
        var exerciseNames = new HashMap<UUID, String>();
        var exercises = new TreeMap<UUID, Count>();
        for (var session : input.sessions()) {
            sessions.put(session.id(), session);
        }
        for (var weight : plans) {
            exerciseNames.putIfAbsent(weight.standardId(), weight.name());
            total.planned += weight.sets();
            dayWeights.get(weight.date()).planned += weight.sets();
            exercises.computeIfAbsent(weight.standardId(), ignored -> new Count()).planned += weight.sets();
        }
        for (var set : input.sets()) {
            var session = sessions.get(set.sessionId());
            if (session == null) throw new IllegalStateException("Set outside selected sessions");
            exerciseNames.putIfAbsent(set.standardId(), set.name());
            total.add(set);
            dayWeights.get(session.date()).add(set);
            exercises.computeIfAbsent(set.standardId(), ignored -> new Count()).add(set);
        }
        var cardio = new LinkedHashMap<CardioKey, CardioCount>();
        long cardioMs = 0;
        for (var fact : input.cardio()) {
            var session = sessions.get(fact.sessionId());
            if (session == null) throw new IllegalStateException("Cardio outside selected sessions");
            var plan = cardioKey(session,fact);
            var count = cardio.computeIfAbsent(plan, ignored -> new CardioCount());
            count.ms = Math.addExact(count.ms, fact.activeMs());
            cardioMs = Math.addExact(cardioMs, fact.activeMs());
            dayCardio.merge(session.date(), fact.activeMs(), Math::addExact);
            if (fact.distance() == null) count.missing++; else { count.distance = count.distance.add(fact.distance()); count.distances++; }
        }
        String officialWorkoutMs = Long.toString(input.sessions().stream().mapToLong(Session::officialWorkoutMs).sum());
        // The overview service supplies schedule coverage and achievement before exposing this result.
        return new StatisticsResponse(owner, Long.toString(generation), query.fromDate(), query.toDateExclusive(),
                null, null, null, total.value(), Long.toString(cardioMs), Integer.toString(dayCardio.size()),
                dayWeights.entrySet().stream().map(e -> new Day(e.getKey(), e.getValue().value(), Long.toString(dayCardio.getOrDefault(e.getKey(), 0L)))).toList(),
                exercises.entrySet().stream().map(e -> new Exercise(e.getKey(), exerciseNames.get(e.getKey()), e.getValue().value())).toList(),
                cardio.entrySet().stream().sorted(Comparator.comparing(e -> e.getKey().kind() + e.getKey().name()))
                        .map(e -> new Cardio(e.getKey().kind(), e.getKey().name(), Long.toString(e.getValue().ms),
                                e.getValue().distances == 0 ? null : decimal(e.getValue().distance), Long.toString(e.getValue().missing))).toList(),
                officialWorkoutMs);
    }
    private static CardioKey cardioKey(Session session,CardioFact fact){
        return session.applied().cardioActivities().stream().filter(p->p.sessionActivityId().equals(fact.activityId()))
                .map(p->new CardioKey(p.plan().get("kind").asString(),p.plan().get("name").asString())).findFirst()
                .orElseGet(()->session.initial().cardioActivities().stream().filter(p->p.sessionActivityId().equals(fact.activityId()))
                    .map(p->new CardioKey(p.plan().kind(),p.plan().name())).findFirst().orElse(new CardioKey("UNCLASSIFIED","미분류 유산소")));
    }
    static List<StatisticsOverview.CardioTotal> cardioByKind(Input input){
        var sessions=new HashMap<UUID,Session>();input.sessions().forEach(s->sessions.put(s.id(),s));
        class Totals {long ms,missing;final BigDecimal[] amounts={BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO};final long[] counts=new long[3];}
        var groups=new TreeMap<String,Totals>();
        for(var fact:input.cardio()){
            var group=groups.computeIfAbsent(cardioKey(sessions.get(fact.sessionId()),fact).kind(),ignored->new Totals());group.ms=Math.addExact(group.ms,fact.activeMs());
            if(fact.distance()==null){group.missing++;continue;}
            int source="MANUAL".equals(fact.distanceSource())?0:"CALCULATED".equals(fact.distanceSource())?1:2;
            group.amounts[source]=group.amounts[source].add(fact.distance());group.counts[source]++;
        }
        return groups.entrySet().stream().map(entry->{var t=entry.getValue();long count=t.counts[0]+t.counts[1]+t.counts[2];
            return new StatisticsOverview.CardioTotal(entry.getKey(),Long.toString(t.ms),count==0?null:decimal(t.amounts[0].add(t.amounts[1]).add(t.amounts[2])),
                t.counts[0]==0?null:decimal(t.amounts[0]),t.counts[1]==0?null:decimal(t.amounts[1]),t.counts[2]==0?null:decimal(t.amounts[2]),
                Long.toString(t.counts[0]),Long.toString(t.counts[1]),Long.toString(t.counts[2]),Long.toString(t.missing));}).toList();
    }

    static List<StatisticsOverview.CardioCategoryTotal> cardioByCategory(Input input) {
        record Category(long activeMs, BigDecimal distance, long measured, long missing) {
            Category add(CardioFact fact) {
                long time = Math.addExact(activeMs, fact.activeMs());
                return fact.distance() == null ? new Category(time, distance, measured, missing + 1)
                        : new Category(time, distance.add(fact.distance()), measured + 1, missing);
            }
        }
        var activities = new HashMap<UUID, UUID>();
        for (var session : input.sessions()) {
            for (var item : session.initial().cardioActivities()) {
                if (item.plan().activityId() != null) activities.put(item.sessionActivityId(), item.plan().activityId());
            }
            for (var item : session.applied().cardioActivities()) {
                var reference = item.plan().get("activityId");
                if (reference != null && reference.isString()) activities.put(item.sessionActivityId(), UUID.fromString(reference.asString()));
            }
        }
        var totals = new TreeMap<String, Category>();
        for (var fact : input.cardio()) {
            var activity = activities.get(fact.activityId());
            if (activity == null) continue;
            var category = input.cardioCategories().get(activity);
            if (category != null) totals.compute(category, (key, value) ->
                    (value == null ? new Category(0, BigDecimal.ZERO, 0, 0) : value).add(fact));
        }
        return totals.entrySet().stream().map(entry -> {
            var total = entry.getValue();
            return new StatisticsOverview.CardioCategoryTotal(entry.getKey(), Long.toString(total.activeMs()),
                    total.measured() == 0 ? null : decimal(total.distance()), Long.toString(total.missing()));
        }).toList();
    }

    private static String decimal(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static final class Count {
        long planned, completed, reps, withoutVolume;
        BigDecimal volume = BigDecimal.ZERO;
        void add(SetFact set) {
            completed++;
            reps = Math.addExact(reps, set.reps());
            // Only explicit extra load is evidence for BODYWEIGHT; never infer it from weight.
            var performedVolume = set.volume();
            if (performedVolume == null) withoutVolume++;
            else volume = volume.add(performedVolume);
        }
        Weight value() { return new Weight(Long.toString(planned), Long.toString(completed), Long.toString(reps),
                completed == withoutVolume ? null : decimal(volume), Long.toString(withoutVolume)); }
    }
    private static final class CardioCount { long ms, missing, distances; BigDecimal distance = BigDecimal.ZERO; }
}
