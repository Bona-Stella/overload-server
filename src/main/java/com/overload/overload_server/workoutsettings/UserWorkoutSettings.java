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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "user_workout_settings")
public class UserWorkoutSettings {

	public enum Visual { OFF, DIM, FLASH }

	/** Which stored rest time the timer uses. The other one is kept. */
	public enum RestMode { UNIFORM, INTERVALS }

	public record RestInterval(int minReps, Integer maxReps, int seconds) { }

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

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "rest_intervals", nullable = false, columnDefinition = "jsonb")
	private List<RestInterval> rest;

	@Enumerated(EnumType.STRING)
	@Column(name = "rest_mode", nullable = false)
	private RestMode restMode;

	@Column(name = "uniform_rest_seconds", nullable = false)
	private int uniformRestSeconds;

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

	public void change(List<RestInterval> nextRest, RestMode nextMode, int nextUniformSeconds, Alerts nextAlerts, Instant now) {
		if (rest.equals(nextRest) && restMode == nextMode && uniformRestSeconds == nextUniformSeconds
				&& alerts.equals(nextAlerts)) return;
		rest = nextRest;
		restMode = nextMode;
		uniformRestSeconds = nextUniformSeconds;
		alerts = nextAlerts;
		updatedAt = now;
	}

	public UUID getUserId() { return userId; }
	public long getDataGeneration() { return dataGeneration; }
	public List<RestInterval> getRest() { return List.copyOf(rest); }
	public RestMode getRestMode() { return restMode; }
	public int getUniformRestSeconds() { return uniformRestSeconds; }
	public Alerts getAlerts() { return alerts; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public Long getVersion() { return version; }
}
