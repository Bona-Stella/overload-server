package com.overload.overload_server.deload;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
class DeloadPolicyRepository {
    record Current(long version, DeloadPolicy policy) { }

    private final JdbcTemplate jdbc;

    DeloadPolicyRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Current current(UUID owner, long generation) {
        return jdbc.query("""
            SELECT version,target_weeks,weight_percent,cardio_time_percent,cardio_speed_percent
              FROM deload_policies WHERE user_id=? AND data_generation=?
            """, (row, index) -> new Current(row.getLong("version"),
                new DeloadPolicy(row.getInt("target_weeks"), new DeloadPolicy.Reduction(
                    row.getInt("weight_percent"), row.getInt("cardio_time_percent"), row.getInt("cardio_speed_percent")))),
            owner, generation).stream().findFirst().orElseGet(() -> new Current(0, DeloadPolicy.DEFAULT));
    }

    // Caller holds the owner lock shared with period creation and the generation reset.
    Current save(UUID owner, long generation, long expectedVersion, DeloadPolicy next) {
        var current = current(owner, generation);
        if (current.version() != expectedVersion)
            throw new DeloadAnalysisFailure(DeloadAnalysisFailure.Reason.DELOAD_POLICY_VERSION_CONFLICT);
        if (current.policy().equals(next)) return current;
        if (current.version() == Long.MAX_VALUE)
            throw new DeloadAnalysisFailure(DeloadAnalysisFailure.Reason.WRITE_CONFLICT);
        long version = current.version() + 1;
        var reduction = next.reduction();
        jdbc.update("""
            INSERT INTO deload_policies(user_id,data_generation,version,target_weeks,weight_percent,cardio_time_percent,cardio_speed_percent)
            VALUES (?,?,?,?,?,?,?)
            ON CONFLICT (user_id,data_generation) DO UPDATE SET version=excluded.version,
                target_weeks=excluded.target_weeks, weight_percent=excluded.weight_percent,
                cardio_time_percent=excluded.cardio_time_percent, cardio_speed_percent=excluded.cardio_speed_percent
            """, owner, generation, version, next.targetWeeks(), reduction.weightPercent(),
            reduction.cardioTimePercent(), reduction.cardioSpeedPercent());
        return new Current(version, next);
    }
}
