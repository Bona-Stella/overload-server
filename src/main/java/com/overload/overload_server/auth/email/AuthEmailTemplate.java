
package com.overload.overload_server.auth.email;

import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AuthEmailTemplate {
	static final String WORDMARK_ID = "overload-wordmark";
	static final String WORDMARK_FILE = "overload-email-wordmark.png";
	private static final String LAYOUT = resource("layout.html");
	private static final String OTP = resource("otp.html").stripTrailing();
	private static final String NOTICE = resource("contact-changed.html").stripTrailing();
	private static final String WORDMARK = Base64.getEncoder().encodeToString(bytes(WORDMARK_FILE));
	private static final JsonNode COPY = JsonMapper.builder().build().readTree(resource("copy.json"));
	private static final Pattern SLOT = Pattern.compile("\\{\\{([a-zA-Z]+)}}");
	private static final ZoneId KST = ZoneId.of("Asia/Seoul");
	private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss '(KST)'", Locale.ROOT);
	private static final String UNKNOWN = "확인 불가";

	private AuthEmailTemplate() {}

	static String wordmark() { return WORDMARK; }

	static Rendered otp(OtpEmailSender.Message message) {
		return render(message.purpose().name(), message.requestedAt(), message.request(), message.code(), null, null);
	}

	static Rendered notice(OtpEmailSender.ContactChanged message) {
		return render("CONTACT_CHANGED", message.changedAt(), message.request(), null, message.previousMaskedEmail(), message.currentMaskedEmail());
	}

	private static Rendered render(String kind, Instant at, AuthEmailRequest request, String code, String previous, String current) {
		var purpose = COPY.path("purposes").path(kind);
		var title = "Overload " + purpose.required("title").asString();
		var heading = purpose.required("heading").asString();
		var instruction = purpose.required("instruction").asString();
		var detailsHeading = purpose.required("details").asString();
		boolean notice = "CONTACT_CHANGED".equals(kind);
		var intro = new ArrayList<String>();
		if (notice) COPY.required("noticeIntro").forEach(line -> intro.add(line.asString()));
		else intro.add(copy("otpIntro"));
		intro.add(instruction);

		var values = new HashMap<String,String>();
		var text = new ArrayList<String>();
		text.add(heading);
		text.add("");
		text.addAll(intro);
		text.add("");
		if (notice) {
			values.put("previousEmail", escape(previous));
			values.put("currentEmail", escape(current));
			addCopy(values, "oldAddressNotice", "unexpectedChange");
			text.add("변경 전 이메일: " + previous);
			text.add("변경 후 이메일: " + current);
			text.add("");
			text.add(copy("oldAddressNotice"));
			text.add(copy("unexpectedChange"));
		} else {
			long minutes = OtpChallenges.VALIDITY.toMinutes();
			values.put("code", escape(code));
			values.put("minutes", Long.toString(minutes));
			addCopy(values, "expired", "unexpectedOtp", "keepPrivate");
			text.add("인증번호: " + code);
			text.add("발급 후 " + minutes + "분 동안 유효합니다.");
			text.add("");
			text.add(copy("expired"));
			text.add(copy("unexpectedOtp"));
			text.add(copy("keepPrivate"));
		}
		var body = fill(notice ? NOTICE : OTP, values);
		var moment = at.truncatedTo(ChronoUnit.SECONDS).atZone(KST);
		var time = DISPLAY_TIME.format(moment);
		var ip = known(request.ip());
		var agent = request.device();
		var device = agent == null || agent.type() == null ? UNKNOWN : switch (agent.type()) {
			case "DESKTOP" -> "PC";
			case "MOBILE" -> "모바일";
			case "TABLET" -> "태블릿";
			default -> UNKNOWN;
		};
		var platform = agent == null ? UNKNOWN : known(agent.os());
		String browser = UNKNOWN;
		if (agent != null && agent.browser() != null) {
			browser = "Edge".equals(agent.browser()) ? "Microsoft Edge" : agent.browser();
			if (agent.browserMajor() != null) browser += " " + agent.browserMajor();
		}

		values.put("previewComment", "");
		values.put("previewPolicy", "");
		values.put("label", notice ? "SECURITY NOTIFICATION" : "EMAIL VERIFICATION");
		values.put("wordmark", "cid:" + WORDMARK_ID);
		values.put("title", escape(title));
		values.put("heading", escape(heading));
		values.put("detailsHeading", escape(detailsHeading));
		values.put("intro", intro.stream().map(line -> "<p style=\"margin:0;\">" + escape(line) + "</p>")
				.collect(java.util.stream.Collectors.joining("\n                ")));
		values.put("body", body);
		values.put("dateTime", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(moment));
		values.put("time", escape(time));
		values.put("ip", escape(ip));
		values.put("device", escape(device));
		values.put("platform", escape(platform));
		values.put("browser", escape(browser));
		addCopy(values, "footerNotice", "footerNoReply", "slogan");
		text.addAll(java.util.List.of("", detailsHeading, "시간: " + time, "IP 주소: " + ip, "기기: " + device,
				"운영체제: " + platform, "브라우저: " + browser, "", copy("footerNotice"), copy("footerNoReply"),
				"", "© OVERLOAD", copy("slogan")));
		return new Rendered(title, fill(LAYOUT, values), String.join("\n", text));
	}

	private static String known(String value) { return value == null || value.isBlank() ? UNKNOWN : value; }

	private static String escape(String value) { return HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name()); }

	private static void addCopy(Map<String,String> values, String... keys) {
		for (var key : keys) values.put(key, escape(copy(key)));
	}

	private static String copy(String key) { return COPY.required(key).asString(); }

	private static String fill(String template, Map<String,String> values) {
		return SLOT.matcher(template).replaceAll(match -> Matcher.quoteReplacement(Objects.requireNonNull(values.get(match.group(1)))));
	}

	private static String resource(String name) { return new String(bytes(name), StandardCharsets.UTF_8); }

	private static byte[] bytes(String name) {
		try (var input = AuthEmailTemplate.class.getResourceAsStream("/auth-email/" + name)) {
			return Objects.requireNonNull(input, "Missing email resource: " + name).readAllBytes();
		} catch (IOException error) {
			throw new UncheckedIOException("Could not load email resource " + name, error);
		}
	}

	record Rendered(String subject, String html, String text) {
		@Override public String toString() { return "RenderedAuthEmail[redacted]"; }
	}
}
