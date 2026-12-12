package com.overload.overload_server.deload;

import java.math.BigDecimal;

record DeloadPolicy(int targetWeeks, Reduction reduction) {
    static final DeloadPolicy DEFAULT = new DeloadPolicy(8, new Reduction(85, 50, 85));

    DeloadPolicy {
        if (targetWeeks < 4 || targetWeeks > 12) throw DeloadAnalysisRequests.invalid();
    }

    record Reduction(int weightPercent, int cardioTimePercent, int cardioSpeedPercent) {
        Reduction {
            validate(weightPercent, 50, 95);
            validate(cardioTimePercent, 25, 75);
            validate(cardioSpeedPercent, 50, 95);
        }

        BigDecimal weightFactor() { return BigDecimal.valueOf(weightPercent, 2); }
        BigDecimal cardioTimeFactor() { return BigDecimal.valueOf(cardioTimePercent, 2); }
        BigDecimal cardioSpeedFactor() { return BigDecimal.valueOf(cardioSpeedPercent, 2); }

        private static void validate(int value, int min, int max) {
            if (value < min || value > max || value % 5 != 0) throw DeloadAnalysisRequests.invalid();
        }
    }
}
