package com.overload.overload_server.workoutsettings;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_workout_settings")
public class UserWorkoutSettings {

	public enum Visual { OFF, DIM, FLASH }

	@Embeddable
	public record Rest(
			@Column(name = "reps1_to5_seconds", nullable = false) int reps1To5Seconds,
			@Column(name = "reps6_to10_seconds", nullable = false) int reps6To10Seconds,
			@Column(name = "reps11_to12_seconds", nullable = false) int reps11To12Seconds,
			@Column(name = "reps13_plus_seconds", nullable = false) int reps13PlusSeconds) { }

	@Embeddable
	public record Alerts(
			@Enumerated(EnumType.STRING) @Column(nullable = false) Visual visual,
			@Column(nullable = false) boolean top,
			@Column(nullable = false) boolean bottom,
			@Column(nullable = false) int thresholdSeconds,
			@Column(nullable = false) boolean endSound,
			@Column(nullable = false) boolean middleSound,
			@Column(nullable = false) int middleAtSeconds,
			@Column(nullable = false) int volume) { }

	@Id
	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "data_generation", nullable = false, updatable = false)
	private long dataGeneration;

	@Embedded
	private Rest rest;

	@Embedded
	private Alerts alerts;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private Long version;

	protected UserWorkoutSettings() { }

	public void change(Rest nextRest, Alerts nextAlerts, Instant now) {
		if (rest.equals(nextRest) && alerts.equals(nextAlerts)) return;
		rest = nextRest;
		alerts = nextAlerts;
		updatedAt = now;
	}

	public UUID getUserId() { return userId; }
	public long getDataGeneration() { return dataGeneration; }
	public Rest getRest() { return rest; }
	public Alerts getAlerts() { return alerts; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public Long getVersion() { return version; }
}
