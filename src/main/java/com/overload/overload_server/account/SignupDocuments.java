package com.overload.overload_server.account;

import java.io.Serializable;
import java.time.Instant;

/** Document versions presented by the app at the start of a sign-in attempt. */
public record SignupDocuments(String termsVersion, String privacyNoticeVersion) implements Serializable {
    public static final String ATTEMPT_ATTRIBUTE = SignupDocuments.class.getName();

    public Presented presentedNow() {
        return new Presented(this, Instant.now());
    }

    public record Presented(SignupDocuments versions, Instant presentedAt) implements Serializable {}

    public boolean current() {
        return "1.0".equals(termsVersion) && "1.0".equals(privacyNoticeVersion);
    }
}
