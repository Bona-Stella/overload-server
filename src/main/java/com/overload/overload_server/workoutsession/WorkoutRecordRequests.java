package com.overload.overload_server.workoutsession;

import java.util.*;
import com.overload.overload_server.workout.WorkoutInputLimits;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotRequests.*;
import static com.overload.overload_server.workoutsession.WorkoutRecordData.*;

final class WorkoutRecordRequests {
    static Scope scope(JsonNode b) { return new Scope(counter(b,"dataGeneration"),counter(b,"expectedVersion")); }
    static Scope delete(String raw) {
        var b=parse(raw);fields(b,"dataGeneration","expectedVersion");return scope(b);
    }
    static Edit edit(String raw) {
        return edit(raw, true);
    }
    static Edit edit(String raw, boolean averageBpmEnabled) {
        var b=parse(raw);fields(b,"dataGeneration","expectedVersion","setCorrections","cardioCorrections","deletedPerformedSetIds","deletedCardioResultIds");
        var sets=new ArrayList<SetCorrection>();var cardio=new ArrayList<CardioCorrection>();
        for(var p:array(b,"setCorrections")) {
            optionalFields(p,"bodyweightLoad","id","weightKg","reps");sets.add(new SetCorrection(uuid(p,"id"),weightKg(p,"weightKg"),count(p,"reps",WorkoutInputLimits.MAX_REPS),bodyweightLoad(p)));
        }
        for(var p:array(b,"cardioCorrections")) {
            if (!p.isObject() || p.size() < 2 || !Set.of("id", "activeMs", "corrected", "distanceKm", "averageBpm", "measurement").containsAll(p.propertyNames()))
                throw invalid();
            var measurement = p.path("measurement");
            if (!measurement.isMissingNode() && !measurement.isNull()) {
                if (!measurement.isObject() || measurement.isEmpty()
                        || !Set.of("actualSpeedKmh", "actualInclinePercent", "distanceSource").containsAll(measurement.propertyNames())
                        || (measurement.has("distanceSource") && !p.has("distanceKm"))) throw invalid();
            }
            var id = uuid(p, "id");
            if (!averageBpmEnabled) ((ObjectNode) p).remove("averageBpm");
            cardio.add(new CardioCorrection(id, p));
        }
        var deletedSets=ids(b,"deletedPerformedSetIds");var deletedCardio=ids(b,"deletedCardioResultIds");
        var setIds=new ArrayList<>(sets.stream().map(SetCorrection::id).toList());setIds.addAll(deletedSets);unique(setIds);
        var cardioIds=new ArrayList<>(cardio.stream().map(CardioCorrection::id).toList());cardioIds.addAll(deletedCardio);unique(cardioIds);
        if(setIds.isEmpty()&&cardioIds.isEmpty())throw invalid();
        return new Edit(scope(b),List.copyOf(sets),List.copyOf(cardio),deletedSets,deletedCardio);
    }
    static ClosedResolve resolve(String raw) {
        var b=parse(raw);fields(b,"dataGeneration","expectedVersion","sessionExerciseId","pendingRequestIds","decision","occurredAt","newApprovalRequest","expectedApprovalEventId");
        var exercise=uuid(b,"sessionExerciseId");var pending=ids(b,"pendingRequestIds");if(pending.isEmpty())throw invalid();
        var decision=text(b,"decision");var occurred=time(b,"occurredAt");
        var expectedEvent=nullableUuid(b,"expectedApprovalEventId");
        if (decision.equals("KEEP_CURRENT") && expectedEvent!=null) throw invalid();
        return new ClosedResolve(scope(b),exercise,pending,decision,occurred,reapproval(b,exercise,occurred,decision),expectedEvent);
    }
}
