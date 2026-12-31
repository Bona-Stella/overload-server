package com.overload.overload_server.auth.email;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResendOtpEmailSenderTests {

	@ParameterizedTest
	@EnumSource(OtpPurpose.class)
	void accountMailHasDistinctIntentAndIdempotencyNamespace(OtpPurpose purpose) throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var body = new AtomicReference<String>(); var key = new AtomicReference<String>();
		server.createContext("/emails", exchange -> {
			body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			key.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
			var result = "{\"id\":\"local-reauth\"}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200,result.length); exchange.getResponseBody().write(result); exchange.close();
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var sender = new ResendOtpEmailSender(true, UUID.randomUUID().toString(), "sender@example.invalid", client, endpoint(server), Duration.ofSeconds(1));
			var details = new AuthEmailRequest("203.0.113.106", com.overload.overload_server.security.DeviceAgent.from(
					"Mozilla/5.0 (Windows NT 10.0) Chrome/159.0 Edg/159.0"));
			var at = java.time.Instant.parse("2026-12-11T14:45:22Z");
			var message = new OtpEmailSender.Message(UUID.randomUUID(), "recipient@example.invalid", "000007", purpose, at, details);
			sender.send(message);
			var namespace = switch (purpose) {
				case LOGIN -> "";
				case REAUTH -> "reauth/";
				case CONTACT_CHANGE -> "contact-change/";
			};
			var title = switch (purpose) {
				case LOGIN -> "로그인·회원가입 인증 코드";
				case REAUTH -> "로그인 이메일 재인증 코드";
				case CONTACT_CHANGE -> "로그인 이메일 변경 인증 코드";
			};
			assertThat(key.get()).isEqualTo("email-otp/" + namespace + message.issuanceId());
			var payload = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body.get());
			assertThat(payload.path("subject").asString()).isEqualTo("Overload " + title);
			assertThat(payload.path("from").asString()).isEqualTo("OVERLOAD <sender@example.invalid>");
			for (var field : new String[]{"html", "text"}) {
				assertThat(payload.path(field).asString())
						.contains("000007", "5분", "안녕하세요. OVERLOAD입니다. 아래 6자리 인증번호를 입력해주세요.",
								"2026-12-11 23:45:22 (KST)", "203.0.113.106", "PC", "Windows", "Microsoft Edge 159")
						.doesNotContain("Mozilla/", "Chrome/159");
			}
			assertThat(payload.path("html").asString()).contains("src=\"cid:overload-wordmark\"", "alt=\"OVERLOAD\"");
			var attachment = payload.path("attachments").get(0);
			assertThat(attachment.path("content_id").asString()).isEqualTo("overload-wordmark");
			assertThat(attachment.path("content_type").asString()).isEqualTo("image/png");
			try (var png = getClass().getResourceAsStream("/auth-email/overload-email-wordmark.png")) {
				assertThat(java.util.Base64.getDecoder().decode(attachment.path("content").asString())).isEqualTo(png.readAllBytes());
			}
		} finally { server.stop(0); }
	}

	@ParameterizedTest
	@ValueSource(ints = {200, 201, 299})
	void sendsStablePayloadAndIdempotencyKeyOnlyToTheLocalProtocolStub(int status) throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var calls = new AtomicInteger(); var firstBody = new AtomicReference<String>();
		var firstKey = new AtomicReference<String>(); var stable = new AtomicReference<>(true);
		server.createContext("/emails", exchange -> {
			var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			var key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
			if (calls.incrementAndGet() == 1) { firstBody.set(body); firstKey.set(key); }
			else { stable.set(firstBody.get().equals(body) && firstKey.get().equals(key)); }
			var response = "{\"id\":\"local-test-message\"}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, response.length); exchange.getResponseBody().write(response); exchange.close();
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var sender = new ResendOtpEmailSender(true, UUID.randomUUID().toString(), "sender@example.invalid", client,
					endpoint(server), Duration.ofSeconds(1));
			var message = message();
			sender.send(message); sender.send(message);
			assertThat(calls.get()).isEqualTo(2); assertThat(stable.get()).isTrue();
			assertThat(firstKey.get()).isEqualTo("email-otp/" + message.issuanceId());
			assertThat(firstBody.get().contains(message.code()) && firstBody.get().contains(message.recipient())).isTrue();
		} finally { server.stop(0); }
	}

	@ParameterizedTest
	@ValueSource(ints = {300, 401, 403, 422, 429, 500})
	void providerErrorsDoNotBecomeAcceptedMailEvenWithAnId(int status) throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/emails", exchange -> {
			exchange.getRequestBody().readAllBytes();
			var body = "{\"id\":\"local-test-message\",\"error\":\"do not propagate provider body\"}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, body.length); exchange.getResponseBody().write(body); exchange.close();
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var sender = new ResendOtpEmailSender(true, UUID.randomUUID().toString(), "sender@example.invalid", client,
					endpoint(server), Duration.ofSeconds(1));
			assertThatThrownBy(() -> sender.send(message())).isInstanceOfSatisfying(OtpFailure.class, failure -> {
				assertThat(failure.status).isEqualTo(503);
				assertThat(failure.code).isEqualTo("OTP_UNAVAILABLE");
				assertThat(failure).hasMessage("OTP_UNAVAILABLE").hasNoCause();
			});
		} finally { server.stop(0); }
	}

	@ParameterizedTest
	@ValueSource(strings = {"not json", "{\"id\":", "{}", "{\"error\":\"do not propagate provider body\"}",
			"{\"id\":null}", "{\"id\":123}", "{\"id\":true}", "{\"id\":{}}", "{\"id\":[]}",
			"{\"id\":\"\"}", "{\"id\":\" \\t\\n\"}"})
	void invalidSuccessBodiesKeepTheGenericUnavailableFailure(String responseBody) throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/emails", exchange -> {
			exchange.getRequestBody().readAllBytes();
			var body = responseBody.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close();
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var sender = new ResendOtpEmailSender(true, UUID.randomUUID().toString(), "sender@example.invalid", client,
					endpoint(server), Duration.ofSeconds(1));
			assertThatThrownBy(() -> sender.send(message())).isInstanceOfSatisfying(OtpFailure.class, failure -> {
				assertThat(failure.status).isEqualTo(503);
				assertThat(failure.code).isEqualTo("OTP_UNAVAILABLE");
				assertThat(failure.retryAfter).isZero();
				assertThat(failure).hasMessage("OTP_UNAVAILABLE").hasNoCause();
			});
		} finally { server.stop(0); }
	}

	@Test
	void timeoutIsUncertainAndDisabledSenderNeverMakesANetworkRequest() throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); var calls = new AtomicInteger();
		server.createContext("/emails", exchange -> {
			calls.incrementAndGet(); exchange.getRequestBody().readAllBytes();
			try { Thread.sleep(150); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
			try { exchange.sendResponseHeaders(200, -1); } finally { exchange.close(); }
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var disabled = new ResendOtpEmailSender(false, "", "", client, endpoint(server), Duration.ofSeconds(1));
			assertThat(disabled.ready()).isFalse();
			assertThatThrownBy(() -> disabled.send(message())).isInstanceOf(OtpFailure.class);
			assertThat(calls.get()).isZero();
			var sender = new ResendOtpEmailSender(true, UUID.randomUUID().toString(), "sender@example.invalid", client,
					endpoint(server), Duration.ofMillis(40));
			assertThatThrownBy(() -> sender.send(message())).isInstanceOf(OtpFailure.class).hasMessage("OTP_UNAVAILABLE");
		} finally { server.stop(0); }
	}

	@ParameterizedTest
	@ValueSource(strings = {"OVERLOAD <sender@example.invalid>", "sender@example.invalid>", "", "sender @example.invalid"})
	void invalidFromConfigurationIsRejectedBeforeNetworkDelivery(String from) {
		try (var client = HttpClient.newHttpClient()) {
			var sender = new ResendOtpEmailSender(true, "test-only", from, client,
					URI.create("http://127.0.0.1:1/emails"), Duration.ofSeconds(1));
			assertThat(sender.ready()).isFalse();
			assertThatThrownBy(() -> sender.send(message())).isInstanceOf(OtpFailure.class).hasMessage("OTP_UNAVAILABLE");
		}
	}

	@Test
	void securityNoticeUsesApprovedMaskedAddressesAndOnlyThePreviousRecipient() throws Exception {
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var body = new AtomicReference<String>();
		var key = new AtomicReference<String>();
		server.createContext("/emails", exchange -> {
			body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			key.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
			var accepted = "{\"id\":\"local-notice\"}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, accepted.length);
			exchange.getResponseBody().write(accepted);
			exchange.close();
		});
		server.start();
		try (var client = HttpClient.newHttpClient()) {
			var changeId = UUID.randomUUID();
			var sender = new ResendOtpEmailSender(true, "test-only", "sender@example.invalid", client, endpoint(server), Duration.ofSeconds(1));
			sender.sendContactChanged(new OtpEmailSender.ContactChanged(changeId, "previous@example.invalid",
					"p•••@e•••.invalid", "n•••@e•••.invalid", java.time.Instant.parse("2026-12-11T14:45:22Z"),
					new AuthEmailRequest(null, null)));
			var payload = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body.get());
			assertThat(key.get()).isEqualTo("auth-email/contact-changed/" + changeId);
			assertThat(payload.path("subject").asString()).isEqualTo("Overload 로그인 이메일 변경 완료 알림");
			assertThat(payload.path("to").size()).isEqualTo(1);
			assertThat(payload.path("to").get(0).asString()).isEqualTo("previous@example.invalid");
			for (var field : new String[]{"html", "text"}) {
				assertThat(payload.path(field).asString()).contains("p•••@e•••.invalid", "n•••@e•••.invalid",
						"2026-12-11 23:45:22 (KST)", "확인 불가", "로그인 수단과 로그인된 기기를 확인해 주세요.")
						.doesNotContain("previous@example.invalid", "인증번호");
			}
		} finally { server.stop(0); }
	}

	private static OtpEmailSender.Message message() {
		return com.overload.testfixture.EmailOtpFixtures.message(UUID.randomUUID(), "recipient@example.invalid",
				new OtpCrypto(OtpCryptoTests.randomKey()).newCode(), OtpPurpose.LOGIN);
	}
	private static URI endpoint(HttpServer server) {
		return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/emails");
	}

}
