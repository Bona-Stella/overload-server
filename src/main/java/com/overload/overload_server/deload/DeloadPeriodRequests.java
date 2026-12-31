package com.overload.overload_server.deload;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;
import static com.overload.overload_server.deload.DeloadPlan.*;

final class DeloadPeriodRequests {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    record Preview(long generation,UUID presetId,Choice choice){}
    record MethodPreview(long generation,long version,Choice choice){}
    record Start(long generation,UUID requestId,String previewToken,UUID presetId,Choice choice){}
    record End(long generation, long expectedVersion, UUID requestId) {}
    record Notice(long generation, UUID requestId) {}
    static long returnGeneration(String raw) {
        var body = parse(raw);
        fields(body, "dataGeneration");
        return counter(body.get("dataGeneration"));
    }
    static Notice notice(String raw) {
        var body=parse(raw);
        fields(body,"dataGeneration","requestId");
        return new Notice(counter(body.get("dataGeneration")),id(text(body,"requestId")));
    }
    static End end(String raw) {
        var body=parse(raw);
        fields(body,"dataGeneration","expectedVersion","requestId");
        return new End(counter(body.get("dataGeneration")),counter(body.get("expectedVersion")),id(text(body,"requestId")));
    }
    static DeloadTemporaryPlans.Edit edit(String raw, UUID routine) {
        var body = parse(raw);
        routineFields(body, false);
        return new DeloadTemporaryPlans.Edit(write(body), routine, content(body, routine));
    }

    static DeloadTemporaryPlans.Create create(String raw) {
        var body = parse(raw);
        var write = write(body);
        if (body.has("sourceRoutineIds")) {
            fields(body,"dataGeneration","expectedVersion","requestId","sourceRoutineIds");
            var sources = body.get("sourceRoutineIds");
            if (!sources.isArray() || sources.isEmpty()) throw invalid();
            var ids = new LinkedHashSet<UUID>();
            for (var source : sources) {
                if (!source.isString() || !ids.add(id(source.asString()))) throw invalid();
            }
            return new DeloadTemporaryPlans.Create(write, List.copyOf(ids), null, true);
        }
        boolean automatic = body.has("automatic");
        routineFields(body, automatic);
        if (automatic && !body.get("automatic").isBoolean()) throw invalid();
        return new DeloadTemporaryPlans.Create(write, List.of(), content(body,write.request()),
            automatic && body.get("automatic").asBoolean());
    }

    static DeloadTemporaryPlans.Retain retain(String raw, UUID routine) {
        var body = parse(raw);
        fields(body,"dataGeneration","expectedVersion","requestId","retained");
        if (!body.get("retained").isBoolean()) throw invalid();
        return new DeloadTemporaryPlans.Retain(write(body), routine, body.get("retained").asBoolean());
    }

    static DeloadTemporaryPlans.Write remove(String raw) {
        var body = parse(raw);
        fields(body,"dataGeneration","expectedVersion","requestId");
        return write(body);
    }

    static DeloadTemporaryPlans.BulkDelete bulkDelete(String raw) {
        var body = parse(raw);
        fields(body, "dataGeneration", "expectedVersion", "requestId", "routines");
        var routines = body.get("routines");
        if (!routines.isArray() || routines.isEmpty()) throw invalid();
        var seen = new HashSet<UUID>();
        var targets = new ArrayList<DeloadTemporaryPlans.DeleteTarget>();
        for (var item : routines) {
            fields(item, "id", "expectedVersion");
            var id = id(text(item, "id"));
            if (!seen.add(id)) throw invalid();
            targets.add(new DeloadTemporaryPlans.DeleteTarget(id, counter(item.get("expectedVersion"))));
        }
        targets.sort(Comparator.comparing(DeloadTemporaryPlans.DeleteTarget::id));
        return new DeloadTemporaryPlans.BulkDelete(write(body), List.copyOf(targets));
    }

    static DeloadTemporaryPlans.ScheduleChange schedule(String raw) {
        var body = parse(raw);
        boolean swap = body.has("swap");
        if (swap) {
            fields(body,"dataGeneration","expectedVersion","requestId","assignments","swap");
            if (!body.get("swap").isBoolean() || !body.get("swap").asBoolean()) throw invalid();
        } else {
            fields(body,"dataGeneration","expectedVersion","requestId","assignments");
        }
        var assignments = body.get("assignments");
        if (!assignments.isArray() || assignments.isEmpty() || assignments.size() > 10) throw invalid();
        if (swap && assignments.size() != 2) throw invalid();
        var dates = new HashSet<LocalDate>();
        var result = new ArrayList<DeloadTemporaryPlans.Assignment>();
        for (var assignment : assignments) {
            fields(assignment,"date","routineId");
            var day = date(text(assignment,"date"));
            if (!dates.add(day)) throw invalid();
            result.add(new DeloadTemporaryPlans.Assignment(day, assignment.get("routineId").isNull()
                ? null : id(text(assignment,"routineId"))));
        }
        return new DeloadTemporaryPlans.ScheduleChange(new DeloadTemporaryPlans.Schedule(write(body), List.copyOf(result)), swap);
    }

