package com.overload.overload_server.auth.email;

import com.overload.overload_server.observability.OperationalLog;
import org.slf4j.event.Level;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

final class ResendOtpEmailSender implements OtpEmailSender {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private final boolean enabled;
	private final String apiKey;
	private final String from;
	private final HttpClient client;
	private final URI endpoint;
	private final Duration timeout;

	ResendOtpEmailSender(boolean enabled, String apiKey, String from, HttpClient client) {
		this(enabled, apiKey, from, client, URI.create("https://api.resend.com/emails"), Duration.ofSeconds(5));
	}

	ResendOtpEmailSender(boolean enabled, String apiKey, String from, HttpClient client, URI endpoint, Duration timeout) {
		this.enabled = enabled;
		this.apiKey = apiKey;
		this.from = from;
		this.client = client;
		this.endpoint = endpoint;
		this.timeout = timeout;
	}

	@Override
	public boolean ready() {
		return enabled && !apiKey.isBlank() && !from.isBlank();
	}

	@Override
	public void send(Message message) {
		if (!ready()) {
			OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_UNAVAILABLE", null, Level.WARN);
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		}
		boolean reauth = message.purpose() == OtpPurpose.REAUTH;
		var subject = switch (message.purpose()) {
			case LOGIN -> "Overload 로그인 인증 코드";
			case REAUTH -> "Overload 이메일 재인증 코드";
			case CONTACT_ENROLL -> "Overload 재인증 이메일 등록 코드";
			case CONTACT_CHANGE -> "Overload 대표 이메일 변경 인증 코드";
		};
		var intent = switch (message.purpose()) {
			case LOGIN -> "email-otp/";
			case REAUTH -> "email-otp/reauth/";
			case CONTACT_ENROLL -> "email-otp/contact-enroll/";
			case CONTACT_CHANGE -> "email-otp/contact-change/";
		};
		var body = JSON.createObjectNode().put("from", from)
				.put("subject", subject)
				.put("text", (reauth ? "이메일 재인증 코드: " : "인증 코드: ") + message.code()
						+ "\n5분 안에 입력하세요. 요청하지 않았다면 무시하세요.");
		body.putArray("to").add(message.recipient());
		var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
				.header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
				.header("Idempotency-Key", intent + message.issuanceId())
				.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
		try {
			var response = client.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				OperationalLog.event(Level.WARN, "error", "auth-email", "auth.email.delivery_failed", "FAILED")
						.addKeyValue("errorCode", "PROVIDER_HTTP").addKeyValue("providerStatus", response.statusCode()).log("Email provider rejected delivery");
				throw new OtpFailure(503, "OTP_UNAVAILABLE");
			}
			var id = JSON.readTree(response.body()).path("id");
			if (!id.isString() || id.asString().isBlank()) {
				OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_RESPONSE_INVALID", null, Level.WARN);
				throw new OtpFailure(503, "OTP_UNAVAILABLE");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_INTERRUPTED", exception, Level.WARN);
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		} catch (IOException | tools.jackson.core.JacksonException exception) {
			// Never expose provider bodies, addresses, codes, authorization headers or low-level causes.
			OperationalLog.failure("auth-email", "auth.email.delivery_failed",
					exception instanceof IOException ? "PROVIDER_IO" : "PROVIDER_RESPONSE_INVALID", exception, Level.WARN);
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		}
	}

}
