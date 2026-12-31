package com.overload.overload_server.guide;

import com.overload.overload_server.guide.GuideStateService.State;
import org.junit.jupiter.api.Test;

import static com.overload.overload_server.guide.GuideStateService.State.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class GuideStateTests {
    @Test
    void completionWinsRegardlessOfDeliveryOrder() {
        assertThat(UNSEEN.finish(SKIPPED)).isEqualTo(SKIPPED);
        assertThat(UNSEEN.finish(COMPLETED)).isEqualTo(COMPLETED);
        assertThat(SKIPPED.finish(SKIPPED)).isEqualTo(SKIPPED);
        assertThat(SKIPPED.finish(COMPLETED)).isEqualTo(COMPLETED);
        assertThat(COMPLETED.finish(SKIPPED)).isEqualTo(COMPLETED);
        assertThat(COMPLETED.finish(COMPLETED)).isEqualTo(COMPLETED);
    }

    @Test
    void noResetCommand() {
        for (State state : values()) {
            assertThatIllegalArgumentException().isThrownBy(() -> state.finish(UNSEEN));
        }
    }
}
