package com.overload.overload_server.account;

import com.overload.overload_server.auth.identity.IdentityChangeFailure;
import com.overload.overload_server.security.ReauthenticationSessionRepository.EmailProofRequired;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.security.SessionReauthentication;
import com.overload.overload_server.workout.WorkoutReadErrors.Body;
import com.overload.overload_server.workout.WorkoutWriteFailure;
import jakarta.servlet.http.HttpServletRequest;
import com.overload.overload_server.observability.OperationalLog;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.DATA_GENERATION_MISMATCH;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AccountWithdrawalController {
	private final AccountWithdrawalService service;
	private final SessionReauthentication sessions;

	AccountWithdrawalController(AccountWithdrawalService service, SessionReauthentication sessions) {
		this.service = service;
		this.sessions = sessions;
	}

	@DeleteMapping("/api/v1/account")
	ResponseEntity<?> withdraw(@AuthenticationPrincipal SessionPrincipal principal,
			@RequestBody JsonNode body, HttpServletRequest request) {
		var owner = body.get("expectedUserId");
		var generation = body.get("expectedDataGeneration");
		if (request.getQueryString() != null || !body.isObject() || body.size() != 2
				|| owner == null || !owner.isString() || generation == null || !generation.isString()
				|| !generation.asString().matches("0|[1-9][0-9]{0,18}")) {
			return error(400, "INVALID_REQUEST");
		}
		long expectedGeneration;
		UUID expectedOwner;
		try {
			expectedOwner = UUID.fromString(owner.asString());
			if (!expectedOwner.toString().equals(owner.asString())) return error(400, "INVALID_REQUEST");
			expectedGeneration = Long.parseLong(generation.asString());
		} catch (IllegalArgumentException malformed) {
			return error(400, "INVALID_REQUEST");
		}
		if (!principal.userId().equals(expectedOwner)) return error(409, "ACCOUNT_MISMATCH");

		service.withdraw(sessions.capture(request, principal.userId()), expectedGeneration);
		SecurityContextHolder.clearContext();
		try {
			// Spring Session clears the request wrapper before its idempotent store delete and expires the cookie.
			request.getSession(false).invalidate();
		} catch (DataAccessException | TransactionException unavailable) {
			OperationalLog.failure("account", "account.withdrawal.session_cleanup_failed", "SESSION_CLEANUP", unavailable, org.slf4j.event.Level.WARN);
		}
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Body> invalid() {
		return error(400, "INVALID_REQUEST");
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

	@ExceptionHandler(WorkoutWriteFailure.class)
	ResponseEntity<Body> generationMismatch() {
		return error(409, DATA_GENERATION_MISMATCH.name());
	}

	@ExceptionHandler({DataAccessException.class, TransactionException.class})
	ResponseEntity<Body> unavailable(RuntimeException failure) {
		OperationalLog.failure("account", "account.withdrawal.failed", "ACCOUNT_WITHDRAWAL_UNAVAILABLE", failure, org.slf4j.event.Level.WARN);
		return error(503, "ACCOUNT_WITHDRAWAL_UNAVAILABLE");
	}

	private static ResponseEntity<Body> error(int status, String code) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Body(code));
	}
}
