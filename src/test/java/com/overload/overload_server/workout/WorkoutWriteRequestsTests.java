package com.overload.overload_server.workout;

import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Alerts;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.RestInterval;
import com.overload.overload_server.workoutsettings.UserWorkoutSettings.Visual;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkoutWriteRequestsTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Alerts ALERTS = new Alerts(Visual.FLASH, true, false, 10, true, false, 60, 70);

	@Test void replacesTheWholeRestListAndMergesOnlySuppliedAlertFields() {
		var change = read("""
				{"dataGeneration":"9007199254740993","expectedVersion":"9223372036854775807",
				 "rest":[{"minReps":1,"maxReps":5,"seconds":0},{"minReps":6,"maxReps":null,"seconds":3600}],
				 "alerts":{"visual":"OFF","volume":0}}
				""");
		assertThat(change.dataGeneration()).isEqualTo(9007199254740993L);
		assertThat(change.expectedVersion()).isEqualTo(Long.MAX_VALUE);
		assertThat(change.rest()).containsExactly(new RestInterval(1, 5, 0), new RestInterval(6, null, 3600));
		assertThat(change.mergeAlerts(ALERTS)).isEqualTo(new Alerts(Visual.OFF, true, false, 10, true, false, 60, 0));
	}

	@Test void rejectsNullCoercionAndChangesWithoutAnyFields() {
		for (String fields : new String[] {
				",\"restMode\":null", ",\"restMode\":\"uniform\"", ",\"restMode\":1", ",\"uniformRestSeconds\":null",
				",\"uniformRestSeconds\":-1", ",\"uniformRestSeconds\":3601", ",\"uniformRestSeconds\":30.5",
				"", ",\"rest\":{}", ",\"rest\":null", ",\"alerts\":{\"endSound\":\"false\"}",
				",\"alerts\":{\"top\":null}", ",\"alerts\":{\"unknown\":true}", ",\"alerts\":{\"volume\":70.0}",
				",\"rest\":[{\"minReps\":1,\"maxReps\":null,\"seconds\":-1}]" }) {
			assertThatThrownBy(() -> read("{\"dataGeneration\":\"0\",\"expectedVersion\":\"0\"" + fields + "}"))
					.isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Test void acceptsTheLargestRepresentableStartAndRejectsAnOverflowingSuccessor() {
		var change = read("""
				{"dataGeneration":"0","expectedVersion":"0","rest":[
				 {"minReps":1,"maxReps":2147483646,"seconds":30},
				 {"minReps":2147483647,"maxReps":null,"seconds":90}]}
				""");
		assertThat(change.rest()).isEqualTo(List.of(
				new RestInterval(1, Integer.MAX_VALUE - 1, 30), new RestInterval(Integer.MAX_VALUE, null, 90)));
		assertThatThrownBy(() -> read("""
				{"dataGeneration":"0","expectedVersion":"0","rest":[
				 {"minReps":1,"maxReps":2147483647,"seconds":30},
				 {"minReps":2147483648,"maxReps":null,"seconds":90}]}
				""")).isInstanceOf(IllegalArgumentException.class);
	}

	private static WorkoutWriteRequests.ChangeSettings read(String json) {
		return WorkoutWriteRequests.ChangeSettings.from(JSON.readTree(json));
	}
}
