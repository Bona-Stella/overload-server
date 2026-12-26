package com.overload.overload_server.support;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.security.SessionPrincipal;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class SupportInquiryControllerTests {
    @Test
    void publicDemoCannotSubmitAnInquiry() {
        var body = new SupportInquiries.Submission(UUID.randomUUID(), PublicDemoAccount.ID, "GENERAL", "문의", null, null, null);
        var failure = catchThrowableOfType(InquiryFailure.class,
                () -> new SupportInquiryController(null).submit(new SessionPrincipal(PublicDemoAccount.ID), body));
        assertThat(failure.status).isEqualTo(403);
        assertThat(failure.code).isEqualTo("ACCESS_DENIED");
    }
}
