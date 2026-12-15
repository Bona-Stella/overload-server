package com.overload.overload_server.workoutsession;

import com.overload.overload_server.routine.RoutineRequests;
import com.overload.overload_server.workout.WorkoutInputLimits;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;
import static com.overload.overload_server.workoutsession.WorkoutSessionFailure.Reason.*;
final class WorkoutSnapshotRequests {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    static final int MAX_SNAPSHOT_BYTES = 6_000_000;

    static Finish finish(String raw) {
        return finish(raw, true);
    }
    static Finish finish(String raw, boolean averageBpmEnabled) {
        var body=parseSnapshot(raw);
        fields(body,"dataGeneration","editorDeviceId","writerEpoch","localRevision","snapshot","endedAt");
        return new Finish(snapshotBody(body, averageBpmEnabled),time(body,"endedAt"));
    }
    static Save save(String raw) {
        return save(raw, true);
    }
    static Save save(String raw, boolean averageBpmEnabled) {
        var body = parseSnapshot(raw);
        fields(body, "dataGeneration", "editorDeviceId", "writerEpoch", "localRevision", "snapshot");
        return snapshotBody(body, averageBpmEnabled);
    }

    private static Save snapshotBody(JsonNode body, boolean averageBpmEnabled) {
        long revision = counter(body, "localRevision");
        if (revision==0) throw invalid();
        var s = body.get("snapshot");
        var required = List.of("sessionExercises", "appliedPlan", "performedSets", "cardioResults", "deletedPerformedSetIds", "deletedCardioResultIds", "approvalRequests");
        var allowed = new HashSet<>(required);
        allowed.addAll(List.of("weightTiming", "originalCombinationChanged", "timeline"));
        if (!s.isObject() || required.stream().anyMatch(n->!s.has(n))) throw invalid();
        for (var n:s.propertyNames()) if (!allowed.contains(n)) throw invalid();
        if (s.has("originalCombinationChanged") && !s.get("originalCombinationChanged").isBoolean()) throw invalid();
        var identities = new ArrayList<Exercise>();
        for (var p:array(s, "sessionExercises")) {
            if (p.has("replacesInitialExerciseId")) fields(p, "id", "kind", "standardExerciseId", "replacesInitialExerciseId");
            else fields(p, "id", "kind", "standardExerciseId");
            String kind = text(p, "kind");
            UUID definition = nullableUuid(p, "standardExerciseId");
            if (!Set.of("WEIGHT", "CARDIO").contains(kind)||(kind.equals("WEIGHT")&&definition==null)) throw invalid();
            UUID original = p.has("replacesInitialExerciseId") ? uuid(p, "replacesInitialExerciseId") : null;
            if (original != null && !kind.equals("WEIGHT")) throw invalid();
            identities.add(new Exercise(uuid(p, "id"), kind, definition, original));
        }
        var plan = s.get("appliedPlan");
        fields(plan, "schemaVersion", "weightExercises", "cardioActivities");
        if (count(plan, "schemaVersion")!=2) throw invalid();
        var weights = new ArrayList<WeightPlan>();
        var cardioPlans = new ArrayList<CardioPlan>();
        for (var p:array(plan, "weightExercises")) {
            fields(p, "sessionExerciseId", "setCount", "minReps", "maxReps", "manufacturerId", "loadType");
            int min = count(p, "minReps", WorkoutInputLimits.MAX_REPS), max = count(p, "maxReps", WorkoutInputLimits.MAX_REPS);
            if (min>max) throw invalid();
            weights.add(new WeightPlan(uuid(p, "sessionExerciseId"), count(p, "setCount", WorkoutInputLimits.MAX_SETS), min, max, nullableUuid(p, "manufacturerId"), loadType(p)));
        }
        for (var p:array(plan, "cardioActivities")) {
            fields(p, "sessionActivityId", "plan");
            var rawPlan = p.get("plan");
            if (rawPlan==null||rawPlan.isNull()) throw invalid();
            cardioPlans.add(new CardioPlan(uuid(p, "sessionActivityId"), RoutineRequests.canonicalCardioPlan(rawPlan).orElseThrow(WorkoutSnapshotRequests::invalid)));
        }
        if (weights.isEmpty()&&cardioPlans.isEmpty()) throw invalid();
        var sets = new ArrayList<SetValue>();
        var setCounts = new HashMap<UUID, Integer>();
        for (var p:array(s, "performedSets")) {
            var value = set(p);
            countCompletedSet(setCounts, value.sessionExerciseId());
            sets.add(value);
        }
        var cardio = new ArrayList<Cardio>();
        for (var p:array(s, "cardioResults")) cardio.add(cardio(p, averageBpmEnabled));
        var approvals = new ArrayList<Approval>();
        for (var p:array(s, "approvalRequests")) approvals.add(approval(p));
        unique(identities.stream().map(Exercise::id).toList());
        unique(sets.stream().map(SetValue::id).toList());
        unique(cardio.stream().map(Cardio::id).toList());
        unique(approvals.stream().map(Approval::id).toList());
        unique(java.util.stream.Stream.concat(weights.stream().map(WeightPlan::sessionExerciseId), cardioPlans.stream().map(CardioPlan::sessionActivityId)).toList());
        // Identity and fact arrays are sets. Plan order and approval sequence retain domain meaning.
        identities.sort(Comparator.comparing(p -> p.id().toString()));
        sets.sort(Comparator.comparing(p -> p.id().toString()));
        cardio.sort(Comparator.comparing(p -> p.id().toString()));
        approvals.sort(Comparator.comparing((Approval p) -> p.sessionExerciseId().toString()).thenComparingLong(Approval::sequence));
        return new Save(counter(body, "dataGeneration"), uuid(body, "editorDeviceId"), counter(body, "writerEpoch"), revision,
            new State(List.copyOf(identities), new Plan(2, List.copyOf(weights), List.copyOf(cardioPlans)), List.copyOf(sets), List.copyOf(cardio), ids(s, "deletedPerformedSetIds"), ids(s, "deletedCardioResultIds"), List.copyOf(approvals),weightTiming(s),s.path("originalCombinationChanged").asBoolean(false)?Boolean.TRUE:null, timeline(s)));
    }

