package com.overload.overload_server.support;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.observability.OperationalLog;
import com.overload.overload_server.security.SessionPrincipal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/support/inquiries")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class SupportInquiryController {
    private final SupportInquiries inquiries;

    SupportInquiryController(SupportInquiries inquiries) { this.inquiries = inquiries; }

    @PostMapping
    ResponseEntity<SupportInquiries.Receipt> submit(@AuthenticationPrincipal SessionPrincipal principal,
                                                    @RequestBody SupportInquiries.Submission body) {
        // Everyone shares the public demo, so nobody could be answered.
        if (PublicDemoAccount.is(principal.userId())) throw new InquiryFailure(403, "ACCESS_DENIED");
        if (!principal.userId().equals(body.expectedUserId())) throw new InquiryFailure(409, "ACCOUNT_CHANGED");
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(inquiries.submit(principal.userId(), body));
    }

    @ExceptionHandler(InquiryFailure.class)
    ResponseEntity<Map<String, String>> failure(InquiryFailure failure) {
        var response = ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore());
        if (failure.retryAfter > 0) response.header("Retry-After", Long.toString(failure.retryAfter));
        return response.body(Map.of("code", failure.code));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalid() { return failure(new InquiryFailure(400, "INVALID_REQUEST")); }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> unavailable(DataAccessException error) {
        OperationalLog.failure("support", "support.inquiry.failed", "INQUIRY_UNAVAILABLE", error);
        return failure(new InquiryFailure(503, "INQUIRY_UNAVAILABLE"));
    }
}
