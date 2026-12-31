package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.*;
import com.overload.overload_server.security.VerifiedSessionLogin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** An OIDC callback can establish an existing login, create a complete member or leave an anonymous attempt. */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/auth/google/signup")
public class GoogleSignup {
    private final AccountProvisioningService accounts;
    private final VerifiedSessionLogin sessions;
    private final EmailProtection protection;
    private final OtpChallenges otp;
    private final OtpClientAddress address;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    GoogleSignup(AccountProvisioningService accounts, VerifiedSessionLogin sessions, EmailProtection protection,
                 EmailOtpService email, OtpClientAddress address, JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.protection = protection;
        this.otp = email.challenges();
        this.address = address;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.clock = clock;
    }

    public Account begin(HttpServletRequest request, OidcIdToken token, VerifiedIdentity google, UUID device,
                         long generation, SignupDocuments.Presented documents) {
        var known = transaction.execute(status -> accounts.existing(google,generation));
        if (known.isPresent()) return known.get();
        if (documents == null || !documents.versions().current()) throw new AccountProvisioningService.SignupDocumentsRequired();
        var email = authoritative(token);
        // The consumed OAuth browser session has been invalidated. Save only the new anonymous session id.
        var session = request.getSession().getId();
        try {
            return transaction.execute(status -> {
                if (accounts.lockLoginGeneration() != generation) throw invalid();
                var winner = accounts.existing(google,generation);
                if (winner.isPresent()) return winner.get();
                var owner = email == null ? null : accounts.existing(email,generation).orElse(null);
                if (email != null && owner == null) return accounts.joinGoogle(google,email,generation,documents,null);
                if (owner != null && (AccountTiers.isTest(owner.id()) || hasGoogle(owner.id())))
                    throw new AccountProvisioningService.LoginAttemptSuperseded();
                String lookup = email == null ? null : protection.lookup(email.subject());
                int inserted = jdbc.update("""
                        INSERT INTO google_signup_attempts(id,session_primary_id,subject,device_id,login_generation,
                             terms_version,privacy_version,presented_at,expires_at,email_lookup,email_ciphertext,owner_id,explicit_link)
                        SELECT ?,primary_id,?,?,?,?,?,?,?,?,?,?,? FROM spring_session
                        WHERE session_id=? AND principal_name IS NULL
                        """, UUID.randomUUID(),google.subject(),device,generation,documents.versions().termsVersion(),
                        documents.versions().privacyNoticeVersion(),Timestamp.from(documents.presentedAt()),
                        Timestamp.from(clock.instant().plusSeconds(600)),lookup,
                        email == null ? null : protection.encrypt(email.subject(),lookup),owner == null ? null : owner.id(),
                        owner != null,session);
                if (inserted != 1) throw invalid();
                return null;
            });
        } catch (AccountProvisioningService.LoginAttemptSuperseded race) {
            return transaction.execute(status -> accounts.existing(google,generation).orElseThrow(() -> race));
        }
    }

