package com.overload.overload_server.workoutsession;

import com.overload.overload_server.routine.RoutineRequests;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Logical fixture facts. Account, routine placement and session database IDs are assigned at replay. */
final class BaselineTrainingPlan {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final BigDecimal MAX_WEIGHT = new BigDecimal("1000");
    static final Path SOURCE = Path.of("data/fixtures/baseline");

    record Weight(UUID exercise, UUID manufacturer, String load, int sets, int min, int max,
                  BigDecimal goal, boolean assistance) { }
    record Routine(String name, String tag, List<Weight> weights, List<JsonNode> cardio) { }
    record SetSample(BigDecimal weight, int reps, int seconds, int restSeconds) { }
    record Placement(BigDecimal before, BigDecimal after, List<SetSample> sets) { }
    record Session(int hour, int minute, String routine, List<Placement> weights, int cardioCount) { }
    record Day(LocalDate date, String scheduled, List<Session> sessions) { }
    record Plan(int version, LocalDate today, LocalDate rebasedAt, List<Day> days) { }

    final int version, window, rebase, seed;
    final LocalDate reference;
    final ZoneId zone;
    final String presetName;
    final Map<String, Routine> routines;
    final Map<Integer, String> week;
    final Set<UUID> selectedManufacturers;

    BaselineTrainingPlan(Path directory) throws IOException {
        var config = read(directory, "training-history.json");
        version = config.required("datasetVersion").asInt();
        window = config.required("windowDays").asInt();
        rebase = config.required("rebaseDays").asInt();
        seed = config.required("variationSeed").asInt();
        reference = LocalDate.parse(config.required("referenceDate").asString());
        zone = ZoneId.of(config.required("timeZone").asString());
        require(version == 1 && window == 91 && rebase == 28 && zone.getId().equals("Asia/Seoul"), "Invalid history configuration");

        var catalog = read(Path.of("data/catalog"), "standard-exercises.json");
        var makers = read(Path.of("data/catalog"), "manufacturers.json");
        var settings = read(directory, "settings.json");
        var mapping = read(directory, "exercise-mapping.json");
        require(List.of(catalog, makers, settings, mapping).stream().allMatch(node -> node.path("catalogVersion").asInt() == 6),
                "Expected baseline sources to reference catalog v6");
        var exercises = new HashMap<UUID, JsonNode>();
        catalog.required("exercises").forEach(e -> exercises.put(id(e, "id"), e));
        var manufacturers = new HashSet<UUID>();
        makers.required("manufacturers").forEach(m -> { if (m.path("isActive").asBoolean()) manufacturers.add(id(m, "id")); });
        var file = read(directory, "overload-routines.json");
        require(file.path("format").asString().equals("overload-routines") && file.path("version").asInt() == 1, "Expected routine file v1");
        var byName = new LinkedHashMap<String, Routine>();
        for (var row : file.required("routines")) {
            String name = row.required("name").asString();
            var weights = new ArrayList<Weight>();
            for (var w : row.required("weightPlacements")) {
                var id = id(w, "standardExerciseId");
                var exercise = exercises.get(id);
                var maker = w.required("manufacturerId").isNull() ? null : id(w, "manufacturerId");
                var load = w.required("loadType").asString();
                boolean assistance = exercise != null && exercise.path("loadSemantics").asString().equals("ASSISTANCE");
                int sets = w.required("setCount").asInt(), min = w.required("minReps").asInt(), max = w.required("maxReps").asInt();
                var goal = new BigDecimal(w.required("startingWeightKg").asString());
                require(exercise != null && exercise.path("isActive").asBoolean() && exercise.path("recordMethod").asString().equals("SETS_REPS")
                        && exercise.path("muscleTargetsReviewed").asBoolean() && exercise.path("splitsReviewed").asBoolean()
                        && (maker == null || manufacturers.contains(maker)) && Set.of("PLATE", "STACK", "DUMBBELL", "BODYWEIGHT").contains(load)
                        && (!assistance || load.equals("STACK")) && sets >= 1 && sets <= 100 && min >= 1 && min <= max && max <= 999
                        && goal.signum() >= 0 && goal.compareTo(MAX_WEIGHT) <= 0 && goal.scale() >= 0 && goal.scale() <= 6,
                        "Invalid weight placement in " + name);
                weights.add(new Weight(id, maker, load, sets, min, max, goal, assistance));
            }
            var cardio = new ArrayList<JsonNode>();
            for (var c : row.required("cardioPlacements")) {
                var plan = c.required("plan");
                var fields = RoutineRequests.readCanonicalCardioPlan(plan);
                var exercise = exercises.get(fields.standardExerciseId());
                require(exercise != null && exercise.path("isActive").asBoolean() && exercise.path("name").asString().equals(fields.name())
                        && id(exercise, "cardioActivityId").equals(fields.activityId()), "Invalid cardio catalog reference in " + name);
                cardio.add(plan);
            }
            require(!weights.isEmpty() || !cardio.isEmpty(), "Empty " + name);
            require(byName.putIfAbsent(name, new Routine(name, row.required("tag").asString(), List.copyOf(weights), List.copyOf(cardio))) == null,
                    "Duplicate routine " + name);
        }
        routines = Collections.unmodifiableMap(byName);
        var assignments = new HashMap<Integer, String>();
        var schedule = settings.required("weeklySchedule");
        presetName = schedule.required("presetName").asString();
        require(!presetName.isBlank() && schedule.required("timeZone").asString().equals(zone.getId())
                && !schedule.required("autoEnabled").asBoolean()
                && schedule.required("restDays").size() == 1 && schedule.required("restDays").get(0).asInt() == 7,
                "Expected a manual Asia/Seoul preset with Sunday rest");
        for (var row : schedule.required("assignments")) {
            int day = row.required("dayOfWeek").asInt();
            var name = row.required("routineName").asString();
            require(routines.containsKey(name) && assignments.putIfAbsent(day, name) == null, "Invalid weekly assignment");
        }
        require(assignments.keySet().equals(Set.of(1, 2, 3, 4, 5, 6)) && new HashSet<>(assignments.values()).size() == 6 && routines.size() == 12
                && assignments.values().stream().map(routines::get).mapToInt(r -> r.weights().size()).sum() == 34
                && assignments.values().stream().map(routines::get).flatMap(r -> r.weights().stream()).mapToInt(Weight::sets).sum() == 100,
                "Expected six user and six test routines, 34 user placements and 100 sets");
        week = Map.copyOf(assignments);
        var mappedRoutines = new HashSet<String>();
        for (var row : mapping.required("routines")) {
            String name = row.required("routineName").asString();
            require(week.containsValue(name) && mappedRoutines.add(name), "Unexpected mapped routine " + name);
            var weights = routines.get(name).weights();
            var mapped = row.required("exercises");
            require(mapped.size() == weights.size(), "Incomplete mapping for " + name);
            for (int i = 0; i < weights.size(); i++) {
                var position = mapped.get(i);
                var weight = weights.get(i);
                var manufacturer = position.required("manufacturerId").isNull() ? null : id(position, "manufacturerId");
                require(position.required("order").asInt() == i + 1 && weight.exercise().equals(id(position, "standardExerciseId"))
                        && Objects.equals(weight.manufacturer(), manufacturer) && weight.load().equals(position.required("loadType").asString())
                        && exercises.get(weight.exercise()).path("name").asString().equals(position.required("standardName").asString()),
                        "Mapping differs from routine or catalog for " + name + " slot " + (i + 1));
            }
        }
        require(mappedRoutines.size() == week.size(), "Missing baseline routine mapping");
        var selected = new HashSet<UUID>();
        var picks = settings.required("manufacturers");
        picks.required("selectedIds").forEach(id -> require(selected.add(UUID.fromString(id.asString())), "Duplicate manufacturer"));
        var used = new HashSet<UUID>();
        routines.values().stream().flatMap(r -> r.weights().stream()).map(Weight::manufacturer).filter(Objects::nonNull).forEach(used::add);
        require(!picks.required("useAll").asBoolean() && selected.equals(used), "Manufacturer choices must match the baseline routines");
        selectedManufacturers = Set.copyOf(selected);
    }

