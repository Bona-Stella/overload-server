package com.overload.overload_server.account;

import com.overload.overload_server.auth.identity.IdentityChangeFailure;
import com.overload.overload_server.security.ReauthenticationSessionRepository.EmailProofRequired;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.security.SessionReauthentication;
import com.overload.overload_server.workout.WorkoutReadErrors.Body;
import com.overload.overload_server.workout.WorkoutWriteFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.INVALID_REQUEST;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WorkoutResetController {
	private final WorkoutResetService service;
	private final SessionReauthentication sessions;

	WorkoutResetController(WorkoutResetService service, SessionReauthentication sessions) {
		this.service = service;
		this.sessions = sessions;
	}

	@PostMapping("/api/v1/account/workout-reset")
	ResponseEntity<ResetResult> reset(@AuthenticationPrincipal SessionPrincipal principal,
			@RequestBody JsonNode body, HttpServletRequest request) {
		var value = body.get("expectedDataGeneration");
		if (request.getQueryString() != null || !body.isObject() || body.size() != 1
				|| value == null || !value.isString() || !value.asString().matches("0|[1-9][0-9]{0,18}")) {
			throw new WorkoutWriteFailure(INVALID_REQUEST);
		}
		long expected;
		try {
			expected = Long.parseLong(value.asString());
		} catch (NumberFormatException outOfRange) {
			throw new WorkoutWriteFailure(INVALID_REQUEST);
		}
		long generation = service.reset(sessions.capture(request, principal.userId()), expected);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ResetResult(Long.toString(generation)));
	}

	@ExceptionHandler(EmailProofRequired.class)
	ResponseEntity<Body> emailProofRequired() {
		return error(403, "EMAIL_OWNERSHIP_PROOF_REQUIRED");
	}

	@ExceptionHandler(SessionReauthentication.SessionChanged.class)
	ResponseEntity<Body> sessionChanged() {
		return error(401, "AUTHENTICATION_REQUIRED");
	}

	@ExceptionHandler(IdentityChangeFailure.class)
	ResponseEntity<Body> contactRequired(IdentityChangeFailure failure) {
		return error(failure.status, failure.code);
	}

	private static ResponseEntity<Body> error(int status, String code) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Body(code));
	}

	record ResetResult(String dataGeneration) { }
}
