package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.security.SessionReauthentication;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/** Credential ownership writes only. Never provisions users or sends email. */
@Service
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class EmailIdentityService {
    private final JdbcTemplate jdbc;
    private final AccountProvisioningService accounts;
    private final TransactionTemplate transaction;
    private final com.overload.overload_server.auth.identity.IdentityChangeAuthorization authorization;
    private final SessionReauthentication sessions;
    private final com.overload.overload_server.auth.identity.LoginAvailability availability;

    public EmailIdentityService(JdbcTemplate jdbc, PlatformTransactionManager manager,
            com.overload.overload_server.auth.identity.IdentityChangeAuthorization authorization, SessionReauthentication sessions,
            com.overload.overload_server.auth.identity.LoginAvailability availability, AccountProvisioningService accounts) {
        this.jdbc=jdbc; this.transaction=new TransactionTemplate(manager); this.authorization=authorization; this.sessions=sessions;
        this.transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.availability=availability;
        this.accounts=accounts;
    }

    public Linked link(UUID user, HttpServletRequest request) {
        var snapshot=sessions.capture(request,user);
        return transaction.execute(status->{
            long generation = accounts.lockLoginGeneration();
            var contact=authorize(snapshot);
            var existing = emailCredentials(user);
            var linked = existing.stream().filter(credential -> contact.lookup().equals(credential.lookup())).findFirst();
            if (linked.isPresent()) return new Linked(linked.get().id(), false);
            if (!existing.isEmpty()) throw new OtpFailure(409, "EMAIL_REPLACEMENT_REQUIRED");
            return insert(user, contact, generation);
        });
    }

    public void unlink(UUID user, UUID identity, HttpServletRequest request) {
        if(identity==null){throw new OtpFailure(400,"INVALID_REQUEST");}
        var snapshot=sessions.capture(request,user);
        transaction.executeWithoutResult(status->{
            authorize(snapshot);
            var owned=jdbc.query("SELECT id,provider FROM auth_identities WHERE user_id=? ORDER BY id",
                    (row,index)->new Credential(row.getObject(1,UUID.class),row.getString(2)),user);
            if(owned.stream().noneMatch(value->identity.equals(value.id())&&value.provider().equals("email"))){
                throw new OtpFailure(404,"IDENTITY_NOT_FOUND");
            }
            if(owned.stream().noneMatch(value->!value.id().equals(identity)
                    && availability.usable(value.provider()))){
                throw new OtpFailure(409,"LAST_LOGIN_IDENTITY");
            }
            remove(user, identity);
        });
    }

    public void replace(UUID user, UUID identity, UUID contactVersion, HttpServletRequest request) {
        if (identity == null || contactVersion == null) throw new OtpFailure(400, "INVALID_REQUEST");
        var snapshot = sessions.capture(request, user);
        transaction.executeWithoutResult(status -> {
            long generation = accounts.advanceLoginGeneration();
            var contact = authorize(snapshot);
            if (!contact.proofId().equals(contactVersion)) throw new OtpFailure(409, "CONTACT_CHANGED");
            var existing = emailCredentials(user);
            if (existing.size() > 1) throw new OtpFailure(409, "IDENTITY_AMBIGUOUS");
            if (existing.isEmpty() || !identity.equals(existing.getFirst().id())) throw new OtpFailure(404, "IDENTITY_NOT_FOUND");
            if (existing.getFirst().lookup().equals(contact.lookup())) throw new OtpFailure(409, "EMAIL_UNCHANGED");
            if (!availability.usable("email")) throw new OtpFailure(503, "EMAIL_LOGIN_UNAVAILABLE");
            insert(user, contact, generation);
            remove(user, identity);
        });
    }

    private java.util.List<EmailCredential> emailCredentials(UUID user) {
        return jdbc.query("""
                SELECT id,subject FROM auth_identities WHERE user_id=? AND provider='email' AND issuer='overload:email'
                """, (row,index) -> new EmailCredential(row.getObject(1, UUID.class), row.getString(2)), user);
    }

    private Linked insert(UUID user, ReauthenticationEmails.Contact contact, long generation) {
        var id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO auth_identities(id,user_id,provider,issuer,subject,login_generation,email_ciphertext)
                VALUES (?,?,'email','overload:email',?,?,?)
                ON CONFLICT ON CONSTRAINT auth_identities_credential_unique DO NOTHING
                """, id, user, contact.lookup(), generation, contact.ciphertext());
        var rows = jdbc.query("SELECT id,user_id FROM auth_identities WHERE provider='email' AND issuer='overload:email' AND subject=?",
                (row,index) -> new Owner(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), contact.lookup());
        if (rows.size() != 1) throw new org.springframework.dao.DataAccessResourceFailureException("Identity write could not be confirmed");
        var owner = rows.getFirst();
        if (!owner.user().equals(user)) throw new OtpFailure(409, "IDENTITY_ALREADY_OWNED");
        if (inserted != 1 || !owner.id().equals(id)) throw new SessionReauthentication.SessionChanged();
        return new Linked(id, true);
    }

    private void remove(UUID user, UUID identity) {
        // Keep historical V5 references when the credential goes away.
        jdbc.update("""
                UPDATE email_otp_challenges SET retired_reauth_identity_id=reauth_identity_id,reauth_identity_id=NULL
                WHERE purpose='REAUTH' AND reauth_user_id=? AND reauth_identity_id=? AND reauth_contact_id IS NULL
                """, user, identity);
        if (jdbc.update("DELETE FROM auth_identities WHERE user_id=? AND id=? AND provider='email'", user, identity) != 1) {
            throw new SessionReauthentication.SessionChanged();
        }
        if (!jdbc.queryForList("SELECT id FROM auth_identities WHERE user_id=? AND id=?", UUID.class, user, identity).isEmpty()) {
            throw new org.springframework.dao.DataAccessResourceFailureException("Identity removal could not be confirmed");
        }
    }

    private ReauthenticationEmails.Contact authorize(SessionReauthentication.Snapshot snapshot) {
        return authorization.authorize(snapshot,null).contact();
    }

    public record Linked(UUID identityId,boolean created) { }
    private record Owner(UUID id,UUID user) { }
    private record Credential(UUID id,String provider) { }
    private record EmailCredential(UUID id, String lookup) { }
}