    static void countCompletedSet(Map<UUID, Integer> counts, UUID exerciseId) {
        if (counts.merge(exerciseId, 1, Integer::sum) > WorkoutInputLimits.MAX_SETS) throw invalid();
    }

    static SetValue set(JsonNode p) {
        optionalFields(p,"bodyweightLoad", "id", "sessionExerciseId", "ordinal", "weightKg", "reps", "completedAt", "weightContext", "manufacturerId", "loadType");
        var context = p.get("weightContext");
        fields(context, "kind", "requestId");
        String kind = text(context, "kind");
        UUID request = nullableUuid(context, "requestId");
        if (!(Set.of("INITIAL_APPROVED", "APPROVAL_REQUEST", "TODAY_ONLY").contains(kind))||(kind.equals("APPROVAL_REQUEST")!=(request!=null))) throw invalid();
        var extra=bodyweightLoad(p);String load=loadType(p);
        validateBodyweightLoad(load,extra);
        return new SetValue(uuid(p, "id"), uuid(p, "sessionExerciseId"), count(p, "ordinal"), weightKg(p, "weightKg"), count(p, "reps", WorkoutInputLimits.MAX_REPS), time(p, "completedAt"), new Context(kind, request), nullableUuid(p, "manufacturerId"), load,extra);
    }
    static BodyweightLoad bodyweightLoad(JsonNode p) {
        if (!p.has("bodyweightLoad")) return null;
        var value=p.get("bodyweightLoad");fields(value,"additionalWeightKg");
        return new BodyweightLoad(weightKg(value, "additionalWeightKg"));
    }
    static void validateBodyweightLoad(String load,BodyweightLoad extra){
        if ("BODYWEIGHT".equals(load) != (extra != null)) throw invalid();
    }
    static Cardio cardio(JsonNode p, boolean averageBpmEnabled) {
        fields(p, "id", "sessionActivityId", "status", "startedAt", "occurredAt", "result");
        String status = text(p, "status");
        Instant started = p.get("startedAt").isNull()?null:time(p, "startedAt");
        CardioValue result = null;
        var r = p.get("result");
        if (status.equals("COMPLETED")) {
            optionalFields(r,"measurement", "timerMs", "activeMs", "corrected", "distanceKm", "averageBpm");
            if (started==null) throw invalid();
            result=cardioNumbers(r,duration(r,"timerMs",0,9007199254740991L), averageBpmEnabled);
        }
        else if (!status.equals("SKIPPED")||!r.isNull()) throw invalid();
        return new Cardio(uuid(p, "id"), uuid(p, "sessionActivityId"), status, started, time(p, "occurredAt"), result);
    }
    static CardioValue cardioNumbers(JsonNode r,Long timer) {
        return cardioNumbers(r, timer, true);
    }
    private static CardioValue cardioNumbers(JsonNode r, Long timer, boolean averageBpmEnabled) {
        long active = duration(r, "activeMs", 1000, 86400000);
        if (!r.get("corrected").isBoolean()) throw invalid();
        boolean corrected = r.get("corrected").asBoolean();
        String distance = nullableCardioDecimal(r, "distanceKm");
        Integer bpm = averageBpmEnabled ? nullableCardioBpm(r) : null;
        CardioMeasurement measurement=null;
        if(r.has("measurement")&&!r.get("measurement").isNull()){
            var m=r.get("measurement");
            optionalFields(m, "actualInclinePercent", "actualSpeedKmh", "distanceSource");
            measurement = new CardioMeasurement(nullableCardioDecimal(m, "actualSpeedKmh"),
                    m.get("distanceSource").isNull() ? null : text(m, "distanceSource"), nullableCardioDecimal(m, "actualInclinePercent"));
        }
        return CardioMeasurements.normalize(new CardioValue(timer, active, corrected, distance, bpm,measurement));
    }

