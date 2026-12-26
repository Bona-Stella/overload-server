package com.overload.overload_server.auth.email;

import com.overload.overload_server.observability.OperationalLog;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice(assignableTypes = {EmailOtpController.class, EmailReauthenticationController.class,GoogleSignup.class,com.overload.overload_server.auth.identity.GoogleIdentityController.class})
public class EmailOtpErrors {

	@ExceptionHandler(OtpFailure.class)
	ResponseEntity<Map<String, Object>> failure(OtpFailure failure) {
		var builder = ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore());
		if (failure.retryAfter > 0) {
			builder.header("Retry-After", Long.toString(failure.retryAfter));
		}
		var body = new java.util.HashMap<String, Object>(Map.of("code", failure.code));
		if (failure.requestWait != null) body.put("requestWait", failure.requestWait);
		if (failure.reason != null) body.put("reason", failure.reason);
		return builder.body(body);
	}

	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<Map<String, Object>> databaseUnavailable(jakarta.servlet.http.HttpServletRequest request, DataAccessException error) {
		var path = request.getServletPath();
		String code = path.equals("/api/v1/auth/public-demo/login") ? "PUBLIC_DEMO_UNAVAILABLE"
				: path.startsWith("/api/v1/auth/identities/") ? "IDENTITY_CHANGE_UNAVAILABLE" : "OTP_UNAVAILABLE";
		OperationalLog.failure("auth", "auth.storage.failed", code, error, org.slf4j.event.Level.WARN);
		return failure(new OtpFailure(503, code));
	}
	@ExceptionHandler(com.overload.overload_server.auth.identity.IdentityChangeFailure.class)
	ResponseEntity<Map<String,Object>> identityChange(com.overload.overload_server.auth.identity.IdentityChangeFailure failure){return failure(new OtpFailure(failure.status,failure.code));}

	@ExceptionHandler(com.overload.overload_server.security.ReauthenticationSessionRepository.EmailProofRequired.class)
	ResponseEntity<Map<String,Object>> emailProofRequired(){return failure(new OtpFailure(403,"EMAIL_OWNERSHIP_PROOF_REQUIRED"));}

	@ExceptionHandler(com.overload.overload_server.security.SessionReauthentication.SessionChanged.class)
	ResponseEntity<Map<String, Object>> sessionChanged() {
		return failure(new OtpFailure(401, "AUTHENTICATION_REQUIRED"));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Map<String, Object>> invalidRequest() {
		return failure(new OtpFailure(400, "INVALID_REQUEST"));
	}

}
