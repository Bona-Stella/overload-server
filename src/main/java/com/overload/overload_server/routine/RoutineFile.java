package com.overload.overload_server.routine;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.overload.overload_server.workout.CombinationMemoService;
import com.overload.overload_server.workout.CombinationMemoService.Combination;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.overload.overload_server.routine.RoutineFailure.Reason.ROUTINE_FILE_TOO_LARGE;
import static com.overload.overload_server.routine.RoutineFailure.Reason.UNSUPPORTED_ROUTINE_FILE;
import static com.overload.overload_server.routine.RoutineRequests.*;

record RoutineFile(String format, int version, List<Entry> routines,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Memo> equipmentMemos,
        @JsonInclude(JsonInclude.Include.NON_NULL) String memoProof) {
    static final String FORMAT = "overload-routines";
    static final int VERSION = 1;
    static final int MAX_REQUEST_BYTES = 6_000_000;
    static final int MAX_EXPORT_BYTES = MAX_REQUEST_BYTES - 256;
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY).build();
    private static final Pattern PROOF = Pattern.compile("[A-Za-z0-9_-]{43}");

    record Entry(String name, String tag, List<Weight> weightPlacements, List<Cardio> cardioPlacements) {
        static Entry from(RoutineResponses.Detail detail) {
            var weights = detail.weightPlacements().stream().map(weight -> new Weight(weight.standardExerciseId(),
                    weight.manufacturerId(), weight.loadType(), weight.setCount(), weight.minReps(), weight.maxReps(),
                    weight.approvedWeightKg())).toList();
            var cardio = detail.cardioPlacements().stream().map(item -> new Cardio(item.plan())).toList();
            return new Entry(detail.name(), detail.tag(), weights, cardio);
        }

        static Entry from(Create request) {
            var weights = request.weightPlacements().stream().map(weight -> new Weight(weight.standardExerciseId(),
                    weight.manufacturerId(), weight.loadType(), weight.setCount(), weight.minReps(), weight.maxReps(),
                    RoutineResponses.decimal(weight.initialWeightKg()))).toList();
            var cardio = request.cardioPlacements().stream().map(item -> new Cardio(RoutineResponses.plan(item.plan()))).toList();
            return new Entry(request.name(), request.tag(), weights, cardio);
        }
    }

    record Weight(UUID standardExerciseId, UUID manufacturerId, String loadType, int setCount, int minReps,
            int maxReps, String startingWeightKg) {
        Combination combination() { return new Combination(standardExerciseId, manufacturerId, loadType); }
    }

    record Cardio(RoutineResponses.Plan plan) {}

    record Memo(UUID standardExerciseId, UUID manufacturerId, String loadType, String text) {
        Combination combination() { return new Combination(standardExerciseId, manufacturerId, loadType); }
    }

    record Export(long generation, List<UUID> routineIds, boolean includeEquipmentMemos) {}

    record Import(long generation, UUID requestId, List<Create> creates, RoutineFile file) {}

    enum MemoStatus { NOT_INCLUDED, VERIFIED, SKIPPED_UNVERIFIED }

    record Imported(List<UUID> routineIds, MemoStatus memoStatus, int restoredMemoCount, int preservedMemoCount) {}

    byte[] bytes() {
        return JSON.writeValueAsBytes(this);
    }

    RoutineFile withProof(String proof) {
        return new RoutineFile(format, version, routines, equipmentMemos, proof);
    }

    static Export readExport(HttpServletRequest request) {
        var body = readBody(request);
        var include = body.get("includeEquipmentMemos");
        if (include == null) {
            fields(body, "dataGeneration", "routineIds");
        } else {
            fields(body, "dataGeneration", "routineIds", "includeEquipmentMemos");
            if (!include.isBoolean()) throw invalid();
        }
        var ids = new ArrayList<UUID>();
        var seen = new HashSet<UUID>();
        for (var item : array(body, "routineIds")) {
            if (!item.isString()) throw invalid();
            UUID id = uuid(item.asString());
            if (!seen.add(id)) throw invalid();
            ids.add(id);
        }
        if (ids.isEmpty()) throw invalid();
        return new Export(counter(body, "dataGeneration"), List.copyOf(ids), include != null && include.asBoolean());
    }

    static Import readImport(HttpServletRequest request) {
        var body = readBody(request);
        fields(body, "dataGeneration", "requestId", "file");
        long generation = counter(body, "dataGeneration");
        UUID requestId = uuid(text(body, "requestId"));
        var file = body.get("file");
        var keys = new ArrayList<>(List.of("format", "version", "routines"));
        if (file.has("equipmentMemos")) keys.add("equipmentMemos");
        if (file.has("memoProof")) keys.add("memoProof");
        fields(file, keys.toArray(String[]::new));
        var version = file.get("version");
        if (!version.isIntegralNumber()) throw invalid();
        if (!FORMAT.equals(text(file, "format")) || !version.canConvertToInt() || version.intValue() != VERSION) {
            throw new RoutineFailure(UNSUPPORTED_ROUTINE_FILE);
        }
        var creates = new ArrayList<Create>();
        for (var item : array(file, "routines")) creates.add(fileCreate(item, generation));
        if (creates.isEmpty()) throw invalid();

        var entries = creates.stream().map(Entry::from).toList();
        var memos = file.has("equipmentMemos") ? readMemos(file, entries) : null;
        var proof = file.get("memoProof");
        String proofText = proof != null && proof.isString() && PROOF.matcher(proof.asString()).matches()
                ? proof.asString() : null;
        return new Import(generation, requestId, List.copyOf(creates), new RoutineFile(FORMAT, VERSION, entries, memos, proofText));
    }

    private static List<Memo> readMemos(JsonNode file, List<Entry> entries) {
        var combinations = new HashSet<Combination>();
        entries.forEach(entry -> entry.weightPlacements().forEach(weight -> combinations.add(weight.combination())));
        var seen = new HashSet<Combination>();
        var memos = new ArrayList<Memo>();
        for (var item : array(file, "equipmentMemos")) {
            fields(item, "standardExerciseId", "manufacturerId", "loadType", "text");
            var memo = new Memo(uuid(text(item, "standardExerciseId")), nullableUuid(item, "manufacturerId"),
                    loadType(item), text(item, "text"));
            if (!combinations.contains(memo.combination()) || !seen.add(memo.combination())
                    || !CombinationMemoService.isRestorableText(memo.text())) throw invalid();
            memos.add(memo);
        }
        return List.copyOf(memos);
    }

    private static JsonNode readBody(HttpServletRequest request) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (bytes.length > MAX_REQUEST_BYTES) throw new RoutineFailure(ROUTINE_FILE_TOO_LARGE);
            return JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (IOException | JacksonException failure) {
            throw invalid();
        }
    }
}
