package com.overload.overload_server.support;

final class InquiryFailure extends RuntimeException {
    final int status;
    final String code;
    final long retryAfter;

    InquiryFailure(int status, String code) { this(status, code, 0); }

    InquiryFailure(int status, String code, long retryAfter) {
        super(code, null, false, false);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }
}
