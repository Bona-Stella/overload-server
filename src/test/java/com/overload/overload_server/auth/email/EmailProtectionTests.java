package com.overload.overload_server.auth.email;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailProtectionTests {
	@Test
	void ciphertextAuthenticatesTheVersionLookupAndPayload() {
		var protection = new EmailProtection(OtpCryptoTests.randomKey(), OtpCryptoTests.randomKey(), 1, "");
		var email = "Display.Name@example.test";
		var lookup = protection.lookup(email);
		var ciphertext = protection.encrypt(email, lookup);
		assertThat(protection.decrypt(ciphertext, lookup)).isEqualTo(email);
		assertThat(protection.encrypt(email, lookup)).isNotEqualTo(ciphertext);
		assertThat(protection.lookup(email)).isEqualTo(lookup).hasSize(64);
		assertThat(protection.lookup("display.name@example.test")).isNotEqualTo(lookup);
		assertThatThrownBy(() -> protection.decrypt(ciphertext, protection.lookup("other@example.test")))
				.isInstanceOf(IllegalStateException.class);
		ciphertext[ciphertext.length - 1] ^= 1;
		assertThatThrownBy(() -> protection.decrypt(ciphertext, lookup)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void missingMalformedAndReusedKeysAreRejected() {
		var first = OtpCryptoTests.randomKey();
		var second = OtpCryptoTests.randomKey();
		assertThatThrownBy(() -> new EmailProtection("", second, 1, "")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EmailProtection(first, "!", 1, "")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EmailProtection(first, second, 0, "")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EmailProtection(first, first, 1, "")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EmailProtection(first, second, 1, first)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void maskShowsFixedBulletsAndTheLastDomainLabel() {
		assertThat(ReauthenticationEmails.mask("display@group.example.com")).isEqualTo("d•••@g•••.com");
		assertThat(ReauthenticationEmails.mask("unit@network.com")).isEqualTo("u•••@n•••.com");
		assertThat(ReauthenticationEmails.mask("user@local")).isEqualTo("u•••@l•••");
		assertThat(ReauthenticationEmails.mask("𐐀bc@example.test")).isEqualTo("𐐀•••@e•••.test");
	}
}
