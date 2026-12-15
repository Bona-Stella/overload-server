package com.overload.overload_server.auth.email;

import java.time.Instant;
import java.util.UUID;

public interface OtpEmailSender {

	boolean ready();

	/** Returns only after the provider unambiguously accepts this exact issuance. Not a delivery receipt. */
	void send(Message message);

	void sendContactChanged(ContactChanged message);

	record Message(UUID issuanceId, String recipient, String code, OtpPurpose purpose, Instant requestedAt, AuthEmailRequest request) {
		@Override
		public String toString() {
			return "OtpMessage[redacted]";
		}
	}

	record ContactChanged(UUID changeId, String recipient, String previousMaskedEmail, String currentMaskedEmail,
			Instant changedAt, AuthEmailRequest request) {
		@Override public String toString() { return "ContactChanged[redacted]"; }
	}

}
