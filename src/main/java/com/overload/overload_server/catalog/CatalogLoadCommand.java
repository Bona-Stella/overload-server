package com.overload.overload_server.catalog;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.*;

import static com.overload.overload_server.catalog.CatalogLoadSource.require;
import static com.overload.overload_server.catalog.ExerciseDbV1.JSON;

public final class CatalogLoadCommand {
    private CatalogLoadCommand() { }

    enum Mode { validate, plan, apply }
    enum Action { NEW, IDENTICAL, UPDATE, REVIEW, CONFLICT }
    record Revision(String head, boolean sourceDirty) { }
    record Change(String table, String id, String name, Action action, List<String> fields, String reason) { }
    record Plan(CatalogLoadStore.Target target, int catalogVersion, String exerciseSha256, String manufacturerSha256,
                Revision revision, Map<Action, Long> counts, List<Change> changes, String confirmation,
                int published, int selectable, int informationOnly, int held) { }

    @FunctionalInterface
    interface SourceRevision { Revision read(Path directory) throws Exception; }

    private record Connection(String url, DriverManagerDataSource source, Path journal) { }
    private record Request(Mode mode, Path directory, Path previous, Path envFile, String expected) { }

    public static void main(String[] args) {
        try {
            var result = run(args);
            System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
            require(!result.path("counts").has("CONFLICT"), "Plan has blocking conflicts");
        } catch (Exception ex) {
            // A driver error may carry a connection string or a bound SQL parameter. Keep errors free of credentials.
            var failure = ex instanceof IllegalArgumentException ? ex.getMessage() : ex.getClass().getSimpleName();
            for (var cause = ex; cause != null; cause = cause.getCause() instanceof Exception next ? next : null) {
                if (cause instanceof java.sql.SQLException sql) {
                    failure = "PostgreSQL returned SQLSTATE " + sql.getSQLState();
                    break;
                }
            }
            System.err.println("Catalog load failed: " + failure);
            System.exit(1);
        }
    }

    private static Request parse(String[] args) {
        require(args.length > 0, "Use validate, plan or apply");
        var mode = Mode.valueOf(args[0]);
        var options = new HashMap<String, String>();
        for (int i = 1; i < args.length; i++) {
            int split = args[i].indexOf('=');
            require(split > 0 && split < args[i].length() - 1, "Expected --key=value");
            var key = args[i].substring(0, split);
            require(Set.of("--source", "--prior", "--env-file", "--expect").contains(key)
                    && options.putIfAbsent(key, args[i].substring(split + 1)) == null, "Invalid or duplicate option");
        }
        require(mode != Mode.apply || options.getOrDefault("--expect", "").matches("[0-9a-f]{64}"),
                "Apply requires --expect from a successful plan");
        require(mode == Mode.apply || !options.containsKey("--expect"), "--expect is only for apply");
        require(mode == Mode.validate || options.containsKey("--env-file"), "Choose the dedicated --env-file explicitly");
        require(mode != Mode.validate || !options.containsKey("--prior"), "--prior is only for plan or apply");
        return new Request(mode, Path.of(options.getOrDefault("--source", "data/catalog")),
                optionalPath(options.get("--prior")), optionalPath(options.get("--env-file")), options.get("--expect"));
    }

    static JsonNode run(String... args) throws Exception {
        return run(CatalogLoadCommand::revision, args);
    }

    static JsonNode run(SourceRevision resolveRevision, String... args) throws Exception {
        var request = parse(args);
        var source = CatalogLoadSource.read(request.directory());
        var revision = resolveRevision.read(request.directory());
        var summary = sourceEvidence(source, revision);
        if (request.envFile() == null) {
            summary.put("result", "SOURCE_VALID").put("databaseReferencesChecked", false);
            return summary;
        }

        var connection = connection(request.envFile());
        Flyway.configure().dataSource(connection.source()).cleanDisabled(true).load().validate();
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(connection.source()));
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transactions.setReadOnly(request.mode() != Mode.apply);
        var store = new CatalogLoadStore(new JdbcTemplate(connection.source()));
        if (request.mode() == Mode.validate) {
            return transactions.execute(tx -> {
                var target = store.target(connection.url());
                var expected = CatalogLoadStore.eligibility(source, store.references());
                summary.set("target", JSON.valueToTree(target));
                return summary.put("result", "VALID").put("databaseReferencesChecked", true)
                        .put("published", expected.published().size()).put("selectable", expected.selectable().size());
            });
        }