    static String nullableCardioDecimal(JsonNode node, String field) {
        return node.hasNonNull(field) ? decimal(node, field) : null;
    }

    static Integer nullableCardioBpm(JsonNode node) {
        if (!node.hasNonNull("averageBpm")) return null;
        int bpm = count(node, "averageBpm", 250);
        if (bpm < 20) throw invalid();
        return bpm;
    }

    static Resolve resolve(String raw) {
        var b = parse(raw);
        fields(b, "dataGeneration", "editorDeviceId", "writerEpoch", "expectedSessionVersion", "expectedLocalRevision", "sessionExerciseId", "pendingRequestIds", "decision", "occurredAt", "newApprovalRequest");
        UUID exercise = uuid(b, "sessionExerciseId");
        var ids = ids(b, "pendingRequestIds");
        if (ids.isEmpty()) throw invalid();
        String decision = text(b, "decision");
        Instant occurred = time(b, "occurredAt");
        return new Resolve(counter(b, "dataGeneration"), uuid(b, "editorDeviceId"), counter(b, "writerEpoch"), counter(b, "expectedSessionVersion"), counter(b, "expectedLocalRevision"), exercise, ids, decision, occurred, reapproval(b,exercise,occurred,decision));
    }
    static Approval reapproval(JsonNode b,UUID exercise,Instant occurred,String decision) {
        Approval next = null;
        var n = b.get("newApprovalRequest");
        if (decision.equals("REAPPROVE")) {
            fields(n, "id", "sequence", "expectedRoutineVersion", "previousApprovedWeightKg", "nextApprovedWeightKg");
            long seq = counter(n, "sequence");
            if (seq==0) throw invalid();
            next = new Approval(uuid(n, "id"), exercise, seq, null, counter(n, "expectedRoutineVersion"), weightKg(n, "previousApprovedWeightKg"), weightKg(n, "nextApprovedWeightKg"), occurred);
        }
        else if (!decision.equals("KEEP_CURRENT")||!n.isNull()) throw invalid();
        return next;
    }

    static Approval approval(JsonNode p) {
        fields(p, "id", "sessionExerciseId", "sequence", "previousRequestId", "expectedRoutineVersion", "previousApprovedWeightKg", "nextApprovedWeightKg", "occurredAt");
        long seq = counter(p, "sequence");
        if (seq==0) throw invalid();
        return new Approval(uuid(p, "id"), uuid(p, "sessionExerciseId"), seq, nullableUuid(p, "previousRequestId"), counter(p, "expectedRoutineVersion"), weightKg(p, "previousApprovedWeightKg"), weightKg(p, "nextApprovedWeightKg"), time(p, "occurredAt"));
    }

    private static JsonNode parseSnapshot(String raw) {
        if (raw == null || raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_SNAPSHOT_BYTES) throw invalid();
        return parse(raw);
    }

    static JsonNode parse(String raw) {
        try(var p = JSON.createParser(raw)) {
            JsonNode b = JSON.readTree(p);
            if (p.nextToken()!=null)throw invalid();
            return b;
        }
        catch (tools.jackson.core.JacksonException e) {
            throw invalid();
        }
    }


    private static WeightTiming weightTiming(JsonNode snapshot){
        if(!snapshot.has("weightTiming"))return null;
        var v=snapshot.get("weightTiming");fields(v,"schemaVersion","complete","intervals");
        if(count(v,"schemaVersion")!=1||!v.get("complete").isBoolean())throw invalid();
        var rows=new ArrayList<WeightInterval>();Instant previous=null;long total=0;
        for(var row:array(v,"intervals")){
            fields(row,"startedAt","endedAt","sessionExerciseId","setOrdinal","attemptId");Instant start=time(row,"startedAt"),end=time(row,"endedAt");
            if(!end.isAfter(start)||previous!=null&&start.isBefore(previous)||rows.size()>=10000)throw invalid();
            try{total=Math.addExact(total,java.time.Duration.between(start,end).toMillis());}catch(ArithmeticException e){throw invalid();}
            if(total>86400000)throw invalid();
            rows.add(new WeightInterval(start, end, uuid(row,"sessionExerciseId"), count(row,"setOrdinal"), uuid(row,"attemptId")));
            previous=end;
        }
        return new WeightTiming(1,v.get("complete").asBoolean(),List.copyOf(rows));
    }

