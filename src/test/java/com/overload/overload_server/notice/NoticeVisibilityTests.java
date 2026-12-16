package com.overload.overload_server.notice;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.env.MockEnvironment;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NoticeVisibilityTests {
    @Test void scheduledPreviewRequiresAnExplicitLoopbackReviewEnvironment() {
        for (String[] profiles : new String[][] {{"local"}, {"common-review"}, {"local", "prod"}, {"production"}}) {
            for (String address : new String[] {"127.0.0.1", "0.0.0.0"}) {
                for (boolean flag : new boolean[] {true, false}) {
                    var environment = new MockEnvironment().withProperty("server.address", address)
                            .withProperty("OVERLOAD_NOTICES_PREVIEW", Boolean.toString(flag));
                    environment.setActiveProfiles(profiles);
                    var jdbc = mock(JdbcTemplate.class);
                    var owner = UUID.randomUUID();
                    var preview = flag && "127.0.0.1".equals(address) && profiles.length == 1
                            && !"production".equals(profiles[0]);
                    new NoticeService(jdbc, environment).list(owner);
                    verify(jdbc).query(contains("published_at <= statement_timestamp()"),
                            org.mockito.ArgumentMatchers.<RowMapper<NoticeService.Summary>>any(), eq(owner), eq(preview));
                }
            }
        }
    }
}
