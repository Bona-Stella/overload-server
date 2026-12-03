package com.overload.overload_server.workoutsession;

import org.junit.jupiter.api.Test;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;
import static org.assertj.core.api.Assertions.*;

class CardioMeasurementsTests {
    private CardioValue value(String distance, String speed, String source, String incline) {
        return new CardioValue(1800000L, 1800000L, false, distance, null, new CardioMeasurement(speed, source, incline));
    }

    @Test void automaticRecordsRequireTheirValidNearestSecond() {
        for (long[] example : new long[][] {{0,0}, {1,0}, {499,0}, {500,1000}, {999,1000}, {1000,1000},
                {1124,1000}, {1499,1000}, {1500,2000}, {2124,2000}, {29600,30000}, {59600,60000},
                {3599500,3600000}, {86399999,86400000}, {86400000,86400000}, {86400001,86400000}}) {
            long timer = example[0], rounded = example[1];
            var input = JSON.createObjectNode().put("activeMs", rounded).put("corrected", false);
            if (rounded == 0 || timer > 86400000) {
                assertThatThrownBy(() -> WorkoutSnapshotRequests.cardioNumbers(input, timer)).isInstanceOf(WorkoutSessionFailure.class);
            } else {
                assertThat(WorkoutSnapshotRequests.cardioNumbers(input, timer).activeMs()).isEqualTo(rounded);
            }
            if (timer % 1000 != 0) {
                input.put("activeMs", timer);
                assertThatThrownBy(() -> WorkoutSnapshotRequests.cardioNumbers(input, timer)).isInstanceOf(WorkoutSessionFailure.class);
            }
        }
    }

    @Test void directTimeAndAutomaticRestoreValidateTheMergedPatch() {
        var original = new CardioValue(499L, 1000L, true, null, null);
        var input = JSON.createObjectNode().put("activeMs", 3000).put("corrected", true);
        assertThat(WorkoutSnapshotRequests.cardioNumbers(input, 1500L).activeMs()).isEqualTo(3000L);
        assertThat(CardioMeasurements.correct(original, input).timerMs()).isEqualTo(499L);
        input.put("activeMs", 3124);
        assertThatThrownBy(() -> WorkoutSnapshotRequests.cardioNumbers(input, 1500L)).isInstanceOf(WorkoutSessionFailure.class);
        assertThatThrownBy(() -> CardioMeasurements.correct(original, input)).isInstanceOf(WorkoutSessionFailure.class);
        assertThatThrownBy(() -> CardioMeasurements.correct(original, JSON.createObjectNode().put("corrected", false)))
                .isInstanceOf(WorkoutSessionFailure.class);
        assertThatThrownBy(() -> WorkoutSnapshotRequests.cardioNumbers(JSON.createObjectNode().put("activeMs", 3000).put("corrected", false), 1500L))
                .isInstanceOf(WorkoutSessionFailure.class);
    }

    @Test void speedAndActivityProduceExactDistanceAndDistinguishZeroFromMissing() {
        assertThat(CardioMeasurements.normalize(value(null, "8", null, null)).distanceKm()).isNull();
        var actual = CardioMeasurements.normalize(value(null, "8", "CALCULATED", null));
        assertThat(actual.distanceKm()).isEqualTo("4");
        assertThat(actual.measurement().distanceSource()).isEqualTo("CALCULATED");
        assertThat(CardioMeasurements.calculated("0", 1800000L)).isEqualTo("0");
        assertThat(CardioMeasurements.calculated("1", 1200000L)).isEqualTo("0.333333");
        assertThat(CardioMeasurements.calculated("0.0018", 1000L)).isEqualTo("0.000001");
        assertThat(CardioMeasurements.normalize(value(null, null, null, "0")).distanceKm()).isNull();
        assertThat(CardioMeasurements.calculated("100", 18000000L)).isEqualTo("500");
        assertThatThrownBy(() -> CardioMeasurements.calculated("100", 18001000L)).isInstanceOf(WorkoutSessionFailure.class);
    }

    @Test void rejectsInvalidSourcesAndLimitsWithoutRoundingInputs() {
        for (var input : new CardioValue[]{
                value("5", "8", "CALCULATED", null), value("4", null, "CALCULATED", null),
                value(null, null, "MANUAL", null), value("4", "8", "TARGET", null),
                value("0", null, null, null), value("500.000001", null, null, null),
                value("2", "100.000001", "MANUAL", null), value(null, null, null, "50.000001")
        }) {
            assertThatThrownBy(() -> CardioMeasurements.normalize(input)).isInstanceOf(WorkoutSessionFailure.class);
        }
        assertThat(CardioMeasurements.normalize(value("0.001", "100", "MANUAL", "50")).distanceKm()).isEqualTo("0.001");
    }

    @Test void correctionPreservesManualDistanceAndRequiresOptInToRecalculate() {
        var time = JSON.readTree("""
                {"activeMs":3600000,"corrected":true,"averageBpm":250}
                """);
        var manual = CardioMeasurements.correct(value("3.8", "8", "MANUAL", "3.512345"), time);
        assertThat(manual.timerMs()).isEqualTo(1800000L);
        assertThat(manual.distanceKm()).isEqualTo("3.8");
        assertThat(manual.measurement()).isEqualTo(new CardioMeasurement("8", "MANUAL", "3.512345"));
        var unknown = CardioMeasurements.correct(value("3.8", "8", null, null), time);
        assertThat(unknown.measurement().distanceSource()).isNull();

        var saved = value("4", "8", "CALCULATED", "3.5");
        assertThat(CardioMeasurements.correct(saved, JSON.createObjectNode().put("averageBpm", 250)).distanceKm()).isEqualTo("4");
        assertThat(CardioMeasurements.correct(saved, time).distanceKm()).isNull();
        var calculated = CardioMeasurements.correct(saved, JSON.readTree("""
                {"activeMs":3600000,"corrected":true,"distanceKm":null,"measurement":{"distanceSource":"CALCULATED"}}
                """));
        assertThat(calculated.distanceKm()).isEqualTo("8");
        var cleared = CardioMeasurements.correct(calculated, JSON.readTree("""
                {"measurement":{"actualSpeedKmh":null},"averageBpm":null}
                """));
        assertThat(cleared.distanceKm()).isNull();
        assertThat(cleared.averageBpm()).isNull();
        assertThat(cleared.measurement()).isEqualTo(new CardioMeasurement(null, null, "3.5"));

        var distanceCleared = CardioMeasurements.correct(manual, JSON.createObjectNode().putNull("distanceKm"));
        assertThat(distanceCleared.distanceKm()).isNull();
        assertThat(distanceCleared.measurement().distanceSource()).isNull();
        var requested = CardioMeasurements.correct(distanceCleared, JSON.readTree("""
                {"distanceKm":null,"measurement":{"distanceSource":"CALCULATED"}}
                """));
        assertThat(requested.distanceKm()).isEqualTo("8");
    }
}
