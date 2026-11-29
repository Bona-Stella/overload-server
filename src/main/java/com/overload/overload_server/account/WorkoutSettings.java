package com.overload.overload_server.account;

import com.overload.overload_server.workout.WorkoutInputLimits;

public record WorkoutSettings(int restLowSeconds, int restMediumSeconds, int restHighSeconds) {

	public WorkoutSettings {
		if (!validRest(restLowSeconds) || !validRest(restMediumSeconds) || !validRest(restHighSeconds)) {
			throw new IllegalArgumentException("Rest durations must be between 1 and " + WorkoutInputLimits.MAX_REST_SECONDS + " seconds");
		}
	}

	private static boolean validRest(int seconds) {
		return seconds >= 1 && seconds <= WorkoutInputLimits.MAX_REST_SECONDS;
	}

	public int restSecondsFor(int maximumReps) {
		if (maximumReps <= 0) {
			throw new IllegalArgumentException("Maximum repetitions must be positive");
		}
		return maximumReps <= 10 ? restLowSeconds : maximumReps <= 12 ? restMediumSeconds : restHighSeconds;
	}

}
