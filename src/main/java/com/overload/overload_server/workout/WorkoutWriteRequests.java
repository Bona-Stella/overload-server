package com.overload.overload_server.workout;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Alerts;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.RestInterval;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.RestMode;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Visual;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class WorkoutWriteRequests {

	private WorkoutWriteRequests() { }

	public record ChangeSettings(long dataGeneration, long expectedVersion, List<RestInterval> rest,
			RestMode restMode, Integer uniformRestSeconds, JsonNode alerts) {
		@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
		public static ChangeSettings from(JsonNode body) {
			fields(body, Set.of("dataGeneration", "expectedVersion", "rest", "restMode", "uniformRestSeconds", "alerts"));
			var rest = body.get("rest");
			var mode = body.get("restMode");
			boolean uniform = body.has("uniformRestSeconds");
			var alerts = body.get("alerts");
			if (alerts != null) {
				fields(alerts, Set.of("visual", "top", "bottom", "thresholdSeconds",
						"endSound", "middleSound", "middleAtSeconds", "volume"));
			}
			if (mode != null && !mode.isString()) throw invalid();
			if (rest == null && mode == null && !uniform && (alerts == null || alerts.isEmpty())) throw invalid();

			var request = new ChangeSettings(counter(body, "dataGeneration"), counter(body, "expectedVersion"),
					rest == null ? null : restIntervals(rest), mode == null ? null : RestMode.valueOf(mode.asString()),
					uniform ? restDuration(body, "uniformRestSeconds") : null, alerts);
			// Validate supplied values before taking any database locks.
			request.mergeAlerts(new Alerts(Visual.OFF, false, false, 5, false, false, 30, 0));
			return request;
		}

		Alerts mergeAlerts(Alerts current) {
			var mode = alerts == null ? null : alerts.get("visual");
			if (mode != null && !mode.isString()) throw invalid();
			int threshold = integer(alerts, "thresholdSeconds", current.thresholdSeconds(), 10);
			int middleAt = integer(alerts, "middleAtSeconds", current.middleAtSeconds(), 60);
			if (!Set.of(3, 5, 10).contains(threshold) || !Set.of(20, 30, 60).contains(middleAt)) throw invalid();
			return new Alerts(mode == null ? current.visual() : Visual.valueOf(mode.asString()),
					bool(alerts, "top", current.top()), bool(alerts, "bottom", current.bottom()), threshold,
					bool(alerts, "endSound", current.endSound()), bool(alerts, "middleSound", current.middleSound()),
					middleAt, integer(alerts, "volume", current.volume(), 100));
		}
	}

	private static List<RestInterval> restIntervals(JsonNode rest) {
		if (!rest.isArray() || rest.isEmpty()) throw invalid();
		var intervals = new ArrayList<RestInterval>(rest.size());
		long nextMin = 1;
		for (int index = 0; index < rest.size(); index++) {
			var interval = rest.get(index);
			fields(interval, Set.of("minReps", "maxReps", "seconds"));
			int min = integer(interval, "minReps", 0, Integer.MAX_VALUE);
			int seconds = restDuration(interval, "seconds");
			var end = interval.get("maxReps");
			if (min != nextMin || end == null || end.isNull() != (index == rest.size() - 1)) {
				throw invalid();
			}
			Integer max = end.isNull() ? null : integer(interval, "maxReps", 0, Integer.MAX_VALUE);
			if (max != null) {
				if (max < min) throw invalid();
				nextMin = (long) max + 1;
			}
			intervals.add(new RestInterval(min, max, seconds));
		}
		return List.copyOf(intervals);
	}

	private static int restDuration(JsonNode body, String name) {
		int seconds = integer(body, name, -1, WorkoutInputLimits.MAX_REST_SECONDS);
		if (seconds < 0) throw invalid();
		return seconds;
	}

	private static void fields(JsonNode body, Set<String> names) {
		if (body == null || !body.isObject() || !names.containsAll(body.propertyNames())) throw invalid();
	}

	private static long counter(JsonNode body, String field) {
		var value = body.get(field);
		if (value == null || !value.isString() || !value.asString().matches("0|[1-9][0-9]{0,18}")) throw invalid();
		return Long.parseLong(value.asString());
	}

	private static int integer(JsonNode body, String field, int current, int maximum) {
		var value = body == null ? null : body.get(field);
		if (value == null) return current;
		if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0 || value.intValue() > maximum) {
			throw invalid();
		}
		return value.intValue();
	}

	private static boolean bool(JsonNode body, String field, boolean current) {
		var value = body == null ? null : body.get(field);
		if (value == null) return current;
		if (!value.isBoolean()) throw invalid();
		return value.asBoolean();
	}

	private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid workout write request"); }
}
