package com.overload.overload_server.appversion;

import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import com.overload.overload_server.security.AuthDeviceSessions;
import com.overload.overload_server.security.SecurityConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AppVersionController.class)
@Import(SecurityConfiguration.class)
@MockitoBean(types = {AuthDeviceSessions.class, PlatformTransactionManager.class, com.overload.overload_server.auth.email.LocalCatalogLogin.class,
        com.overload.overload_server.workoutsession.WorkoutSessionService.class})
@TestPropertySource(properties = {"OVERLOAD_APP_LATEST_VERSION=0.10.1", "OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION=0.10.0"})
class AppVersionControllerTests {
    @Autowired MockMvc mvc;

    @Test void publishesOnlyThePublicPolicyAndComparesNumericComponents() throws Exception {
        var path = "/api/v1/app-version";
        mvc.perform(get(path))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.latestVersion").value("0.10.1"))
            .andExpect(jsonPath("$.minimumSupportedVersion").value("0.10.0"))
            .andExpect(jsonPath("$.updateRequired").value(false));
        mvc.perform(get(path).header("X-App-Version", "0.9.99")).andExpect(jsonPath("$.updateRequired").value(true));
        mvc.perform(get(path).header("X-App-Version", "0.10.0")).andExpect(jsonPath("$.updateRequired").value(false));
        mvc.perform(get(path).header("X-App-Version", "invalid")).andExpect(jsonPath("$.updateRequired").value(false));
    }

    @Test void rejectsAnInvalidReleaseConfiguration() {
        assertThatThrownBy(() -> new AppVersionController("0.1.0", "0.2.0")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AppVersionController("0.01.0", "0.1.0")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void comparesPatchNumbersWithoutADigitLimit() {
        var controller = new AppVersionController("0.2.100000000000000000001", "0.2.100000000000000000000");
        assertThat(controller.read("0.2.99999999999999999999").getBody().updateRequired()).isTrue();
        assertThat(controller.read("0.2.100000000000000000000").getBody().updateRequired()).isFalse();
    }
}