        var previous = request.previous() == null ? null : CatalogLoadSource.read(request.previous());
        if (request.mode() == Mode.plan) {
            return JSON.valueToTree(transactions.execute(tx -> makePlan(source, previous, revision, store, connection)));
        }
        return apply(request, source, previous, revision, connection, transactions, store);
    }

    private static ObjectNode apply(Request request, CatalogLoadSource source, CatalogLoadSource previous, Revision revision,
                              Connection connection, TransactionTemplate transactions, CatalogLoadStore store) throws IOException {
        var journal = connection.journal();
        var lockFile = journal.resolveSibling(journal.getFileName() + ".lock");
        try (var lockChannel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = lockChannel.lock();
             var channel = FileChannel.open(journal, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            var evidence = sourceEvidence(source, revision).put("at", Instant.now().toString());
            Plan plan;
            try {
                plan = transactions.execute(tx -> {
                    store.guardWrites();
                    var checked = makePlan(source, previous, revision, store, connection);
                    evidence.set("target", JSON.valueToTree(checked.target()));
                    require(!checked.counts().containsKey(Action.CONFLICT), "Plan has blocking conflicts");
                    require(request.expected().equals(checked.confirmation()), "Plan is stale or targets another database or source");
                    store.write(writes(source.manufacturers(), checked, "manufacturer"),
                            writes(source.exercises(), checked, "standard_exercise"));
                    var stored = store.state();
                    require(matches(source.manufacturers(), stored.manufacturers())
                            && matches(source.exercises(), stored.exercises()), "Stored rows differ from the canonical source");
                    var eligibility = CatalogLoadStore.eligibility(source, store.references());
                    require(eligibility.equals(store.storedEligibility(source.exercises().keySet())),
                            "Stored publication or selection differs from the plan");
                    return checked;
                });
            } catch (RuntimeException failed) {
                evidence.put("result", "FAILED");
                append(channel, evidence);
                throw failed;
            }
            var changed = plan.counts().getOrDefault(Action.NEW, 0L) + plan.counts().getOrDefault(Action.UPDATE, 0L);
            evidence.put("result", changed == 0 ? "NO_CHANGE" : "APPLIED").put("changed", changed)
                    .put("published", plan.published()).put("selectable", plan.selectable());
            try {
                append(channel, evidence);
            } catch (IOException failed) {
                throw new IllegalArgumentException("Database commit succeeded, but the local receipt could not be written", failed);
            }
            return evidence;
        }
    }

    private static Plan makePlan(CatalogLoadSource source, CatalogLoadSource previous, Revision revision,
                                 CatalogLoadStore store, Connection connection) {
        var target = store.target(connection.url());
        var state = store.state();
        var refs = store.references();
        var eligibility = CatalogLoadStore.eligibility(source, refs);
        var last = lastReceipt(connection.journal(), target.identity());
        var changes = new ArrayList<Change>();
        if (last == null) {
            if (!state.empty()) changes.add(globalConflict("Non-empty catalog has no successful receipt for this database"));
        } else {
            int applied = last.path("catalogVersion").asInt();
            if (source.version() < applied) changes.add(globalConflict("Catalog versions cannot decrease"));
            else if (source.version() == applied) {
                if (!matchingHashes(source, last)) changes.add(globalConflict("Same catalog version has different source hashes"));
                if (!matches(source.manufacturers(), state.manufacturers()) || !matches(source.exercises(), state.exercises())) {
                    changes.add(globalConflict("Same-version managed rows differ from the source"));
                }
            } else if (previous == null || previous.version() != applied || !matchingHashes(previous, last)) {
                changes.add(globalConflict("A new version requires --prior with the last applied source hashes"));
            } else if (!matches(previous.manufacturers(), state.manufacturers())
                    || !matches(previous.exercises(), state.exercises())) {
                changes.add(globalConflict("Stored managed rows drift from the last applied source"));
            }
        }
        compare("manufacturer", source.manufacturers(), state.manufacturers(), previous == null ? Set.of() : previous.manufacturers().keySet(), changes);
        compare("standard_exercise", source.exercises(), state.exercises(), previous == null ? Set.of() : previous.exercises().keySet(), changes);
        var counts = new EnumMap<Action, Long>(Action.class);
        changes.forEach(change -> counts.merge(change.action(), 1L, Long::sum));
        String confirmation = CatalogLoadSource.hash(JSON.writeValueAsBytes(List.of(target, sourceEvidence(source, revision), state,
                refs, last == null ? JSON.createObjectNode() : last, changes)));
        return new Plan(target, source.version(), source.exerciseHash(), source.manufacturerHash(), revision, counts,
                changes.stream().filter(c -> c.action() != Action.IDENTICAL).toList(), confirmation,
                eligibility.published().size(), eligibility.selectable().size(),
                eligibility.published().size() - eligibility.selectable().size(), source.exercises().size() - eligibility.published().size());
    }

    private static void compare(String table, Map<String, ObjectNode> desired, Map<String, ObjectNode> stored,
                                Set<String> priorIds, List<Change> changes) {
        desired.forEach((id, row) -> {
            var old = stored.get(id);
            var fields = old == null ? List.<String>of() : row.propertyNames().stream()
                    .filter(field -> !Objects.equals(row.get(field), old.get(field))).sorted().toList();
            var action = old == null ? Action.NEW : fields.isEmpty() ? Action.IDENTICAL
                    : fields.contains("load_semantics") || !priorIds.contains(id) ? Action.CONFLICT : Action.UPDATE;
            changes.add(new Change(table, id, row.path("name").asString(), action, fields,
                    action == Action.CONFLICT ? "Immutable load meaning or unowned UUID differs" : null));
        });
        stored.forEach((id, row) -> {
            if (!desired.containsKey(id)) changes.add(new Change(table, id, row.path("name").asString(), Action.REVIEW,
                    List.of(), "Absent from new source; leave the row in place"));
        });
    }

    private static Change globalConflict(String reason) {
        return new Change("catalog", null, null, Action.CONFLICT, List.of(), reason);
    }

    private static List<ObjectNode> writes(Map<String, ObjectNode> data, Plan plan, String table) {
        return plan.changes().stream().filter(c -> table.equals(c.table()) && (c.action() == Action.NEW || c.action() == Action.UPDATE))
                .map(c -> data.get(c.id())).toList();
    }

    private static boolean matches(Map<String, ObjectNode> expected, Map<String, ObjectNode> stored) {
        return expected.entrySet().stream().allMatch(entry -> entry.getValue().equals(stored.get(entry.getKey())));
    }

    private static boolean matchingHashes(CatalogLoadSource source, JsonNode receipt) {
        return source.exerciseHash().equals(receipt.path("exerciseSha256").asString())
                && source.manufacturerHash().equals(receipt.path("manufacturerSha256").asString());
    }

    private static JsonNode lastReceipt(Path path, String identity) {
        if (!Files.isRegularFile(path)) return null;
        try {
            JsonNode last = null;
            for (var line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                var row = JSON.readTree(line);
                if (identity.equals(row.path("target").path("identity").asString())
                        && Set.of("APPLIED", "NO_CHANGE").contains(row.path("result").asString())) last = row;
            }
            return last;
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read catalog receipts", e);
        }
    }

    private static void append(FileChannel channel, ObjectNode evidence) throws IOException {
        var bytes = ByteBuffer.wrap((JSON.writeValueAsString(evidence) + "\n").getBytes(StandardCharsets.UTF_8));
        while (bytes.hasRemaining()) channel.write(bytes);
        channel.force(true);
    }

    private static ObjectNode sourceEvidence(CatalogLoadSource source, Revision revision) {
        var evidence = JSON.createObjectNode().put("exerciseSchemaVersion", 2).put("manufacturerSchemaVersion", source.manufacturerSchemaVersion())
                .put("catalogVersion", source.version()).put("exerciseSha256", source.exerciseHash())
                .put("manufacturerSha256", source.manufacturerHash()).put("exercises", source.exercises().size())
                .put("manufacturers", source.manufacturers().size());
        evidence.set("revision", JSON.valueToTree(revision));
        return evidence;
    }

    private static Connection connection(Path envFile) throws IOException {
        var config = new Properties();
        try (var reader = Files.newBufferedReader(envFile, StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        require("overload_catalog_dev".equals(config.getProperty("POSTGRES_DB")), "Use the dedicated overload_catalog_dev DB");
        var port = config.getProperty("POSTGRES_PORT", "");
        require(port.matches("[1-9][0-9]{0,4}") && Integer.parseInt(port) <= 65535 && !Set.of("5432", "5433").contains(port),
                "Set a dedicated local PostgreSQL port");
        var user = config.getProperty("POSTGRES_USER");
        var password = config.getProperty("POSTGRES_PASSWORD");
        require(user != null && !user.isBlank() && password != null && !password.isBlank(), "Missing local DB credentials");
        var url = "jdbc:postgresql://127.0.0.1:" + port + "/overload_catalog_dev";
        var dataSource = new DriverManagerDataSource(url, user, password);
        return new Connection(url, dataSource, envFile.resolveSibling(envFile.getFileName() + ".receipts.jsonl"));
    }

    private static Revision revision(Path source) throws Exception {
        var root = Path.of(git("rev-parse", "--show-toplevel").strip()).toAbsolutePath().normalize();
        var absolute = source.toAbsolutePath().normalize();
        boolean dirty = !absolute.startsWith(root) || !git("status", "--porcelain", "--", absolute.toString()).isBlank();
        return new Revision(git("rev-parse", "HEAD").strip(), dirty);
    }

    private static String git(String... args) throws Exception {
        var command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        require(process.waitFor() == 0, "Run the loader from the Backend Git checkout");
        return output;
    }

    private static Path optionalPath(String arg) {
        return arg == null ? null : Path.of(arg);
    }
}
