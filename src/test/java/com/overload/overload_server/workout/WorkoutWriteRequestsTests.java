package com.overload.overload_server.workout;

import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Alerts;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Rest;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Visual;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkoutWriteRequestsTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Rest REST = new Rest(180, 150, 120, 90);
	private static final Alerts ALERTS = new Alerts(Visual.FLASH, true, false, 10, true, false, 60, 70);

	@Test void appliesOnlySuppliedFieldsAcrossBothGroups() {
		var change = read("""
				{"dataGeneration":"9007199254740993","expectedVersion":"9223372036854775807",
				 "rest":{"reps1To5Seconds":0,"reps6To10Seconds":3600},"alerts":{"visual":"OFF","volume":0}}
				""");
		assertThat(change.dataGeneration()).isEqualTo(9007199254740993L);
		assertThat(change.expectedVersion()).isEqualTo(Long.MAX_VALUE);
		assertThat(change.mergeRest(REST)).isEqualTo(new Rest(0, 3600, 120, 90));
		assertThat(change.mergeAlerts(ALERTS)).isEqualTo(new Alerts(Visual.OFF, true, false, 10, true, false, 60, 0));
	}

	@Test void rejectsNullCoercionAndChangesWithoutAnyFields() {
		for (String fields : new String[] {
				"", ",\"rest\":{}", ",\"rest\":null", ",\"alerts\":{\"endSound\":\"false\"}",
				",\"alerts\":{\"top\":null}", ",\"alerts\":{\"unknown\":true}", ",\"alerts\":{\"volume\":70.0}",
				",\"rest\":{\"reps6To10Seconds\":-1}" }) {
			assertThatThrownBy(() -> read("{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"" + fields + "}"))
					.isInstanceOf(IllegalArgumentException.class);
		}
	}

	private static WorkoutWriteRequests.ChangeSettings read(String json) {
		return WorkoutWriteRequests.ChangeSettings.from(JSON.readTree(json));
	}
}
