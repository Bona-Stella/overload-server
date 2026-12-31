package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountTiers;
import com.overload.overload_server.auth.email.OtpClientAddress;
import com.overload.overload_server.auth.identity.IdentityChangeAuthorization;
import com.overload.overload_server.http.RequestIdFilter;
import com.overload.overload_server.security.SessionPrincipal;
import com.overload.overload_server.security.SessionReauthentication;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminAccess {
    private final JdbcTemplate jdbc;
    private final OtpClientAddress addresses;
    private final SessionReauthentication sessions;
    private final IdentityChangeAuthorization proof;
    private final String origin;
    private final TransactionTemplate separate;

    AdminAccess(JdbcTemplate jdbc, OtpClientAddress addresses, SessionReauthentication sessions,
                IdentityChangeAuthorization proof, PlatformTransactionManager manager,
                @Value("${OVERLOAD_ADMIN_ORIGIN:}") String origin) {
        this.jdbc = jdbc;
        this.addresses = addresses;
        this.sessions = sessions;
        this.proof = proof;
        this.origin = origin;
        if (!origin.isBlank()) {
            var uri=java.net.URI.create(origin);
            boolean loopback="127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
            if (uri.getHost()==null || uri.getRawUserInfo()!=null || !uri.getPath().isEmpty()
                || uri.getQuery()!=null || uri.getFragment()!=null
                || !("https".equals(uri.getScheme()) || loopback && "http".equals(uri.getScheme())))
                throw new IllegalArgumentException("OVERLOAD_ADMIN_ORIGIN must be an exact HTTPS origin or local loopback origin");
        }
        separate = new TransactionTemplate(manager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public enum Role { USER, ADMIN, SUPER_ADMIN }

    Role role(UUID actor) {
        if (AccountTiers.isTest(actor)) return Role.USER;
        return jdbc.query("""
            SELECT admin_role FROM users WHERE id=? AND NOT suspended AND NOT recovery_auth_locked
            """, (rs, n) -> Role.valueOf(rs.getString(1)), actor).stream().findFirst().orElse(Role.USER);
    }

    UUID actor(HttpServletRequest request, boolean superOnly) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof SessionPrincipal p))
            throw new AdminFailure(401, "AUTHENTICATION_REQUIRED");
        var role = role(p.userId());
        if (role == Role.USER || superOnly && role != Role.SUPER_ADMIN) throw new AdminFailure(403,"ACCESS_DENIED");
        if (request.getSession(false) == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM auth_device_sessions d JOIN spring_session s ON s.primary_id=d.spring_session_primary_id
                WHERE d.user_id=? AND d.admin_scope AND s.session_id=? AND s.expiry_time>?)
            """, Boolean.class, p.userId(), request.getSession(false).getId(), System.currentTimeMillis())))
            throw new AdminFailure(401,"AUTHENTICATION_REQUIRED");
        return p.userId();
    }

    UUID lockActor(HttpServletRequest request, boolean superOnly) {
        // One administrative mutation lane, before the account locks used by login and withdrawal.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(181840084)");
        UUID actor = actor(request, superOnly);
        jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, actor);
        actor(request, superOnly);
        return actor;
    }

    void recent(HttpServletRequest request, UUID actor) {
        proof.requireRecentEmailOwnership(sessions.capture(request, actor));
    }

    void record(HttpServletRequest request, UUID actor, UUID target, String action, String result,
                String reason, String before, String after) {
        var requestId = request.getAttribute(RequestIdFilter.ATTRIBUTE);
        jdbc.update("""
            INSERT INTO admin_activity(actor_id,target_id,client_address,action,result,request_id,reason,before_value,after_value)
            VALUES (?,?,CAST(? AS inet),?,?,?,?,?,?)
            """, actor, target, addresses.resolve(request), action, result,
            requestId instanceof UUID id ? id : UUID.randomUUID(), reason, before, after);
    }

    void failed(HttpServletRequest request, UUID actor, UUID target, String action, String result) {
        separate.executeWithoutResult(status -> record(request,actor,target,action,result,null,null,null));
    }

    public void recordLogin(HttpServletRequest request, UUID actor, String method) {
        record(request,actor,actor,"ADMIN_LOGIN","SUCCESS",null,null,method);
    }

    /** Only for an address that belongs to an active operator. Unknown addresses are never stored. */
    public void recordLoginFailure(HttpServletRequest request, UUID operator) {
        failed(request,operator,operator,"ADMIN_LOGIN","FAILED");
    }

    /** The session is already revoked. A storage failure must not turn a completed logout into an error. */
    public void recordLogout(HttpServletRequest request, UUID actor) {
        try {
            separate.executeWithoutResult(status -> record(request,actor,actor,"ADMIN_LOGOUT","SUCCESS",null,null,null));
        } catch (RuntimeException unavailable) {
            com.overload.overload_server.observability.OperationalLog.failure("admin","admin.logout.audit_failed","ADMIN_UNAVAILABLE",unavailable,org.slf4j.event.Level.WARN);
        }
    }

    public OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) { return !AdminScope.isAdmin(request); }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws IOException, ServletException {
                response.setHeader("Cache-Control", "no-store");
                response.setHeader("Referrer-Policy", "no-referrer");
                var submittedOrigin = request.getHeader("Origin");
                boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
                if (origin.isBlank() || !java.net.URI.create(origin).getRawAuthority().equals(request.getHeader("Host")) || (!read && !origin.equals(submittedOrigin))
                        || (submittedOrigin != null && !origin.equals(submittedOrigin))
                        || "cross-site".equals(request.getHeader("Sec-Fetch-Site")) && !request.getServletPath().equals(AdminScope.PREFIX+"/auth/google/callback")) {
                    denyRequest(request,response,403,"ACCESS_DENIED");
                    return;
                }
                String path = request.getServletPath();
                if (!path.equals(AdminScope.PREFIX + "/auth/csrf")
                        && !path.equals(AdminScope.PREFIX+"/auth/options")
                        && !path.equals(AdminScope.PREFIX+"/auth/google/admin-google")
                        && !path.equals(AdminScope.PREFIX+"/auth/google/callback")
                        && !path.equals(AdminScope.PREFIX + "/auth/email-otp/request")
                        && !path.equals(AdminScope.PREFIX + "/auth/email-otp/verify")) {
                    try { actor(request, false); }
                    catch (AdminFailure failure) { denyRequest(request,response,failure.status(),failure.code()); return; }
                }
                chain.doFilter(request,response);
            }
        };
    }

    private void denyRequest(HttpServletRequest request,HttpServletResponse response,int status,String code) throws IOException {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication!=null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
            try { failed(request,principal.userId(),null,"ADMIN_ACCESS","DENIED"); }
            catch (RuntimeException unavailable) { reject(response,503,"ADMIN_UNAVAILABLE"); return; }
        }
        reject(response,status,code);
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
