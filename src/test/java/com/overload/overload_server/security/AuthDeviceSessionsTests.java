package com.overload.overload_server.security;

import com.overload.overload_server.account.InternalTestAccount;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AuthDeviceSessionsTests {
    @ParameterizedTest
    @ValueSource(strings = {"production", "prod"})
    void productionRejectsDeveloperLoginAndExistingSession(String profile) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles(profile);
        var jdbc = mock(JdbcTemplate.class);
        var devices = new AuthDeviceSessions(jdbc, new SessionPolicy(Clock.systemUTC()),
                mock(PlatformTransactionManager.class), environment);

        assertThatThrownBy(() -> devices.validateLogin(InternalTestAccount.ID, false))
                .isInstanceOf(SessionReauthentication.SessionChanged.class);
        assertThat(devices.access("previous-review-session", InternalTestAccount.ID, false)).isEqualTo(AuthDeviceSessions.Access.DENIED);
        assertThat(devices.hasMembership("previous-review-session", InternalTestAccount.ID)).isFalse();
        verifyNoInteractions(jdbc);
    }
}
