package com.overload.overload_server.security;

import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.auth.email.EmailProtection;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.UUID;

@RestController
@Profile("private-review")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class PrivateReviewLoginController {
    private final AccountProvisioningService accounts;
    private final EmailProtection emails;
    private final VerifiedSessionLogin sessions;

    PrivateReviewLoginController(AccountProvisioningService accounts, EmailProtection emails, VerifiedSessionLogin sessions) {
        this.accounts = accounts;
        this.emails = emails;
        this.sessions = sessions;
    }

    @PostMapping(PrivateReviewAccess.LOGIN_PATH)
    ResponseEntity<Void> login(@RequestBody Login body, @AuthenticationPrincipal SessionPrincipal current,
                               HttpServletRequest request, HttpServletResponse response) {
        if (current != null) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (body.deviceId() == null || body.email() == null || body.email().length() > 254) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var email = body.email().strip().toLowerCase(Locale.ROOT);
        if (!email.equals(request.getAttribute(PrivateReviewAccess.EMAIL_ATTRIBUTE))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var owner = PrivateReviewAccess.OWNERS.get(email);
        var generation = accounts.loginGeneration();
        try {
            accounts.confirmExistingLogin(VerifiedIdentity.email(email), generation, owner);
        } catch (AccountProvisioningService.LoginAttemptSuperseded changed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var device = PublicDemoAccount.is(owner) ? UUID.randomUUID() : body.deviceId();
        try {
            sessions.establish(request, response, owner, device, null,
                    () -> accounts.requireCurrentEmailLogin(owner, emails.lookup(email), generation));
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record Login(String email, UUID deviceId) { }
}

