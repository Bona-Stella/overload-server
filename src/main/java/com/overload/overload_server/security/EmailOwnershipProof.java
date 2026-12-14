package com.overload.overload_server.security;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/** Server-owned evidence, independent of the backwards-compatible SessionMetadata timestamp. */
public record EmailOwnershipProof(UUID userId, String sessionId, UUID contactId, String emailLookup,
        Instant verifiedAt, Source source) implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String ATTRIBUTE = EmailOwnershipProof.class.getName();
    public enum Source { EMAIL_LOGIN, EMAIL_REAUTH, CONTACT_ENROLL, CONTACT_CHANGE, LOCAL_TEST }

    public boolean matches(UUID user, String session, UUID contact, String lookup, Instant now) {
        return matchesContact(user, session, contact, lookup, now) && !verifiedAt.isBefore(now.minus(SessionPolicy.RECENT_REAUTHENTICATION));
    }

    public boolean matchesContact(UUID user, String session, UUID contact, String lookup, Instant now) {
        return sameSession(user, session, now) && contact.equals(contactId) && lookup.equals(emailLookup);
    }

    public boolean boundTo(UUID user,String session,Instant now) {
        return sameSession(user, session, now) && !verifiedAt.isBefore(now.minus(SessionPolicy.RECENT_REAUTHENTICATION));
    }

    private boolean sameSession(UUID user, String session, Instant now) {
        return user.equals(userId) && session.equals(sessionId) && contactId!=null && emailLookup!=null
                && source != null && verifiedAt != null
                && !verifiedAt.isAfter(now);
    }

    public EmailOwnershipProof rebind(String session) {
        return new EmailOwnershipProof(userId, session, contactId, emailLookup, verifiedAt, source);
    }

    public static Verification verified(UUID contact, String lookup, Instant at, Source source) {
        return new Verification(contact, lookup, at, source);
    }

    public record Verification(UUID contactId, String emailLookup, Instant verifiedAt, Source source) {
        public EmailOwnershipProof bind(UUID user, String session) {
            return new EmailOwnershipProof(user, session, contactId, emailLookup, verifiedAt, source);
        }
        @Override public String toString() { return "EmailVerification[redacted]"; }
    }

    @Override public String toString() { return "EmailOwnershipProof[redacted]"; }
}
