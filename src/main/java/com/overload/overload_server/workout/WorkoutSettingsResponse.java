package com.overload.overload_server.workout;

import com.overload.overload_server.workoutsettings.UserWorkoutSettings;

import java.util.UUID;

public record WorkoutSettingsResponse(UUID userId, String dataGeneration, String version,
		UserWorkoutSettings.Rest rest, UserWorkoutSettings.Alerts alerts) {

	static WorkoutSettingsResponse from(UserWorkoutSettings settings) {
		return new WorkoutSettingsResponse(settings.getUserId(), Long.toString(settings.getDataGeneration()),
				Long.toString(settings.getVersion()), settings.getRest(), settings.getAlerts());
	}
}
