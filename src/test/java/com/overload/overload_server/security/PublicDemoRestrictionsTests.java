package com.overload.overload_server.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PublicDemoRestrictionsTests {
    @Test
    void bulkDeleteHasTheSameDemoBoundaryAsIndividualRoutineDeletion() {
        var id = "00000000-0000-4000-8000-000000000001";
        var normal = "/api/v1/routines";
        var temporary = "/api/v1/deload-periods/" + id + "/routines";
        assertThat(PublicDemoRestrictions.denied(normal, "DELETE")).isTrue();
        assertThat(PublicDemoRestrictions.denied(normal + "/" + id, "DELETE")).isTrue();
        assertThat(PublicDemoRestrictions.denied(temporary, "DELETE")).isFalse();
        assertThat(PublicDemoRestrictions.denied(temporary + "/" + id, "DELETE")).isFalse();
        assertThat(PublicDemoRestrictions.denied(temporary + "/unexpected", "DELETE")).isTrue();
    }
}
