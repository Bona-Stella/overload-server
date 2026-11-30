package com.overload.overload_server.workoutsettings;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Transactional(transactionManager = "workoutTransactionManager", readOnly = true)
public interface UserWorkoutSettingsRepository extends Repository<UserWorkoutSettings, UUID> {

	Optional<UserWorkoutSettings> findByUserIdAndDataGeneration(UUID userId, long dataGeneration);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select settings from UserWorkoutSettings settings where settings.userId = :userId and settings.dataGeneration = :generation")
	@Transactional(transactionManager = "workoutTransactionManager")
	Optional<UserWorkoutSettings> lockByOwner(@Param("userId") UUID userId, @Param("generation") long generation);

	@Transactional(transactionManager = "workoutTransactionManager")
	void flush();
}