    private static DeloadTemporaryPlans.Write write(JsonNode body) {
        return new DeloadTemporaryPlans.Write(counter(body.get("dataGeneration")),counter(body.get("expectedVersion")),
            id(text(body,"requestId")));
    }
    private static com.overload.overload_server.routine.RoutineRequests.Create content(JsonNode body,UUID id) {
        var values=new LinkedHashMap<String,Object>();
        values.put("id",id);
        for(String field:List.of("dataGeneration","name","weightPlacements","cardioPlacements"))values.put(field,body.get(field));
        if (body.has("tag")) values.put("tag",body.get("tag"));
        return com.overload.overload_server.routine.RoutineRequests.canonicalCreate(JSON.writeValueAsString(values)).orElseThrow(DeloadPeriodRequests::invalid);
    }
    private static void routineFields(JsonNode body, boolean automatic) {
        var names = new ArrayList<>(List.of("dataGeneration","expectedVersion","requestId","name","weightPlacements","cardioPlacements"));
        if (automatic) names.add("automatic");
        if (body.has("tag")) names.add("tag");
        fields(body,names.toArray(String[]::new));
    }
    private static LocalDate date(String text) {
        try {
            var date=LocalDate.parse(text);
            if(!date.toString().equals(text))throw invalid();
            return date;
        } catch(DateTimeException bad) { throw invalid(); }
    }
    static DeloadTemporaryPlans.Change change(String raw) {
        var body = parse(raw);
        fields(body,"dataGeneration","expectedVersion","requestId","method","split","dates","previewToken");
        var write = write(body);
        var token = text(body,"previewToken");
        if (!token.matches("[0-9a-f]{64}")) throw invalid();
        return new DeloadTemporaryPlans.Change(write.generation(),write.version(),write.request(),choice(body),token);
    }
    static MethodPreview methodPreview(String raw) {
        var b=parse(raw);fields(b,"dataGeneration","expectedVersion","method","split","dates");
        return new MethodPreview(counter(b.get("dataGeneration")),counter(b.get("expectedVersion")),choice(b));
    }
    static UUID id(String text){try{var id=UUID.fromString(text);if(!id.toString().equalsIgnoreCase(text))throw invalid();return id;}catch(IllegalArgumentException bad){throw invalid();}}
    private static DeloadPeriodFailure invalid(){return DeloadPeriodFailure.invalid();}
    static Preview preview(String raw) {
        var b=parse(raw);
        UUID preset=selection(b,"dataGeneration","method","split","dates");
        return new Preview(counter(b.get("dataGeneration")),preset,choice(b));
    }
    static Start start(String raw) {
        var b=parse(raw);
        UUID preset=selection(b,"dataGeneration","requestId","previewToken","method","split","dates");
        String token=text(b,"previewToken");
        if(!token.matches("[0-9a-f]{64}"))throw invalid();
        return new Start(counter(b.get("dataGeneration")),id(text(b,"requestId")),token,preset,choice(b));
    }
    private static UUID selection(JsonNode body, String... required) {
        if (body == null || !body.has("presetId")) {
            fields(body, required);
            return null;
        }
        var names = Arrays.copyOf(required, required.length + 1);
        names[required.length] = "presetId";
        fields(body, names);
        return id(text(body, "presetId"));
    }
    private static Choice choice(JsonNode b) {
        try{var dates=new ArrayList<LocalDate>();var list=b.get("dates");if(!list.isArray()||list.size()>7)throw DeloadPeriodFailure.invalid();for(var d:list){if(!d.isString())throw DeloadPeriodFailure.invalid();var date=LocalDate.parse(d.asString());if(!date.toString().equals(d.asString()))throw DeloadPeriodFailure.invalid();dates.add(date);}return new Choice(Method.valueOf(text(b,"method")),Split.valueOf(text(b,"split")),List.copyOf(dates));}catch(IllegalArgumentException|DateTimeException bad){throw DeloadPeriodFailure.invalid();}
    }
    private static long counter(JsonNode n){if(n==null||!n.isString()||!n.asString().matches("0|[1-9][0-9]{0,18}"))throw DeloadPeriodFailure.invalid();try{return Long.parseLong(n.asString());}catch(NumberFormatException bad){throw DeloadPeriodFailure.invalid();}}
    private static String text(JsonNode b,String key){var n=b.get(key);if(n==null||!n.isString())throw DeloadPeriodFailure.invalid();return n.asString();}
    private static void fields(JsonNode b,String... keys){if(b==null||!b.isObject()||b.size()!=keys.length||Arrays.stream(keys).anyMatch(k->!b.has(k)))throw DeloadPeriodFailure.invalid();}
    private static JsonNode parse(String raw){try(var parser=JSON.createParser(raw)){var b=JSON.readTree(parser);if(parser.nextToken()!=null)throw DeloadPeriodFailure.invalid();return b;}catch(tools.jackson.core.JacksonException bad){throw DeloadPeriodFailure.invalid();}}
}