    static VerifiedIdentity authoritative(OidcIdToken token) {
        if (!Boolean.TRUE.equals(token.getEmailVerified()) || token.getEmail() == null) return null;
        try {
            var email = VerifiedIdentity.email(token.getEmail());
            String hd = token.getClaimAsString("hd");
            return email.subject().length() <= 254 && (email.subject().endsWith("@gmail.com") || hd != null && !hd.isBlank())
                    ? email : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    @GetMapping
    ResponseEntity<?> current(HttpServletRequest request) {
        var attempt = read(browser(request),null,false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                "attemptId",attempt.id(), "link",attempt.link(), "maskedEmail",
                attempt.email() == null ? "" : ReauthenticationEmails.mask(attempt.email())));
    }

    @PostMapping("/cancel")
    ResponseEntity<Void> cancel(HttpServletRequest request, @RequestBody Intent body) {
        String session = browser(request);
        jdbc.update("""
                DELETE FROM google_signup_attempts a USING spring_session s
                WHERE a.id=? AND s.primary_id=a.session_primary_id AND s.session_id=? AND s.principal_name IS NULL
                """,body.attemptId(),session);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/request")
    ResponseEntity<?> request(HttpServletRequest request, @RequestBody Intent body) {
        String session = browser(request);
        if (body.attemptId() == null || !Boolean.TRUE.equals(body.allowLink())) throw invalid();
        var attempt = transaction.execute(status -> {
            accounts.lockLoginGeneration();
            var current = read(session,body.attemptId(),true);
            if (current.email() != null) {
                if (body.email() != null && !current.email().equals(EmailOtpService.normalizeEmail(body.email()))) throw invalid();
                return current;
            }
            String email = EmailOtpService.normalizeEmail(body.email());
            if (InternalTestAccount.EMAIL.equalsIgnoreCase(email) || PublicDemoAccount.EMAIL.equalsIgnoreCase(email)) throw invalid();
            String lookup = protection.lookup(email);
            var owner = jdbc.queryForList("SELECT user_id FROM auth_identities WHERE provider='email' AND subject=?",
                    UUID.class,lookup).stream().findFirst().orElse(null);
            jdbc.update("UPDATE google_signup_attempts SET email_lookup=?,email_ciphertext=?,owner_id=? WHERE id=?",
                    lookup,protection.encrypt(email,lookup),owner,current.id());
            return read(session,body.attemptId(),true);
        });
        var challenge = otp.request(context(attempt,session),AuthEmailRequest.from(request,address.resolve(request)),
                () -> validate(session,attempt),attempt::email);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new EmailOtpService.LoginChallenge(challenge).response());
    }

    @PostMapping("/verify")
    ResponseEntity<Void> verify(HttpServletRequest request, HttpServletResponse response, @RequestBody Verification body) {
        String session = browser(request);
        if (body.attemptId() == null) throw invalid();
        var attempt = read(session,body.attemptId(),false);
        if (attempt.email() == null) throw invalid();
        var google = VerifiedIdentity.google(VerifiedIdentity.GOOGLE_ISSUER,attempt.subject());
        var email = VerifiedIdentity.email(attempt.email());
        try {
            var account = otp.consume(context(attempt,session),body.challengeId(),body.code(),address.resolve(request),
                    () -> validate(session,attempt), (now,generation) -> {
                        if (generation != attempt.generation()) throw invalid();
                        var result = accounts.joinGoogle(google,email,generation,attempt.documents(),attempt.owner());
                        if (jdbc.update("DELETE FROM google_signup_attempts WHERE id=? AND expires_at>?",
                                attempt.id(),Timestamp.from(clock.instant())) != 1) throw invalid();
                        return result;
                    });
            sessions.establish(request,response,account.id(),attempt.device(),null,() -> {
                accounts.requireCurrentGoogleLogin(account.id(),google,attempt.generation());
                accounts.requireCurrentEmailLogin(account.id(),protection.lookup(email.subject()),attempt.generation());
            });
        } catch (AccountProvisioningService.AccountSuspended suspended) {
            throw new OtpFailure(suspended);
        } catch (AccountProvisioningService.LoginAttemptSuperseded changed) {
            throw invalid();
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private OtpChallenges.Context context(Attempt attempt,String session) {
        var binding = OtpCrypto.identifier("google-signup",session + ":" + attempt.id() + ":" + attempt.owner());
        return otp.context(OtpPurpose.LOGIN,protection.lookup(attempt.email()),binding,null,null,null,false);
    }

    private void validate(String session,Attempt expected) {
        if (accounts.lockLoginGeneration() != expected.generation()
                || !expected.equals(read(session,expected.id(),true))) throw invalid();
    }

    private Attempt read(String session,UUID id,boolean lock) {
        var result = jdbc.query("""
                SELECT a.* FROM google_signup_attempts a JOIN spring_session s ON s.primary_id=a.session_primary_id
                WHERE s.session_id=? AND s.principal_name IS NULL AND s.expiry_time>? AND a.expires_at>?
                """ + (lock ? " FOR UPDATE OF a FOR KEY SHARE OF s" : ""), (r,n) -> new Attempt(
                r.getObject("id",UUID.class),r.getString("subject"),r.getObject("device_id",UUID.class),
                r.getLong("login_generation"),new SignupDocuments.Presented(new SignupDocuments(
                    r.getString("terms_version"),r.getString("privacy_version")),r.getTimestamp("presented_at").toInstant()),
                r.getString("email_lookup") == null ? null : protection.decrypt(r.getBytes("email_ciphertext"),r.getString("email_lookup")),
                r.getObject("owner_id",UUID.class),r.getBoolean("explicit_link")),
                session,System.currentTimeMillis(),Timestamp.from(clock.instant()));
        return result.stream().filter(a -> id == null || Objects.equals(id,a.id())).findFirst().orElseThrow(GoogleSignup::invalid);
    }

    private boolean hasGoogle(UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM auth_identities WHERE user_id=? AND provider='google')",Boolean.class,user));
    }

    private static String browser(HttpServletRequest request) {
        EmailOtpController.requireAnonymous();
        if (request.getSession(false) == null || !request.getParameterMap().isEmpty()) throw invalid();
        return request.getSession(false).getId();
    }

    private static OtpFailure invalid() { return new OtpFailure(409,"GOOGLE_SIGNUP_EXPIRED"); }

    private record Attempt(UUID id,String subject,UUID device,long generation,SignupDocuments.Presented documents,
                           String email,UUID owner,boolean link) {
        @Override public String toString() { return "GoogleSignup[redacted]"; }
    }
    public record Intent(UUID attemptId,String email,Boolean allowLink) {
        @Override public String toString() { return "GoogleIntent[redacted]"; }
    }
    public record Verification(UUID attemptId,UUID challengeId,String code) {
        @Override public String toString() { return "GoogleVerification[redacted]"; }
    }
}
