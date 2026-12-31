package com.overload.overload_server.routine;

import com.overload.overload_server.workout.WorkoutInputLimits;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Local, strict HTTP boundary; does not change the existing authentication/workout JSON mapper. */
public final class RoutineRequests {
	private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
	private RoutineRequests() { }
	/** Shares the existing plan boundary without exposing routine-internal exceptions across domains. */
	public static Optional<Create> canonicalCreate(String raw) {
		try{return Optional.of(create(raw));}catch(RoutineFailure invalid){return Optional.empty();}
	}
	public enum Mode { NEW, EXISTING, RESTORE }
	private enum CompositionInput { CREATE, UPDATE, FILE }
	/** Reuses the existing closed CardioPlan contract without changing the routine HTTP boundary. */
    public static Plan readCanonicalCardioPlan(JsonNode value) {
        return cardioPlan(value);
    }

	public static Optional<JsonNode> canonicalCardioPlan(JsonNode value) {
		try {
			return Optional.of(JSON.valueToTree(RoutineResponses.plan(cardioPlan(value))));
		} catch (RoutineFailure failure) { return Optional.empty(); }
	}
	public record Weight(Mode mode, UUID id, UUID standardExerciseId, UUID manufacturerId, String loadType,
			int setCount, int minReps, int maxReps, BigDecimal initialWeightKg) { }
	public record Plan(String kind, String name, int targetSeconds, BigDecimal targetDistanceKm,
			String intensityMode, BigDecimal intensityValue, BigDecimal inclinePercent, BigDecimal resistance, UUID activityId, UUID standardExerciseId,
            RoutineResponses.GoalRange heartRateBpm, RoutineResponses.GoalRange cadence) {
        public Plan { heartRateBpm = null; }
        public Plan(String k,String n,int t,BigDecimal d,String m,BigDecimal v,BigDecimal i,BigDecimal r,UUID a,UUID standard){
            this(k,n,t,d,m,v,i,r,a,standard,null,null);
        }
        public Plan(String k,String n,int t,BigDecimal d,String m,BigDecimal v,BigDecimal i,BigDecimal r){this(k,n,t,d,m,v,i,r,null,null);}
        public Plan(String k,String n,int t,BigDecimal d,String m,BigDecimal v,BigDecimal i,BigDecimal r,UUID a){this(k,n,t,d,m,v,i,r,a,null);}
        public boolean sameCardioIdentity(Plan previous) {
            return Objects.equals(standardExerciseId, previous.standardExerciseId)
                    && Objects.equals(activityId, previous.activityId)
                    && (activityId == null || (kind.equals(previous.kind) && name.equals(previous.name)));
        }
    }
	public record Cardio(Mode mode, UUID id, Plan plan) { }
	public record Approval(UUID placementId, BigDecimal nextApprovedWeightKg, Instant occurredAt) { }
	public record Create(UUID id, long dataGeneration, String name, List<Weight> weightPlacements, List<Cardio> cardioPlacements, String tag) { public Create(UUID id,long dataGeneration,String name,List<Weight> weights,List<Cardio> cardio){this(id,dataGeneration,name,weights,cardio,null);} }
	public record Update(long dataGeneration, long expectedVersion, String name, List<Weight> weightPlacements,
			List<Cardio> cardioPlacements, List<Approval> weightApprovals, String tag, boolean tagProvided) { public Update(long g,long v,String n,List<Weight>w,List<Cardio>c,List<Approval>a){this(g,v,n,w,c,a,null,false);} }
	public record Delete(long dataGeneration, long expectedVersion) { }
	public record DeleteTarget(UUID id, long expectedVersion) { }
	public record BulkDelete(long dataGeneration, List<DeleteTarget> routines) { }

