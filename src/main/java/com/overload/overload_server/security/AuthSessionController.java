package com.overload.overload_server.security;

import com.overload.overload_server.account.AccountTiers;
import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuthSessionController {
	private final AuthDeviceSessions devices;
	private final AccountTiers tiers;

	AuthSessionController(AuthDeviceSessions devices, AccountTiers tiers) {
		this.devices = devices;
		this.tiers = tiers;
	}

	@GetMapping("/api/v1/auth/session")
	ResponseEntity<Map<String, Object>> session(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) {
		var user = principal.userId();
		var tier = tiers.forUser(user);
		if (!PublicDemoAccount.is(user)) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("userId", user, "tier", tier));
		var window = devices.demoWindow(request.getSession(false).getId());
		if (window == null) throw new SessionReauthentication.SessionChanged();
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(Map.of("userId", user, "tier", tier, "publicDemo", true, "deviceId", window.deviceId(),
                        "checkedAt", window.checkedAt(), "idleExpiresAt", window.idleExpiresAt(), "absoluteExpiresAt", window.absoluteExpiresAt()));
	}

    record DemoActivity(UUID deviceId) { }

    @PostMapping("/api/v1/auth/public-demo/activity")
    ResponseEntity<AuthDeviceSessions.DemoWindow> demoActivity(@AuthenticationPrincipal SessionPrincipal principal,
            HttpServletRequest request, @RequestBody DemoActivity activity) {
        if (!PublicDemoAccount.is(principal.userId()) || activity.deviceId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(devices.demoActivity(request.getSession(false).getId(), activity.deviceId()));
    }

	@GetMapping("/api/v1/auth/devices")
	ResponseEntity<AuthDeviceSessions.DeviceList> devices(@AuthenticationPrincipal SessionPrincipal principal,
			HttpServletRequest request) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(devices.list(principal.userId(), request.getSession(false).getId()));
	}

	@PatchMapping("/api/v1/auth/devices/current")
	ResponseEntity<Void> observeEnvironment(@AuthenticationPrincipal SessionPrincipal principal,
			HttpServletRequest request, @RequestBody AuthDeviceSessions.EnvironmentObservation body) {
		var value = body.executionEnvironment();
		if (!("BROWSER".equals(value) || "STANDALONE".equals(value)) || !request.getParameterMap().isEmpty()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		devices.observeEnvironment(principal.userId(), request.getSession(false).getId(),
				AuthDeviceSessions.ExecutionEnvironment.valueOf(value));
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	@ExceptionHandler(SessionReauthentication.SessionChanged.class)
	ResponseEntity<Map<String, String>> sessionChanged() {
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
				.body(Map.of("code", "AUTHENTICATION_REQUIRED"));
	}

	@PostMapping("/api/v1/auth/devices/logout")
	ResponseEntity<AuthDeviceSessions.Revocation> logout(@AuthenticationPrincipal SessionPrincipal principal,
			HttpServletRequest request, @RequestBody AuthDeviceSessions.Logout body) {
		if (body.scope() == null || body.scope() == AuthDeviceSessions.Scope.DEVICE && body.deviceId() == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		var session = request.getSession(false);
		var result = devices.revoke(principal.userId(), session.getId(), body);
		if (result.currentSessionRevoked()) {
			SecurityContextHolder.clearContext();
			session.invalidate();
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
	}

}
