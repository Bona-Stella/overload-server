package com.overload.overload_server.catalog;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExerciseSourceRepository extends JpaRepository<ExerciseSource, ExerciseSource.Key> {
    List<ExerciseSource> findAllByStandardExerciseIdOrderBySourceExerciseId(UUID standardExerciseId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<ExerciseSource> findByStandardExerciseIdAndSourceSystemAndSourceExerciseId(
            UUID standardExerciseId, ExerciseSource.System sourceSystem, String sourceExerciseId);

    @Modifying
    @Query(value = """
            INSERT INTO exercise_source(source_system, source_exercise_id, standard_exercise_id, original_name, original_gif_reference)
            VALUES ('EXERCISEDB_V1', :sourceId, :standardId, :name, :gif)
            ON CONFLICT (source_system, source_exercise_id) DO NOTHING
            """, nativeQuery = true)
    int insertV1Link(String sourceId, UUID standardId, String name, String gif);
}
