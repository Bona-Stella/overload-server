package com.overload.overload_server.workout;

import java.math.BigDecimal;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

public final class WorkoutInputLimits {

    private static final Pattern DECIMAL = Pattern.compile("(?:0|[1-9][0-9]{0,13})(?:\\.[0-9]{0,5}[1-9])?");
    public static final BigDecimal MAX_WEIGHT_KG = BigDecimal.valueOf(1000);
    public static final int MAX_REPS = 999;
    public static final int MAX_SETS = 100;
    public static final int MAX_REST_SECONDS = 3600;

    private WorkoutInputLimits() { }

    public static boolean canonicalDecimal(String value) {
        return DECIMAL.matcher(value).matches();
    }

    public static boolean weightKg(String value) {
        return canonicalDecimal(value) && new BigDecimal(value).compareTo(MAX_WEIGHT_KG) <= 0;
    }

    public static boolean positiveInteger(JsonNode value, int maximum) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt()
                && value.intValue() >= 1 && value.intValue() <= maximum;
    }
}
