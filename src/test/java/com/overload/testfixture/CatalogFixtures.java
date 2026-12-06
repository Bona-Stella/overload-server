package com.overload.testfixture;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;

/** Explicit isolated fixtures; account provisioning never seeds either catalog or personal definitions. */
public final class CatalogFixtures {
    private CatalogFixtures() { }
    public static UUID exercise(JdbcTemplate jdbc) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO standard_exercise(id,name) VALUES (?,'test standard')",id);
        return id;
    }
    public static UUID reviewedExercise(JdbcTemplate jdbc) {
        UUID id = reviewedExercise(jdbc, UUID.randomUUID(), "test standard");
        jdbc.update("UPDATE standard_exercise SET reviewed_region_code='CHEST', ppl_split='PUSH', front_back_split='FRONT' WHERE id=?", id);
        jdbc.update("INSERT INTO exercise_muscle VALUES (?,'d3200000-0000-4000-8000-000000000001','PRIMARY',1)", id);
        return id;
    }
    static UUID reviewedExercise(JdbcTemplate jdbc, UUID id, String name) {
        jdbc.update("""
                INSERT INTO standard_exercise(id,name,muscle_targets_reviewed,splits_reviewed) VALUES (?,?,true,true)
                ON CONFLICT (id) DO NOTHING
                """, id, name);
        return id;
    }

    public static final UUID TREADMILL = UUID.fromString("ca000000-0000-4000-8000-000000000001");
    public static final UUID OUTDOOR = UUID.fromString("ca000000-0000-4000-8000-000000000002");
    public static final UUID STAIRS = UUID.fromString("ca000000-0000-4000-8000-000000000009");

    public static UUID reviewedCardio(JdbcTemplate jdbc, String name, UUID activityId) {
        return reviewedCardio(jdbc, UUID.randomUUID(), name, activityId);
    }
    static UUID reviewedCardio(JdbcTemplate jdbc, UUID id, String name, UUID activityId) {
        jdbc.update("""
                INSERT INTO standard_exercise(id,name,exercise_type,record_method,load_semantics,cardio_activity_id,muscle_targets_reviewed,splits_reviewed)
                VALUES (?,?,'CARDIO','CARDIO',NULL,?,true,true)
                ON CONFLICT (id) DO NOTHING
                """, id, name, activityId);
        return id;
    }

    public static UUID manufacturer(JdbcTemplate jdbc) {
        return manufacturer(jdbc, UUID.randomUUID(), "test manufacturer");
    }
    static UUID manufacturer(JdbcTemplate jdbc, UUID id, String name) {
        jdbc.update("INSERT INTO manufacturer(id,name) VALUES (?,?) ON CONFLICT (id) DO NOTHING", id, name);
        return id;
    }
}
