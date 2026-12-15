package com.overload.overload_server.auth.email;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

public final class EmailOtpRequestFixture {
	private EmailOtpRequestFixture() { }

	public static void stubLoginChallenge(EmailOtpService otp, UUID challenge) {
		when(otp.requestLogin(anyString(), org.mockito.ArgumentMatchers.any(AuthEmailRequest.class), anyString()))
				.thenReturn(new EmailOtpService.LoginChallenge(challenge, false, null));
	}
}