    Plan generate(LocalDate today) {
        long offset = ChronoUnit.DAYS.between(reference, today);
        var rebased = reference.plusDays(Math.floorDiv(offset, rebase) * rebase);
        var days = new ArrayDeque<Day>();
        var lastApproval = new HashMap<String, List<BigDecimal>>();
        var extras = routines.keySet().stream().filter(n -> !week.containsValue(n)).toList();
        var extraOrdinals = List.of(3, 7, 15, 25, 33, 47);
        for (int i = 0, ordinal = 0; i < window; i++) {
            LocalDate date = rebased.minusDays(window).plusDays(i);
            String scheduled = week.get(date.getDayOfWeek().getValue());
            var sessions = new ArrayList<Session>();
            if (scheduled != null) {
                if (ordinal != 11 && ordinal != 43) {
                    int completion = ordinal < 72 && ordinal % 21 == 8 ? 1 : ordinal < 72 && ordinal % 11 == 4 ? 2 : 3;
                    sessions.add(sample(scheduled, ordinal, i / 7, 18, completion, 13, lastApproval));
                }
                for (int index = 0; index < extras.size(); index++) {
                    if (ordinal == extraOrdinals.get(index)) sessions.add(sample(extras.get(index), ordinal, 0, 8, 3, index == 1 ? 4 : 1, lastApproval));
                }
                if (ordinal == 27 || ordinal == 55 || ordinal == 71) {
                    int wave = ordinal == 27 ? 1 : ordinal == 55 ? 2 : 3;
                    sessions.add(sample(extras.get(1), ordinal, wave, 8, 3, 4, lastApproval));
                }
                sessions.sort(Comparator.comparingInt(Session::hour));
                ordinal++;
            }
            days.add(new Day(date, scheduled, List.copyOf(sessions)));
        }
        for (int elapsed = 0; elapsed < Math.floorMod(offset, rebase); elapsed++) {
            var old = days.removeFirst();
            var added = rebased.plusDays(elapsed);
            require(added.getDayOfWeek() == old.date().getDayOfWeek(), "Circular weekday mismatch");
            days.addLast(new Day(added, old.scheduled(), old.sessions().stream().map(s -> reweight(s, lastApproval)).toList()));
        }
        return new Plan(version, today, rebased, List.copyOf(days));
    }

