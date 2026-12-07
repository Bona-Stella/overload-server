package com.overload.overload_server.catalog;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

import static com.overload.overload_server.catalog.ExerciseDbV1.JSON;

record CatalogLoadSource(int version, int manufacturerSchemaVersion, String exerciseHash, String manufacturerHash,
                         Map<String, ObjectNode> manufacturers, Map<String, ObjectNode> exercises) {
    static final String EXERCISES = "standard-exercises.json";
    static final String MAKERS = "manufacturers.json";
    private static final Set<String> WEIGHT_CODES = Set.of("RESISTANCE", "ASSISTANCE");
    private static final Set<String> OPTIONAL = Set.of("pplSplit", "frontBackSplit", "reviewedRegionCode", "jointType",
            "instructionsKo", "equipmentDescription", "cardioActivityId");

    static CatalogLoadSource read(Path directory) throws IOException {
        byte[] exerciseBytes = Files.readAllBytes(directory.resolve(EXERCISES));
        byte[] makerBytes = Files.readAllBytes(directory.resolve(MAKERS));
        var exerciseFile = root(exerciseBytes, "overload-standard-exercises", 2, "exercises");
        var makerFile = root(makerBytes, "overload-manufacturers", 0, "manufacturers");
        int makerSchema = version(makerFile, "schemaVersion");
        require(makerSchema >= 1 && makerSchema <= 3, "Unsupported manufacturer schema");
        int version = version(exerciseFile, "catalogVersion");
        require(version(makerFile, "catalogVersion") == version, "Catalog versions differ");
        var manufacturers = new TreeMap<String, ObjectNode>();
        var manufacturerNames = new HashSet<String>();
        for (var value : makerFile.get("manufacturers")) {
            var manufacturerFields = switch (makerSchema) {
                case 1 -> Set.of("id", "name", "isActive");
                case 2 -> Set.of("id", "name", "isActive", "originRegion");
                default -> Set.of("id", "name", "isActive", "originRegion", "englishName");
            };
            fields(value, manufacturerFields, Set.of());
            var row = identity(value);
            if (makerSchema == 1 || value.get("originRegion").isNull()) row.putNull("origin_region");
            else {
                var region = text(value.get("originRegion"));
                require(Set.of("DOMESTIC", "FOREIGN").contains(region), "Invalid manufacturer region");
                row.put("origin_region", region);
            }
            var englishName = optionalText(value, "englishName");
            require(englishName == null || englishName.equals(englishName.strip()), "Invalid manufacturer English name spacing");
            row.put("english_name", englishName);
            require(manufacturerNames.add(ExerciseAlias.normalize(row.get("name").asString())), "Duplicate manufacturer name");
            add(manufacturers, row);
        }
        var exercises = new TreeMap<String, ObjectNode>();
        for (var value : exerciseFile.get("exercises")) add(exercises, exercise(value));
        return new CatalogLoadSource(version, makerSchema, hash(exerciseBytes), hash(makerBytes),
                Collections.unmodifiableMap(manufacturers), Collections.unmodifiableMap(exercises));
    }

    private static JsonNode root(byte[] bytes, String format, int schema, String array) throws IOException {
        var json = JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        fields(json, Set.of("format", "schemaVersion", "catalogVersion", array), Set.of());
        require(format.equals(text(json.get("format"))), "Unexpected catalog format");
        require(schema == 0 || version(json, "schemaVersion") == schema, "Unsupported schemaVersion for " + format);
        require(json.get(array).isArray() && !json.get(array).isEmpty(), "Expected a non-empty " + array + " array");
        return json;
    }

    private static ObjectNode exercise(JsonNode value) {
        fields(value, Set.of("id", "name", "isActive", "exerciseType", "recordMethod", "loadSemantics", "aliases",
                "primaryMuscleIds", "secondaryMuscleIds", "muscleTargetsReviewed", "splitsReviewed"), OPTIONAL);
        var row = identity(value);
        String method = code(value, "recordMethod", StandardExercise.RecordMethod.class, false);
        String meaning = value.get("loadSemantics").isNull() ? null : text(value.get("loadSemantics"));
        require("SETS_REPS".equals(method) ? WEIGHT_CODES.contains(meaning == null ? "" : meaning) : meaning == null,
                "Invalid recordMethod/loadSemantics on " + row.get("id").asString());
        row.put("exercise_type", code(value, "exerciseType", StandardExercise.ExerciseType.class, false));
        row.put("record_method", method).put("load_semantics", meaning);
        row.put("joint_type", code(value, "jointType", StandardExercise.JointType.class, true));
        row.put("ppl_split", code(value, "pplSplit", StandardExercise.PplSplit.class, true));
        row.put("front_back_split", code(value, "frontBackSplit", StandardExercise.FrontBackSplit.class, true));
        row.put("reviewed_region_code", code(value, "reviewedRegionCode", Muscle.Group.class, true));
        row.put("instructions_ko", optionalText(value, "instructionsKo"));
        row.put("equipment_description", optionalText(value, "equipmentDescription"));
        var activity = optionalText(value, "cardioActivityId");
        require(activity == null || "CARDIO".equals(method), "Only CARDIO may reference an activity");
        row.put("cardio_activity_id", activity == null ? null : uuid(activity, false));
        boolean targets = flag(value, "muscleTargetsReviewed"), splits = flag(value, "splitsReviewed");
        row.put("muscle_targets_reviewed", targets).put("splits_reviewed", splits);

        var aliases = new TreeMap<String, String>();
        for (var entry : array(value, "aliases")) {
            var alias = text(entry);
            var key = ExerciseAlias.normalize(alias);
            require(!key.isEmpty() && aliases.putIfAbsent(key, alias) == null, "Duplicate or blank normalized alias");
        }
        var aliasRows = row.putArray("aliases");
        aliases.forEach((key, alias) -> aliasRows.addObject().put("alias", alias).put("normalized_alias", key));

        var muscles = row.putArray("muscles");
        var seen = new HashSet<String>();
        int order = 0;
        for (var entry : array(value, "primaryMuscleIds")) {
            var id = uuid(text(entry), false);
            require(seen.add(id), "Duplicate muscle mapping");
            muscles.addObject().put("muscle_id", id).put("role", "PRIMARY").put("primary_order", ++order);
        }
        var secondary = new TreeSet<String>();
        for (var entry : array(value, "secondaryMuscleIds")) {
            var id = uuid(text(entry), false);
            require(seen.add(id), "Duplicate muscle mapping");
            secondary.add(id);
        }
        secondary.forEach(id -> muscles.addObject().put("muscle_id", id).put("role", "SECONDARY").putNull("primary_order"));

        require(row.get("reviewed_region_code").isNull() || splits, "Reviewed region requires splitsReviewed");
        if ("SETS_REPS".equals(method)) {
            require(!targets || order > 0, "Reviewed weight exercise requires a first PRIMARY");
            require(!(targets && splits) || completeClassification(row), "Reviewed weight exercise requires complete classification");
        }
        return row;
    }

    static boolean completeClassification(ObjectNode row) {
        return !row.get("ppl_split").isNull() && !row.get("front_back_split").isNull() && !row.get("reviewed_region_code").isNull();
    }

    private static ObjectNode identity(JsonNode value) {
        return JSON.createObjectNode().put("id", uuid(text(value.get("id")), true))
                .put("name", text(value.get("name"))).put("is_active", flag(value, "isActive"));
    }

    private static void add(Map<String, ObjectNode> rows, ObjectNode row) {
        var id = row.get("id").asString();
        require(rows.putIfAbsent(id, row) == null, "Duplicate UUID: " + id);
    }

    private static String uuid(String value, boolean newIdentity) {
        var id = UUID.fromString(value);
        require(id.toString().equals(value) && (!newIdentity || id.version() == 4 && id.variant() == 2),
                "Invalid canonical UUID: " + value);
        return value;
    }

    private static boolean flag(JsonNode value, String field) {
        require(value.path(field).isBoolean(), "Expected boolean " + field);
        return value.get(field).asBoolean();
    }

    private static int version(JsonNode value, String field) {
        var node = value.path(field);
        require(node.isInt() && node.asInt() > 0, "Expected positive integer " + field);
        return node.asInt();
    }

    private static String code(JsonNode row, String field, Class<? extends Enum<?>> type, boolean optional) {
        String value = optional ? optionalText(row, field) : text(row.get(field));
        require(value == null || Arrays.stream(type.getEnumConstants()).anyMatch(code -> code.name().equals(value)),
                "Invalid code for " + field);
        return value;
    }

    private static String optionalText(JsonNode row, String field) {
        return row.path(field).isMissingNode() || row.path(field).isNull() ? null : text(row.get(field));
    }

    private static String text(JsonNode value) {
        require(value != null && value.isTextual(), "Expected text");
        String text = value.asString();
        require(!ExerciseAlias.normalize(text).isEmpty() && text.indexOf('\0') < 0
                && text.codePoints().noneMatch(cp -> cp >= 0xD800 && cp <= 0xDFFF), "Invalid Unicode or blank text");
        return text;
    }

    private static Iterable<JsonNode> array(JsonNode value, String field) {
        require(value.path(field).isArray(), "Expected array " + field);
        return value.get(field);
    }

    private static void fields(JsonNode value, Set<String> required, Set<String> optional) {
        require(value != null && value.isObject(), "Expected a JSON object");
        require(value.propertyNames().containsAll(required), "Missing required fields: " + required);
        for (var field : value.propertyNames()) {
            require(required.contains(field) || optional.contains(field), "Unsupported field: " + field);
        }
    }

    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void require(boolean passes, String message) {
        if (!passes) throw new IllegalArgumentException(message);
    }
}
