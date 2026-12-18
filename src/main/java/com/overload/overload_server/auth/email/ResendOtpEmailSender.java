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
		requireReady();
		var intent = switch (message.purpose()) {
			case LOGIN -> "email-otp/";
			case REAUTH -> "email-otp/reauth/";
			case CONTACT_ENROLL -> "email-otp/contact-enroll/";
			case CONTACT_CHANGE -> "email-otp/contact-change/";
		};
		send(message.recipient(), intent + message.issuanceId(), AuthEmailTemplate.otp(message));
	}

	@Override
	public void sendContactChanged(ContactChanged message) {
		requireReady();
		send(message.recipient(), "auth-email/contact-changed/" + message.changeId(), AuthEmailTemplate.notice(message));
	}

	@Override
    public void sendInvitation(java.util.UUID id, String recipient, String signupUrl) {
        requireReady();
        String text = "OVERLOAD 가입 안내입니다. 본인이 가입을 원하시면 아래 주소에서 인증 및 가입 절차를 완료해 주세요.\n" + signupUrl;
        String html = "<p>OVERLOAD 가입 안내입니다. 본인이 가입을 원하시면 가입 절차를 완료해 주세요.</p><p>"
            + org.springframework.web.util.HtmlUtils.htmlEscape(signupUrl) + "</p>";
        send(recipient, "admin-invitation/" + id, new AuthEmailTemplate.Rendered("OVERLOAD 가입 안내", html, text));
    }

    private void requireReady() {
		if (!ready()) {
			OperationalLog.failure("auth-email", "auth.email.delivery_failed", "PROVIDER_UNAVAILABLE", null, Level.WARN);
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		}
	}

	private void send(String recipient, String idempotencyKey, AuthEmailTemplate.Rendered rendered) {
		var body = JSON.createObjectNode().put("from", "OVERLOAD <" + from + ">")
				.put("subject", rendered.subject()).put("html", rendered.html()).put("text", rendered.text());
		body.putArray("to").add(recipient);
		body.putArray("attachments").addObject().put("filename", AuthEmailTemplate.WORDMARK_FILE)
				.put("content_type", "image/png").put("content_id", AuthEmailTemplate.WORDMARK_ID)
				.put("content", AuthEmailTemplate.wordmark());
		var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
				.header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
				.header("Idempotency-Key", idempotencyKey)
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
			OperationalLog.event(Level.INFO, "auth", "auth-email", "auth.email.delivery_accepted", "ACCEPTED")
					.addKeyValue("providerStatus", response.statusCode()).log("Email provider accepted delivery");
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
