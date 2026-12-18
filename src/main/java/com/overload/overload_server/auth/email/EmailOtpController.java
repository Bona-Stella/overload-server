package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.SignupDocuments;
import com.overload.overload_server.security.VerifiedSessionLogin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class EmailOtpController {

	static final String BROWSER_NONCE = EmailOtpController.class.getName() + ".browserNonce";
	private final EmailOtpService otp;
	private final VerifiedSessionLogin sessions;
	private final OtpClientAddress clientAddress;
	private final com.overload.overload_server.auth.identity.LoginAvailability availability;

	EmailOtpController(EmailOtpService otp, VerifiedSessionLogin sessions,
			com.overload.overload_server.auth.identity.LoginAvailability availability, OtpClientAddress clientAddress) {
		this.otp = otp;
		this.sessions = sessions;
		this.availability=availability;
		this.clientAddress=clientAddress;
	}

	@PostMapping({"/api/v1/auth/email-otp/request", "/api/v1/admin/auth/email-otp/request"})
	ResponseEntity<Map<String, Object>> request(@RequestBody Request body, HttpServletRequest request) {
		requireEnabled();
		requireAnonymous();
		var admin = com.overload.overload_server.admin.AdminScope.isAdmin(request);
        if (admin) otp.requireAdminLogin(body.email());
        var documents = body.signupDocuments();
        if (admin && documents != null) throw new OtpFailure(400, "INVALID_REQUEST");
		if (documents != null && !documents.current()) throw new OtpFailure(409, "SIGNUP_DOCUMENTS_REQUIRED");
		var presented = documents == null ? null : documents.presentedNow();
		var browser = request.getSession();
		var challenge = otp.requestLogin(body.email(), AuthEmailRequest.from(request, clientAddress.resolve(request)), browserNonce(browser));
		if (presented != null) browser.setAttribute(SignupDocuments.ATTEMPT_ATTRIBUTE + ":" + challenge.challengeId(), presented);
		return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
				.body(challenge.response());
	}

	@PostMapping({"/api/v1/auth/email-otp/verify", "/api/v1/admin/auth/email-otp/verify"})
	ResponseEntity<Void> verify(@RequestBody Verification body, HttpServletRequest request, HttpServletResponse response) {
		requireEnabled();
		requireAnonymous();
		if (body.deviceId() == null) throw new OtpFailure(400, "INVALID_REQUEST");
		var browser = request.getSession();
		var presented = browser.getAttribute(SignupDocuments.ATTEMPT_ATTRIBUTE + ":" + body.challengeId());
		var documents = presented instanceof SignupDocuments.Presented attempt ? attempt : null;
		var admin = com.overload.overload_server.admin.AdminScope.isAdmin(request);
        if (admin) otp.requireAdminLogin(body.email());
        var verified = otp.verifyLogin(body.email(), body.challengeId(), body.code(), clientAddress.resolve(request),
				browserNonce(browser), browser.getId(), documents);
		try {
			var owner = verified.account().id();
			sessions.establish(request, response, owner, body.deviceId(),
					verified.proof(), () -> otp.requireCurrentLogin(verified));
		} catch (RuntimeException exception) {
			if (exception.getCause() instanceof com.overload.overload_server.account.AccountProvisioningService.LoginAttemptSuperseded) {
				throw new OtpFailure(401, "OTP_INVALID");
			}
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		}
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}
	@PostMapping("/api/v1/auth/public-demo/login")
	ResponseEntity<Void> publicDemo(@RequestBody Request body, HttpServletRequest request, HttpServletResponse response) {
		requireAnonymous();
		long generation = otp.authorizePublicDemo(body.email(), clientAddress.resolve(request), clientAddress.fromTrustedProxy(request));
		try {
			sessions.establish(request, response, PublicDemoAccount.ID, UUID.randomUUID(), null,
					() -> otp.requireCurrentPublicDemo(generation));
		} catch (IllegalStateException unavailable) {
			throw new OtpFailure(503, "PUBLIC_DEMO_UNAVAILABLE");
		}
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	private void requireEnabled(){if(!availability.emailEnabled()){throw new OtpFailure(503,"EMAIL_LOGIN_UNAVAILABLE");}}

	private static void requireAnonymous() {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken)) {
			throw new OtpFailure(409, "LOGOUT_REQUIRED");
		}
	}

	private static String browserNonce(HttpSession session) {
		synchronized (session) {
			var nonce = session.getAttribute(BROWSER_NONCE);
			if (!(nonce instanceof String)) {
				nonce = UUID.randomUUID().toString();
				session.setAttribute(BROWSER_NONCE, nonce);
			}
			return (String) nonce;
		}
	}

	public record Request(String email, SignupDocuments signupDocuments) {
		@Override public String toString() { return "OtpRequest[redacted]"; }
	}

	public record Verification(String email, UUID challengeId, String code, UUID deviceId) {
		@Override public String toString() { return "OtpVerification[redacted]"; }
	}

}
