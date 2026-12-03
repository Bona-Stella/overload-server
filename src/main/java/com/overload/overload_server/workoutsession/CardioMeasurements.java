package com.overload.overload_server.workoutsession;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

import static com.overload.overload_server.workoutsession.WorkoutSnapshotData.*;
import static com.overload.overload_server.workoutsession.WorkoutSnapshotRequests.*;

final class CardioMeasurements {
    private static final BigDecimal MAX_DISTANCE = BigDecimal.valueOf(500);

    static CardioValue normalize(CardioValue value) {
        long active = value.activeMs(), timer = value.timerMs();
        if (active % 1000 != 0 || (!value.corrected()
                && (timer > 86_400_000 || active != (timer + 500) / 1000 * 1000))) throw invalid();
        var measurement = value.measurement();
        String speed = measurement == null ? null : measurement.actualSpeedKmh();
        String incline = measurement == null ? null : measurement.actualInclinePercent();
        String source = measurement == null ? null : measurement.distanceSource();
        String distance = value.distanceKm();
        requireRange(speed, "0", "100");
        requireRange(incline, "0", "50");
        if (source != null && !Set.of("MANUAL", "CALCULATED").contains(source)) throw invalid();

        if ("CALCULATED".equals(source)) {
            if (speed == null) throw invalid();
            String computed = calculated(speed, value.activeMs());
            if (distance != null && !computed.equals(distance)) throw invalid();
            distance = computed;
        } else {
            if ("MANUAL".equals(source) && distance == null) throw invalid();
            requireRange(distance, "0.001", "500");
        }

        var actual = measurement == null && source == null ? null : new CardioMeasurement(speed, source, incline);
        return new CardioValue(value.timerMs(), value.activeMs(), value.corrected(), distance, value.averageBpm(), actual);
    }

    static String calculated(String speed, long activeMs) {
        var distance = new BigDecimal(speed).multiply(BigDecimal.valueOf(activeMs))
                .divide(BigDecimal.valueOf(3600000), 6, RoundingMode.HALF_UP);
        if (distance.compareTo(MAX_DISTANCE) > 0) throw invalid();
        return distance.stripTrailingZeros().toPlainString();
    }

    static CardioValue correct(CardioValue old, JsonNode patch) {
        long active = patch.has("activeMs") ? duration(patch, "activeMs", 1000, 86400000) : old.activeMs();
        var correction = patch.get("corrected");
        if (correction != null && !correction.isBoolean()) throw invalid();
        boolean corrected = correction == null ? old.corrected() : correction.asBoolean();

        var previous = old.measurement();
        var changes = patch.path("measurement");
        boolean clearMeasurements = changes.isNull();
        String speed = clearMeasurements || changes.has("actualSpeedKmh")
                ? nullableCardioDecimal(changes, "actualSpeedKmh") : previous == null ? null : previous.actualSpeedKmh();
        String incline = clearMeasurements || changes.has("actualInclinePercent")
                ? nullableCardioDecimal(changes, "actualInclinePercent") : previous == null ? null : previous.actualInclinePercent();
        String source = previous == null ? null : previous.distanceSource();
        String distance = old.distanceKm();
        if (patch.has("distanceKm")) {
            distance = nullableCardioDecimal(patch, "distanceKm");
            source = distance == null ? null : "MANUAL";
            if (changes.hasNonNull("distanceSource")) source = text(changes, "distanceSource");
        } else if ("CALCULATED".equals(source)
                && (active != old.activeMs() || !Objects.equals(speed, previous.actualSpeedKmh()))) {
            distance = null;
            source = null;
        }

        Integer bpm = patch.has("averageBpm") ? nullableCardioBpm(patch) : old.averageBpm();
        var measurement = previous == null && speed == null && incline == null && source == null
                ? null : new CardioMeasurement(speed, source, incline);
        return normalize(new CardioValue(old.timerMs(), active, corrected, distance, bpm, measurement));
    }

    private static void requireRange(String value, String min, String max) {
        if (value == null) return;
        var number = new BigDecimal(value);
        if (number.compareTo(new BigDecimal(min)) < 0 || number.compareTo(new BigDecimal(max)) > 0) throw invalid();
    }
}
