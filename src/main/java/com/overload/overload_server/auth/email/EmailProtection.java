package com.overload.overload_server.auth.email;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

@Component
public final class EmailProtection {
	private static final int NONCE_BYTES = 12;
	private static final int TAG_BITS = 128;
	private final SecureRandom random = new SecureRandom();
	private final SecretKeySpec encryption;
	private final SecretKeySpec search;
	private final int version;

	public EmailProtection(@Value("${EMAIL_AES_KEY:}") String aes, @Value("${EMAIL_SEARCH_HMAC_KEY:}") String hmac,
			@Value("${EMAIL_AES_KEY_VERSION:1}") int version, @Value("${OTP_HMAC_KEY:}") String otp) {
		byte[] aesBytes = decode(aes);
		byte[] hmacBytes = decode(hmac);
		byte[] otpBytes = decode(otp);
		if (version < 1 || aesBytes.length != 32 || hmacBytes.length != 32
				|| MessageDigest.isEqual(aesBytes, hmacBytes) || MessageDigest.isEqual(aesBytes, otpBytes)
				|| MessageDigest.isEqual(hmacBytes, otpBytes)) {
			throw new IllegalArgumentException("Invalid or non-independent email protection keys");
		}
		this.version = version;
		encryption = new SecretKeySpec(aesBytes, "AES");
		search = new SecretKeySpec(hmacBytes, "HmacSHA256");
	}

	private static byte[] decode(String key) {
		try {
			return Base64.getDecoder().decode(key);
		} catch (IllegalArgumentException invalid) {
			throw new IllegalArgumentException("Invalid email protection key configuration");
		}
	}

	public String lookup(String normalizedEmail) {
		return digest("email-identity", normalizedEmail);
	}

	public String digest(String scope, String value) {
		try {
			var mac = Mac.getInstance("HmacSHA256");
			mac.init(search);
			mac.update(scope.getBytes(StandardCharsets.UTF_8));
			mac.update((byte) 0);
			return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException failure) {
			throw new IllegalStateException("Email HMAC unavailable");
		}
	}

	public byte[] encrypt(String email, String lookup) {
		byte[] nonce = new byte[NONCE_BYTES];
		random.nextBytes(nonce);
		try {
			var cipher = cipher(Cipher.ENCRYPT_MODE, nonce, lookup);
			var payload = cipher.doFinal(email.getBytes(StandardCharsets.UTF_8));
			return ByteBuffer.allocate(Integer.BYTES + NONCE_BYTES + payload.length)
					.putInt(version).put(nonce).put(payload).array();
		} catch (GeneralSecurityException failure) {
			throw new IllegalStateException("Email encryption unavailable");
		}
	}

	public String decrypt(byte[] ciphertext, String lookup) {
		if (ciphertext.length < Integer.BYTES + NONCE_BYTES + TAG_BITS / Byte.SIZE) {
			throw new IllegalStateException("Invalid email ciphertext");
		}
		var envelope = ByteBuffer.wrap(ciphertext);
		if (envelope.getInt() != version) {
			throw new IllegalStateException("Email ciphertext key version mismatch");
		}
		byte[] nonce = new byte[NONCE_BYTES];
		envelope.get(nonce);
		byte[] payload = new byte[envelope.remaining()];
		envelope.get(payload);
		try {
			return new String(cipher(Cipher.DECRYPT_MODE, nonce, lookup).doFinal(payload), StandardCharsets.UTF_8);
		} catch (GeneralSecurityException failure) {
			throw new IllegalStateException("Email ciphertext authentication failed");
		}
	}

	private Cipher cipher(int mode, byte[] nonce, String lookup) throws GeneralSecurityException {
		var cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(mode, encryption, new GCMParameterSpec(TAG_BITS, nonce));
		cipher.updateAAD(ByteBuffer.allocate(Integer.BYTES).putInt(version).array());
		cipher.updateAAD(lookup.getBytes(StandardCharsets.UTF_8));
		return cipher;
	}

	String keyCheck() {
		return digest("email-key-check", "overload");
	}

	int version() { return version; }
}