    private Session sample(String name, int ordinal, int wave, int hour, int completion, int waves,
                           Map<String, List<BigDecimal>> lastApproval) {
        var routine = routines.get(name);
        var last = lastApproval.computeIfAbsent(name, n -> startingWeights(routine, waves));
        var placements = new ArrayList<Placement>();
        int selected = completion == 3 ? routine.weights().size() : completion == 2 ? Math.max(2, routine.weights().size() * 2 / 3) : 1;
        for (int slot = 0; slot < routine.weights().size(); slot++) {
            var weight = routine.weights().get(slot);
            var previous = last.get(slot);
            var next = slot < selected && completion == 3 ? progress(weight, wave, slot, waves) : previous;
            var samples = new ArrayList<SetSample>();
            var random = new Random(seed + ordinal * 991L + slot * 29L + hour * 11L);
            for (int i = 0; slot < selected && i < weight.sets(); i++) {
                boolean lighter = i >= 1 && random.nextInt(8) == 0 && !weight.load().equals("BODYWEIGHT");
                var current = i == 0 ? previous : next;
                var actual = lighter ? current.add(weight.assistance() ? step(weight) : step(weight).negate()) : current;
                int reps = weight.min() + random.nextInt(weight.max() - weight.min() + 1);
                if (i >= 1 && random.nextInt(6) == 0) reps = Math.max(1, weight.min() - 1);
                samples.add(new SetSample(bound(actual), reps, 24 + random.nextInt(26), 50 + random.nextInt(66)));
            }
            last.set(slot, next);
            placements.add(new Placement(previous, next, List.copyOf(samples)));
        }
        return new Session(hour, (ordinal * 7 + hour) % 22, name, List.copyOf(placements), completion == 3 ? routine.cardio().size() : 0);
    }

    private static List<BigDecimal> startingWeights(Routine routine, int waves) {
        var weights = new ArrayList<BigDecimal>();
        for (int slot = 0; slot < routine.weights().size(); slot++) {
            weights.add(progress(routine.weights().get(slot), 0, slot, waves));
        }
        return weights;
    }

    private static BigDecimal progress(Weight weight, int wave, int slot, int waves) {
        if (waves == 1 || weight.load().equals("BODYWEIGHT") || wave >= waves - 1) return weight.goal();
        double[] remaining = {1, .92, .81, .81, .68, .51, .86, .41, .31, .31, .20, .11};
        double factor = waves == 4 ? new double[]{1, .6, 1.05, 0}[wave]
                : remaining[Math.min(11, Math.max(0, wave + (wave == 0 ? 0 : slot % 3 - 1)))];
        var initialOffset = weight.goal().multiply(BigDecimal.valueOf(.16 + (slot % 5) * .02));
        var amount = initialOffset.multiply(BigDecimal.valueOf(factor));
        var rounded = amount.divide(step(weight), 0, RoundingMode.HALF_UP).multiply(step(weight));
        return bound(weight.goal().add(weight.assistance() ? rounded : rounded.negate()));
    }

    private static BigDecimal step(Weight weight) {
        return weight.load().equals("DUMBBELL") ? BigDecimal.ONE : new BigDecimal("2.5");
    }

    private static Session reweight(Session session, Map<String, List<BigDecimal>> approved) {
        var latest = approved.get(session.routine());
        var weights = new ArrayList<Placement>();
        for (int slot = 0; slot < session.weights().size(); slot++) {
            var past = session.weights().get(slot);
            var current = latest.get(slot);
            var actual = past.sets().stream().map(s -> new SetSample(bound(current.add(s.weight().subtract(past.before()))),
                    s.reps(), s.seconds(), s.restSeconds())).toList();
            weights.add(new Placement(current, current, actual));
        }
        return new Session(session.hour(), session.minute(), session.routine(), List.copyOf(weights), session.cardioCount());
    }

    private static BigDecimal bound(BigDecimal weight) { return weight.max(BigDecimal.ZERO).min(MAX_WEIGHT).stripTrailingZeros(); }
    static String kg(BigDecimal weight) { return weight.stripTrailingZeros().toPlainString(); }
    static UUID fixtureId(String value) { return UUID.nameUUIDFromBytes(("baseline-v1/" + value).getBytes(StandardCharsets.UTF_8)); }
    static JsonNode read(Path directory, String name) throws IOException { return JSON.readTree(directory.resolve(name).toFile()); }
    static UUID id(JsonNode root, String name) { return UUID.fromString(root.required(name).asString()); }
    static void require(boolean value, String reason) { if (!value) throw new IllegalArgumentException(reason); }
}