	public static Create create(String raw) {
		var body = parse(raw);
		fieldsWithTag(body, "id", "dataGeneration", "name", "weightPlacements", "cardioPlacements");
		var weights = weights(body, CompositionInput.CREATE); var cardio = cardio(body, CompositionInput.CREATE); composition(weights, cardio);
		return new Create(uuid(text(body, "id")), counter(body, "dataGeneration"), name(body, "name"), weights, cardio, tag(body));
	}
	static Create fileCreate(JsonNode body, long generation) {
		fieldsWithTag(body, "name", "weightPlacements", "cardioPlacements");
		var weights = weights(body, CompositionInput.FILE);
		var cardio = cardio(body, CompositionInput.FILE);
		composition(weights, cardio);
		return new Create(UUID.randomUUID(), generation, name(body, "name"), weights, cardio, tag(body));
	}

	public static Update update(String raw) {
		var body = parse(raw);
		fieldsWithTag(body, "dataGeneration", "expectedVersion", "name", "weightPlacements", "cardioPlacements", "weightApprovals");
		var weights = weights(body, CompositionInput.UPDATE); var cardio = cardio(body, CompositionInput.UPDATE); composition(weights, cardio);
		var approvals = new ArrayList<Approval>(); var seen = new HashSet<UUID>();
		for (var item : array(body, "weightApprovals")) {
			fields(item, "placementId", "nextApprovedWeightKg", "occurredAt");
			UUID id = uuid(text(item, "placementId"));
			if (!seen.add(id) || weights.stream().noneMatch(weight -> weight.id().equals(id) && weight.mode() != Mode.NEW)) throw invalid();
			String time = text(item, "occurredAt");
			if (!time.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,3})?Z") || time.startsWith("0000")) throw invalid();
			try { approvals.add(new Approval(id, weightKg(item, "nextApprovedWeightKg"), Instant.parse(time))); }
			catch (java.time.DateTimeException failure) { throw invalid(); }
		}
		return new Update(counter(body, "dataGeneration"), counter(body, "expectedVersion"), name(body, "name"), weights, cardio, List.copyOf(approvals),tag(body),body.has("tag"));
	}
	public static Delete delete(String raw) {
		var body = parse(raw); fields(body, "dataGeneration", "expectedVersion");
		return new Delete(counter(body, "dataGeneration"), counter(body, "expectedVersion"));
	}
	static BulkDelete bulkDelete(String raw) {
		var body = parse(raw);
		fields(body, "dataGeneration", "routines");
		var targets = new ArrayList<DeleteTarget>();
		var seen = new HashSet<UUID>();
		for (var item : array(body, "routines")) {
			fields(item, "id", "expectedVersion");
			var id = uuid(text(item, "id"));
			if (!seen.add(id)) throw invalid();
			targets.add(new DeleteTarget(id, counter(item, "expectedVersion")));
		}
		if (targets.isEmpty()) throw invalid();
		targets.sort(Comparator.comparing(DeleteTarget::id));
		return new BulkDelete(counter(body, "dataGeneration"), List.copyOf(targets));
	}
	public static UUID uuid(String value) {
		try {
			UUID id = UUID.fromString(value);
			if (!id.toString().equalsIgnoreCase(value)) throw invalid();
			return id;
		} catch (IllegalArgumentException failure) { throw invalid(); }
	}
	static JsonNode parse(String raw) {
		try { return JSON.readTree(raw); }
		catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
	}
	private static void fieldsWithTag(JsonNode node,String... required){if(node==null||!node.isObject())throw invalid();if(node.has("tag")){var names=new ArrayList<>(List.of(required));names.add("tag");fields(node,names.toArray(String[]::new));}else fields(node,required);}
	private static String tag(JsonNode node){var v=node.get("tag");if(v==null||v.isNull())return null;if(!v.isString()||!Set.of("PUSH","PULL","LEGS","FRONT","BACK","FULL","UPPER","LOWER","CARDIO","MIXED").contains(v.asString()))throw invalid();return v.asString();}
	static void fields(JsonNode node, String... required) {
		if (node == null || !node.isObject() || node.size() != required.length) throw invalid();
		var names = Set.of(required);
		for (String field : node.propertyNames()) if (!names.contains(field)) throw invalid();
	}
	static Iterable<JsonNode> array(JsonNode node, String field) {
		var value = node.get(field); if (value == null || !value.isArray()) throw invalid(); return value;
	}
	static String text(JsonNode node, String field) {
		var value = node.get(field); if (value == null || !value.isString()) throw invalid(); return value.asString();
	}
	private static String name(JsonNode node, String field) {
		String value = text(node, field);
		if (value.isBlank() || value.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) throw invalid();
		return value;
	}
	static long counter(JsonNode node, String field) {
		String value = text(node, field);
		if (!value.matches("0|[1-9][0-9]{0,18}")) throw invalid();
		try { return Long.parseLong(value); } catch (NumberFormatException failure) { throw invalid(); }
	}
	private static int count(JsonNode node, String field, int maximum) {
		var value = node.get(field);
		if (!WorkoutInputLimits.positiveInteger(value, maximum)) throw invalid();
		return value.intValue();
	}
	private static BigDecimal weightKg(JsonNode node, String field) {
		String value = text(node, field);
		if (!WorkoutInputLimits.weightKg(value)) throw invalid();
		return new BigDecimal(value).stripTrailingZeros();
	}
	private static BigDecimal decimal(JsonNode node, String field) {
		String value = text(node, field);
		// At most 14 integral and 6 fractional digits. Canonical decimal strings cannot round on persistence.
		if (!WorkoutInputLimits.canonicalDecimal(value)) throw invalid();
		return new BigDecimal(value).stripTrailingZeros();
	}
	private static BigDecimal optionalDecimal(JsonNode node, String field, String low, String high) {
		var value = node.get(field); if (value == null) throw invalid(); if (value.isNull()) return null;
		var result = decimal(node, field);
		if (result.compareTo(new BigDecimal(low)) < 0 || result.compareTo(new BigDecimal(high)) > 0) throw invalid();
		return result;
	}
	private static Mode mode(JsonNode item) {
		try { return Mode.valueOf(text(item, "mode")); } catch (IllegalArgumentException failure) { throw invalid(); }
	}
	private static List<Weight> weights(JsonNode body, CompositionInput source) {
		boolean file = source == CompositionInput.FILE;
		boolean create = source != CompositionInput.UPDATE;
		var result = new ArrayList<Weight>();
		for (var item : array(body, "weightPlacements")) {
			Mode mode = create ? Mode.NEW : mode(item);
			if (file) fields(item, "standardExerciseId", "manufacturerId", "loadType", "setCount", "minReps", "maxReps", "startingWeightKg");
			else if (create) fields(item, "id", "standardExerciseId", "manufacturerId", "loadType", "setCount", "minReps", "maxReps", "initialWeightKg");
			else if (mode == Mode.NEW) fields(item, "mode", "id", "standardExerciseId", "manufacturerId", "loadType", "setCount", "minReps", "maxReps", "initialWeightKg");
			else fields(item, "mode", "id", "manufacturerId", "loadType", "setCount", "minReps", "maxReps");
			int min = count(item, "minReps", WorkoutInputLimits.MAX_REPS), max = count(item, "maxReps", WorkoutInputLimits.MAX_REPS); if (max < min) throw invalid();
			result.add(new Weight(mode, file ? UUID.randomUUID() : uuid(text(item, "id")), mode == Mode.NEW ? uuid(text(item, "standardExerciseId")) : null,
					nullableUuid(item, "manufacturerId"), loadType(item),
					count(item, "setCount", WorkoutInputLimits.MAX_SETS), min, max, mode == Mode.NEW ? weightKg(item, file ? "startingWeightKg" : "initialWeightKg") : null));
		}
		return List.copyOf(result);
	}
	static UUID nullableUuid(JsonNode item, String field) {
		var value = item.get(field); if (value == null) throw invalid();
		return value.isNull() ? null : uuid(text(item, field));
	}
	static String loadType(JsonNode item) {
		var value = item.get("loadType"); if (value == null) throw invalid();
		if (value.isNull()) return null;
		String code = text(item, "loadType");
		if (!Set.of("PLATE", "STACK", "DUMBBELL", "BODYWEIGHT").contains(code)) throw invalid();
		return code;
	}
	private static List<Cardio> cardio(JsonNode body, CompositionInput source) {
		boolean file = source == CompositionInput.FILE;
		boolean create = source != CompositionInput.UPDATE;
		var result = new ArrayList<Cardio>();
		for (var item : array(body, "cardioPlacements")) {
			if (file) fields(item, "plan");
			else if (create) fields(item, "id", "plan");
			else fields(item, "mode", "id", "plan");
			result.add(new Cardio(create ? Mode.NEW : mode(item), file ? UUID.randomUUID() : uuid(text(item, "id")), cardioPlan(item.get("plan"))));
		}
		return List.copyOf(result);
	}
	private static final UUID OUTDOOR_CYCLING = UUID.fromString("ca000000-0000-4000-8000-000000000008");
	private static Plan cardioPlan(JsonNode plan) {
		var keys = new ArrayList<>(List.of("kind", "name", "targetSeconds", "targetDistanceKm", "intensity", "inclinePercent", "resistance"));
		if (plan != null && plan.has("heartRateBpm")) keys.add("heartRateBpm");
        if (plan != null && plan.has("cadence")) keys.add("cadence");
        if (plan != null && plan.has("activityId")) keys.add("activityId");
		if (plan != null && plan.has("standardExerciseId")) {
			if (!plan.has("activityId")) throw invalid();
			keys.add("standardExerciseId");
		}
		fields(plan, keys.toArray(String[]::new));
		String kind = text(plan, "kind"), name = name(plan, "name");
		if (!Set.of("TREADMILL", "BIKE", "OUTDOOR", "STAIRS", "OTHER").contains(kind) || name.length() > 100) throw invalid();
		int seconds = count(plan, "targetSeconds", 86400);
		var distance = optionalDecimal(plan, "targetDistanceKm", "0.001", "500");
		var incline = optionalDecimal(plan, "inclinePercent", "0", "50");
		var resistance = optionalDecimal(plan, "resistance", "1", "100");
		var intensity = plan.get("intensity"); String intensityMode = null; BigDecimal intensityValue = null;
		if (!intensity.isNull()) {
			fields(intensity, "mode", "value"); intensityMode = text(intensity, "mode");
			if (!Set.of("SPEED", "PACE").contains(intensityMode)) throw invalid();
			intensityValue = optionalDecimal(intensity, "value", "0.1", intensityMode.equals("SPEED") ? "100" : "60");
			if (intensityValue == null) throw invalid();
		}
        var cadence = goalRange(plan.get("cadence"), 1, 300);
        UUID activityId = plan.has("activityId") ? uuid(text(plan, "activityId")) : null;
		if ((!Set.of("TREADMILL", "BIKE", "OUTDOOR").contains(kind) && (distance != null || intensityMode != null || cadence != null))
				|| (!kind.equals("TREADMILL") && incline != null) || (resistance != null && (!kind.equals("BIKE") || OUTDOOR_CYCLING.equals(activityId)))) throw invalid();
		return new Plan(kind, name, seconds, distance, intensityMode, intensityValue, incline, resistance, activityId,
                plan.has("standardExerciseId") ? uuid(text(plan, "standardExerciseId")) : null, null, cadence);
	}
    private static RoutineResponses.GoalRange goalRange(JsonNode range, int lower, int upper) {
        if (range == null || range.isNull()) return null;
        fields(range, "min", "max");
        Integer min = range.get("min").isNull() ? null : count(range, "min", upper);
        Integer max = range.get("max").isNull() ? null : count(range, "max", upper);
        if ((min != null && min < lower) || (max != null && max < lower)
                || (min != null && max != null && min > max)) throw invalid();
        return min == null && max == null ? null : new RoutineResponses.GoalRange(min, max);
    }
	private static void composition(List<Weight> weights, List<Cardio> cardio) {
		if (weights.isEmpty() && cardio.isEmpty()) throw invalid();
		var seen = new HashSet<UUID>();
		for (var weight : weights) if (!seen.add(weight.id())) throw invalid();
		for (var item : cardio) if (!seen.add(item.id())) throw invalid();
	}
	static RoutineFailure invalid() { return new RoutineFailure(RoutineFailure.Reason.INVALID_REQUEST); }
}