    private static WorkoutTiming.Timeline timeline(JsonNode snapshot) {
        if (!snapshot.has("timeline")) return null;
        var value = snapshot.get("timeline");
        fields(value,"schemaVersion","throughAt","complete","phases");
        if (count(value,"schemaVersion") != 1 || !value.get("complete").isBoolean()) throw invalid();
        Instant through = time(value,"throughAt");
        var phases = new ArrayList<WorkoutTiming.Interval>();
        Instant previousEnd = null;
        for (var row : array(value,"phases")) {
            fields(row,"phase","startedAt","endedAt","sessionExerciseId");
            WorkoutTiming.Phase phase;
            try {
                phase = WorkoutTiming.Phase.valueOf(text(row,"phase"));
            } catch (IllegalArgumentException e) {
                throw invalid();
            }
            Instant start = time(row,"startedAt"), end = time(row,"endedAt");
            if (!end.isAfter(start) || end.isAfter(through) || previousEnd != null && start.isBefore(previousEnd)
                    || phases.size() >= WorkoutTiming.MAX_INTERVALS) throw invalid();
            phases.add(new WorkoutTiming.Interval(phase,start,end,nullableUuid(row,"sessionExerciseId")));
            previousEnd = end;
        }
        return new WorkoutTiming.Timeline(1,through,value.get("complete").booleanValue(),List.copyOf(phases));
    }

    static void fields(JsonNode p, String... names) {
        if (p==null||!p.isObject()||p.size()!=names.length)throw invalid();
        var allowed = Set.of(names);
        for (String n:p.propertyNames())if (!allowed.contains(n))throw invalid();
    }
    static void optionalFields(JsonNode p,String optional,String... required){
        var fields=new ArrayList<>(Arrays.asList(required));if(p!=null&&p.has(optional))fields.add(optional);fields(p,fields.toArray(String[]::new));
    }

    static Iterable<JsonNode> array(JsonNode p, String n) {
        var a = p.get(n);
        if (a==null||!a.isArray())throw invalid();
        return a;
    }

    static String text(JsonNode p, String n) {
        var v = p.get(n);
        if (v==null||!v.isString())throw invalid();
        return v.asString();
    }

    static UUID uuid(JsonNode p, String n) {
        return WorkoutSessionRequests.uuid(text(p, n));
    }

    static String loadType(JsonNode p) {
        var value = p.get("loadType");
        if (value == null) throw invalid();
        if (value.isNull()) return null;
        String code = text(p, "loadType");
        if (!Set.of("PLATE", "STACK", "DUMBBELL", "BODYWEIGHT").contains(code)) throw invalid();
        return code;
    }

    static UUID nullableUuid(JsonNode p, String n) {
        var v = p.get(n);
        if (v==null)throw invalid();
        return v.isNull()?null:uuid(p, n);
    }

    static long counter(JsonNode p, String n) {
        String s = text(p, n);
        if (!s.matches("0|[1-9][0-9]{0,18}"))throw invalid();
        try {
            return Long.parseLong(s);
        }
        catch (NumberFormatException e) {
            throw invalid();
        }
    }

    static int count(JsonNode p, String n) {
        return count(p, n, Integer.MAX_VALUE);
    }

    static int count(JsonNode p, String n, int maximum) {
        var v = p.get(n);
        if (!WorkoutInputLimits.positiveInteger(v, maximum)) throw invalid();
        return v.intValue();
    }

    static long duration(JsonNode p, String n, long min, long max) {
        var v = p.get(n);
        if (v==null||!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<min||v.longValue()>max)throw invalid();
        return v.longValue();
    }

    static String weightKg(JsonNode p, String n) {
        String value = text(p, n);
        if (!WorkoutInputLimits.weightKg(value)) throw invalid();
        return value;
    }

    static String decimal(JsonNode p, String n) {
        String s = text(p, n);
        if (!WorkoutInputLimits.canonicalDecimal(s)) throw invalid();
        return s;
    }

    static Instant time(JsonNode p, String n) {
        String s = text(p, n);
        if (!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,3})?Z")||s.startsWith("0000"))throw invalid();
        try {
            return OffsetDateTime.parse(s).toInstant();
        }
        catch (DateTimeException e) {
            throw invalid();
        }
    }

    static List<UUID> ids(JsonNode p, String n) {
        var r = new ArrayList<UUID>();
        for (var v:array(p, n)) {
            if (!v.isString())throw invalid();
            r.add(WorkoutSessionRequests.uuid(v.asString()));
        }
        unique(r);
        r.sort(Comparator.comparing(UUID::toString));
        return List.copyOf(r);
    }

    static void unique(List<UUID> ids) {
        if (new HashSet<>(ids).size()!=ids.size())throw invalid();
    }

    static WorkoutSessionFailure invalid() {
        return new WorkoutSessionFailure(INVALID_REQUEST);
    }
}
