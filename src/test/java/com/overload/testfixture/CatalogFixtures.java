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

    public static UUID reviewedCardio(JdbcTemplate jdbc, String name, UUID activityId) {
        return reviewedCardio(jdbc, UUID.randomUUID(), name, activityId);
    }
    static UUID reviewedCardio(JdbcTemplate jdbc, UUID id, String name, UUID activityId) {
        jdbc.update("""
                INSERT INTO standard_exercise(id,name,exercise_type,record_method,cardio_activity_id,muscle_targets_reviewed,splits_reviewed)
                VALUES (?,?,'CARDIO','CARDIO',?,true,true)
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
    private static final java.util.List<String> LEGACY_PERSONAL_NAMES = java.util.List.of(
			"벤치프레스", "인클라인 덤벨 프레스", "체스트 프레스", "케이블 플라이",
			"랫풀다운", "시티드 케이블 로우", "바벨 로우", "풀업",
			"스쿼트", "레그 프레스", "레그 익스텐션", "레그 컬", "루마니안 데드리프트",
			"숄더 프레스", "사이드 레터럴 레이즈", "리어 델트 플라이",
			"바벨 컬", "덤벨 컬", "케이블 푸시다운", "오버헤드 트라이셉스 익스텐션");

    public static void personalExercises(JdbcTemplate jdbc, UUID owner) {
        for (String name : LEGACY_PERSONAL_NAMES)
            jdbc.update("INSERT INTO exercise_definitions(id,user_id,data_generation,name) VALUES (?,?,0,?)",UUID.randomUUID(),owner,name);
    }
}
