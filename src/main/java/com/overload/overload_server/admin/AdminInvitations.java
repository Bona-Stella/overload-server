package com.overload.overload_server.admin;

import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.auth.email.EmailProtection;
import com.overload.overload_server.auth.email.OtpEmailSender;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.util.*;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminInvitations {
    private final JdbcTemplate jdbc;
    private final AdminAccess access;
    private final EmailProtection emails;
    private final OtpEmailSender sender;
    private final TransactionTemplate transaction;
    private final String signupUrl;

    AdminInvitations(JdbcTemplate jdbc,AdminAccess access,EmailProtection emails,OtpEmailSender sender,
                     PlatformTransactionManager manager,@Value("${OVERLOAD_ADMIN_SIGNUP_URL:}") String signupUrl) {
        this.jdbc=jdbc;this.access=access;this.emails=emails;this.sender=sender;this.signupUrl=signupUrl;
        this.transaction=new TransactionTemplate(manager);
    }

    record Invitation(UUID requestId,String email) {
        @Override public String toString() { return "Invitation[redacted]"; }
    }

    Map<String,Object> invite(HttpServletRequest request,Invitation invitation) {
        if (invitation.requestId()==null || invitation.email()==null || invitation.email().length()>254)
            throw new AdminFailure(400,"INVALID_REQUEST");
        String email;
        try { email=VerifiedIdentity.email(invitation.email()).subject(); }
        catch (IllegalArgumentException invalid) { throw new AdminFailure(400,"INVALID_REQUEST"); }
        URI destination=URI.create(signupUrl);
        boolean loopback="127.0.0.1".equals(destination.getHost()) || "localhost".equals(destination.getHost());
        if (signupUrl.isBlank() || destination.getHost()==null || destination.getUserInfo()!=null
            || !("https".equals(destination.getScheme()) || loopback && "http".equals(destination.getScheme())) || !sender.ready())
            throw new AdminFailure(503,"INVITATION_UNAVAILABLE");
        String lookup=emails.lookup(email);
        var id=invitation.requestId();
        UUID authorizedActor=access.actor(request,false);
        String state=transaction.execute(status->{
            UUID actor=access.lockActor(request,false);
            var old=jdbc.queryForList("SELECT email_lookup,actor_id,result FROM admin_invitation WHERE request_id=?",id);
            if (!old.isEmpty()) {
                if (!lookup.equals(old.getFirst().get("email_lookup")) || !actor.equals(old.getFirst().get("actor_id"))) AdminUsers.conflict();
                return String.valueOf(old.getFirst().get("result"));
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM auth_identities WHERE provider='email' AND subject=?
                    UNION ALL SELECT 1 FROM user_reauthentication_emails WHERE email_lookup=?)
                """,Boolean.class,lookup,lookup))) throw new AdminFailure(409,"ALREADY_REGISTERED");
            if (jdbc.queryForObject("""
                SELECT count(*) FROM admin_invitation WHERE created_at>statement_timestamp()-interval '1 day'
                AND (email_lookup=? OR actor_id=?)
                """,Long.class,lookup,actor)>=20
                || Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM admin_invitation WHERE email_lookup=? AND created_at>statement_timestamp()-interval '1 hour')",Boolean.class,lookup)))
                throw new AdminFailure(429,"INVITATION_LIMIT");
            jdbc.update("INSERT INTO admin_invitation(request_id,actor_id,email_lookup,result) VALUES (?,?,?,'PENDING')",id,actor,lookup);
            access.record(request,actor,null,"USER_INVITE","ACCEPTED",null,null,null);
            return "NEW";
        });
        if (!"NEW".equals(state)) return Map.of("requestId",id,"result",state);
        // An unresolved PENDING record is retained if the process or provider response is lost.
        try { sender.sendInvitation(id,email,signupUrl); }
        catch (RuntimeException uncertain) { throw new AdminFailure(503,"INVITATION_UNCONFIRMED"); }
        transaction.executeWithoutResult(status->{
            jdbc.update("UPDATE admin_invitation SET result='ACCEPTED' WHERE request_id=?",id);
            access.record(request,authorizedActor,null,"USER_INVITE","SUCCESS",null,null,null);
        });
        return Map.of("requestId",id,"result","ACCEPTED");
    }
}
