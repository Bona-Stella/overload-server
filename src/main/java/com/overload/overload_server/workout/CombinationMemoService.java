package com.overload.overload_server.workout;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.overload.overload_server.workout.CombinationMemoRequests.*;
import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.*;

@Service
public class CombinationMemoService {
    private static final String KEY = """
            user_id = ? AND data_generation = ? AND exercise_id = ?
                AND manufacturer_id IS NOT DISTINCT FROM CAST(? AS uuid)
                AND load_type IS NOT DISTINCT FROM CAST(? AS text)
            """;
    private static final String INSERT_IF_ABSENT = """
            INSERT INTO exercise_combination_memos
                (user_id, data_generation, exercise_id, manufacturer_id, load_type, text, version, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (user_id, data_generation, exercise_id, manufacturer_id, load_type) DO NOTHING
            """;
    private static final RowMapper<Memo> MEMO = (row, index) -> {
        var updated = row.getObject("updated_at", OffsetDateTime.class);
        return new Memo(row.getObject("id", UUID.class), row.getString("text"), row.getLong("version"),
                updated == null ? null : updated.toInstant());
    };

    private final WorkoutOwnerRepository owners;
    private final JdbcTemplate jdbc;

    CombinationMemoService(WorkoutOwnerRepository owners, JdbcTemplate jdbc) {
        this.owners = owners;
        this.jdbc = jdbc;
    }

    public record Combination(UUID exerciseId, UUID manufacturerId, String loadType) {}

    public static boolean isRestorableText(String text) {
        return text != null && CombinationMemoRequests.validText(text) && !CombinationMemoRequests.blank(text);
    }

    /** The caller owns the read snapshot and has obtained the combinations from its own routines. */
    @Transactional(transactionManager = "workoutTransactionManager", propagation = Propagation.MANDATORY)
    public Map<Combination, String> confirmedTexts(UUID user, long generation, Set<Combination> combinations) {
        if (combinations.isEmpty()) return Map.of();
        var texts = new HashMap<Combination, String>();
        jdbc.query("""
                SELECT exercise_id, manufacturer_id, load_type, text FROM exercise_combination_memos
                WHERE user_id = ? AND data_generation = ? AND exercise_id = ANY(?) AND text IS NOT NULL
                """, (org.springframework.jdbc.core.RowCallbackHandler) row -> {
            var combination = new Combination(row.getObject(1, UUID.class), row.getObject(2, UUID.class), row.getString(3));
            if (combinations.contains(combination)) texts.put(combination, row.getString(4));
        }, user, generation, combinations.stream().map(Combination::exerciseId).distinct().toArray(UUID[]::new));
        return texts;
    }

    /** The caller holds the account lock and has validated the combination as part of a new routine. */
    @Transactional(transactionManager = "workoutTransactionManager", propagation = Propagation.MANDATORY)
    public boolean restoreIfAbsent(UUID user, long generation, Combination combination, String text, Instant now) {
        return insertIfAbsent(user, generation, combination, text, 1, java.sql.Timestamp.from(now.truncatedTo(ChronoUnit.MILLIS))) == 1;
    }

    private int insertIfAbsent(UUID user, long generation, Combination combination, String text, long version, java.sql.Timestamp updatedAt) {
        return jdbc.update(INSERT_IF_ABSENT, user, generation, combination.exerciseId(), combination.manufacturerId(),
                combination.loadType(), text, version, updatedAt);
    }

    enum Outcome { APPLIED, CONFIRMED, SUPERSEDED }
    record View(UUID userId, String dataGeneration, String text, String version, Instant updatedAt) {}
    record Result(UUID userId, String dataGeneration, String text, String version, Instant updatedAt, Outcome outcome) {}
    private record Memo(UUID id, String text, long version, Instant updatedAt) {}
    private record Writer(long revision, byte[] hash) {}

    @Transactional("workoutTransactionManager")
    public View get(UUID user, Combination combination) {
        long generation = generation(user);
        validateCombination(combination);
        Memo memo = jdbc.query("SELECT id, text, version, updated_at FROM exercise_combination_memos WHERE " + KEY,
                MEMO, key(user, generation, combination)).stream().findFirst().orElse(new Memo(null, null, 0, null));
        return new View(user, Long.toString(generation), memo.text(), Long.toString(memo.version()), memo.updatedAt());
    }

    @Transactional("workoutTransactionManager")
    public Result put(UUID user, Combination combination, Edit edit) {
        long generation = generation(user);
        if (generation != edit.generation()) throw new WorkoutWriteFailure(DATA_GENERATION_MISMATCH);
        validateCombination(combination);
        var key = key(user, generation, combination);
        insertIfAbsent(user, generation, combination, null, 0, null);

        // The memo row serializes even different writers until transaction commit.
        Memo memo = jdbc.queryForObject("SELECT id, text, version, updated_at FROM exercise_combination_memos WHERE " + KEY + " FOR UPDATE",
                MEMO, key);
        Writer writer = jdbc.query("""
                SELECT last_revision, body_hash FROM exercise_combination_memo_writers
                WHERE memo_id = ? AND writer_id = ?
                """, (row, index) -> new Writer(row.getLong(1), row.getBytes(2)), memo.id(), edit.writerId())
                .stream().findFirst().orElse(null);
        if (writer != null && edit.revision() < writer.revision()) {
            return result(user, generation, memo, Outcome.SUPERSEDED);
        }
        byte[] hash = hash(edit.text());
        if (writer != null && edit.revision() == writer.revision()) {
            if (!MessageDigest.isEqual(hash, writer.hash())) throw new WorkoutWriteFailure(MEMO_REVISION_CONFLICT);
            return result(user, generation, memo, Outcome.CONFIRMED);
        }

        jdbc.update("""
                INSERT INTO exercise_combination_memo_writers (memo_id, writer_id, last_revision, body_hash)
                VALUES (?, ?, ?, ?) ON CONFLICT (memo_id, writer_id) DO UPDATE
                SET last_revision = excluded.last_revision, body_hash = excluded.body_hash
                """, memo.id(), edit.writerId(), edit.revision(), hash);
        Memo updated = jdbc.queryForObject("""
                UPDATE exercise_combination_memos
                SET text = ?, version = version + 1, updated_at = date_trunc('milliseconds', clock_timestamp())
                WHERE id = ? RETURNING id, text, version, updated_at
                """, MEMO, edit.text(), memo.id());
        return result(user, generation, updated, Outcome.APPLIED);
    }

    private long generation(UUID user) {
        return owners.findGenerationForWrite(user).orElseThrow(() -> new WorkoutWriteFailure(AUTHENTICATION_REQUIRED));
    }

    private void validateCombination(Combination combination) {
        // Recording kind determines eligibility. Publication and active flags govern new placement selection.
        var methods = jdbc.query("SELECT record_method FROM standard_exercise WHERE id = ? FOR SHARE",
                (row, index) -> row.getString(1), combination.exerciseId());
        if (methods.isEmpty()) throw new WorkoutWriteFailure(MEMO_EXERCISE_NOT_FOUND);
        if (!methods.getFirst().equals("SETS_REPS")) throw invalid();
        if (combination.manufacturerId() != null && jdbc.query("SELECT id FROM manufacturer WHERE id = ? FOR SHARE",
                (row, index) -> row.getObject(1, UUID.class), combination.manufacturerId()).isEmpty()) {
            throw new WorkoutWriteFailure(MEMO_MANUFACTURER_NOT_FOUND);
        }
    }

    private static Object[] key(UUID user, long generation, Combination combination) {
        return new Object[]{user, generation, combination.exerciseId(), combination.manufacturerId(), combination.loadType()};
    }

    private static Result result(UUID user, long generation, Memo memo, Outcome outcome) {
        return new Result(user, Long.toString(generation), memo.text(), Long.toString(memo.version()), memo.updatedAt(), outcome);
    }

    private static byte[] hash(String text) {
        try {
            // Empty strings are already normalized to null, so empty bytes encode a deletion.
            return MessageDigest.getInstance("SHA-256").digest(text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
