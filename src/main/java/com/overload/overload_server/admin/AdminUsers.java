package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountTiers;
import com.overload.overload_server.account.AccountWithdrawalService;
import com.overload.overload_server.account.AccountProvisioningService;


import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.auth.email.EmailProtection;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;


@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminUsers {
    private static final String TIER = """
            CASE WHEN u.id IN ('3c395d21-a451-47af-88fe-6951aaa4c5d7','19ba717d-5187-4386-bdaa-89945b66be68')
                THEN 'TEST' WHEN v.user_id IS NOT NULL THEN 'PLUS' ELSE 'FREE' END
            """;
    private static final String SELECT = """
            SELECT u.id, u.nickname, u.created_at AS "createdAt", u.admin_role AS role,
                u.admin_version AS version, u.data_generation AS generation, u.suspended,
                u.recovery_auth_locked AS "recoveryLocked", c.masked_email AS "maskedEmail",
                c.user_id IS NOT NULL AS "hasContact", 
            """ + TIER + """
             AS tier, COALESCE(s.sessions,0) AS "sessionCount", s.activity AS "lastAuthenticatedAt",
                ARRAY(SELECT DISTINCT provider FROM auth_identities a WHERE a.user_id=u.id ORDER BY provider)::text AS providers
            FROM users u LEFT JOIN exercise_video_access v ON v.user_id=u.id
            LEFT JOIN user_reauthentication_emails c ON c.user_id=u.id
            LEFT JOIN LATERAL (
                SELECT count(*) AS sessions, max(d.last_authenticated_at) AS activity
                FROM auth_device_sessions d JOIN spring_session ss ON ss.primary_id=d.spring_session_primary_id
                WHERE d.user_id=u.id AND ss.expiry_time > extract(epoch FROM statement_timestamp())*1000
            ) s ON true
            """;

    private final JdbcTemplate jdbc;
    private final AdminAccess access;
    private final EmailProtection protection;
    private final AccountWithdrawalService withdrawal;
    private final AccountProvisioningService accounts;

    AdminUsers(JdbcTemplate jdbc, AdminAccess access, EmailProtection protection, AccountWithdrawalService withdrawal,
               AccountProvisioningService accounts) {
        this.jdbc=jdbc; this.access=access; this.protection=protection; this.withdrawal=withdrawal; this.accounts=accounts;
    }

    record Search(String query, String tier, String role, String status, Boolean operatorsOnly, String sort, Integer page, Integer size) {}
    record Change(String value, String expected, Long expectedVersion, String reason) {}
    record Delete(UUID requestId, UUID confirmId, Long expectedGeneration, Long expectedVersion, String reason) {}
    record Page(List<Map<String,Object>> items, long total, int page, int size) {}

    @Transactional
    public Page search(HttpServletRequest request, Search search) {
        UUID actor=access.actor(request, Boolean.TRUE.equals(search.operatorsOnly()) || "ADMIN".equals(search.role()) || "SUPER_ADMIN".equals(search.role()));
        int page=page(search.page()), size=size(search.size());
        var sql=new StringBuilder(" WHERE true");
        var args=new ArrayList<Object>();
        if (search.query()!=null && !search.query().isBlank()) {
            String query=search.query().strip();
            try { UUID id=UUID.fromString(query); sql.append(" AND u.id=?"); args.add(id); }
            catch (IllegalArgumentException ignored) {
                String lookup=emailLookup(query);
                sql.append(" AND (c.email_lookup=? OR EXISTS (SELECT 1 FROM auth_identities i WHERE i.user_id=u.id AND i.provider='email' AND i.subject=?))");
                args.add(lookup); args.add(lookup);
            }
        }
        if (search.tier()!=null && !search.tier().isBlank()) {
            enumValue(search.tier(), "FREE","PLUS","TEST");
            sql.append(" AND ").append(TIER).append(" = ?"); args.add(search.tier());
        }
        if (search.role()!=null && !search.role().isBlank()) {
            enumValue(search.role(),"USER","ADMIN","SUPER_ADMIN");
            sql.append(" AND u.admin_role=?"); args.add(search.role());
        }
        if (Boolean.TRUE.equals(search.operatorsOnly())) sql.append(" AND u.admin_role<>'USER'");
        if (search.status()!=null && !search.status().isBlank()) {
            enumValue(search.status(),"ACTIVE","SUSPENDED");
            sql.append(" AND u.suspended=?"); args.add("SUSPENDED".equals(search.status()));
        }
        var filtered=SELECT+sql;
        Long total=jdbc.queryForObject("SELECT count(*) FROM ("+filtered+") filtered", Long.class,args.toArray());
        String direction="ASC".equals(search.sort())?"ASC":"DESC";
        args.add(size); args.add((long)page*size);
        var items=jdbc.queryForList(filtered+" ORDER BY u.created_at "+direction+", u.id "+direction+" LIMIT ? OFFSET ?",args.toArray());
        String action=Boolean.TRUE.equals(search.operatorsOnly())?"ADMIN_LIST":"USER_SEARCH";
        access.record(request,actor,null,action,"SUCCESS",null,null,null);
        for (var item : items) access.record(request,actor,(UUID)item.get("id"),"USER_LIST_ACCESS","SUCCESS",null,null,null);
        return new Page(items,total,page,size);
    }

    @Transactional
    public Map<String,Object> detail(HttpServletRequest request, UUID id) {
        UUID actor=access.actor(request,false);
        var user=find(id);
        access.record(request,actor,id,"USER_READ","SUCCESS",null,null,null);
        return user;
    }

    @Transactional
    public Map<String,Object> change(HttpServletRequest request, UUID target, String field, Change change) {
        boolean roleChange=field.equals("role");
        Long loginFence=roleChange || field.equals("status") && "SUSPENDED".equals(change.value())
            ? accounts.advanceLoginGeneration() : null;
        UUID actor=access.lockActor(request,roleChange);
        lockTarget(target);
        var user=find(target);
        boolean isOperator=!"USER".equals(user.get("role"));
        if (AccountTiers.isTest(target) || target.equals(actor) && !field.equals("nickname")
                || isOperator && access.role(actor)!=AdminAccess.Role.SUPER_ADMIN
                || isOperator && (field.equals("status") || field.equals("sessions"))) deny();
        if (change.expectedVersion()==null || !change.expectedVersion().equals(user.get("version"))) conflict();
        String before=switch(field) {
            case "tier" -> (String)user.get("tier");
            case "role" -> (String)user.get("role");
            case "status" -> Boolean.TRUE.equals(user.get("suspended"))?"SUSPENDED":"ACTIVE";
            case "nickname" -> (String)user.get("nickname");
            case "sessions" -> null;
            default -> throw new AdminFailure(400,"INVALID_REQUEST");
        };
        if (!Objects.equals(before,change.expected())) conflict();
        String reason=reason(change.reason());
        String value=change.value();
        if (!field.equals("sessions") && Objects.equals(before,value)) return user;
        switch(field) {
            case "tier" -> {
                enumValue(value,"FREE","PLUS");
                if ("PLUS".equals(value)) jdbc.update("INSERT INTO exercise_video_access(user_id) VALUES (?)",target);
                else jdbc.update("DELETE FROM exercise_video_access WHERE user_id=?",target);
            }
            case "role" -> {
                enumValue(value,"USER","ADMIN","SUPER_ADMIN");
                access.recent(request,actor);
                if (!"USER".equals(value) && (Boolean.TRUE.equals(user.get("suspended")) || Boolean.TRUE.equals(user.get("recoveryLocked")))) deny();
                if ("SUPER_ADMIN".equals(before) && !"SUPER_ADMIN".equals(value)
                    && jdbc.queryForObject("SELECT count(*) FROM users WHERE admin_role='SUPER_ADMIN' AND NOT suspended AND NOT recovery_auth_locked",Long.class)<=1)
                    throw new AdminFailure(409,"LAST_SUPER_ADMIN");
                jdbc.update("UPDATE users SET admin_role=? WHERE id=?",value,target);
                jdbc.update("""
                    DELETE FROM spring_session s USING auth_device_sessions d
                    WHERE s.primary_id=d.spring_session_primary_id AND d.user_id=? AND d.admin_scope
                    """,target);
            }
            case "status" -> {
                enumValue(value,"ACTIVE","SUSPENDED");
                jdbc.update("UPDATE users SET suspended=? WHERE id=?","SUSPENDED".equals(value),target);
                if ("SUSPENDED".equals(value)) revoke(target);
            }
            case "nickname" -> {
                if (value!=null && (value.isBlank() || value.length()>80)) throw new AdminFailure(400,"INVALID_REQUEST");
                jdbc.update("UPDATE users SET nickname=? WHERE id=?",value,target);
            }
            case "sessions" -> revoke(target);
            default -> throw new AdminFailure(400,"INVALID_REQUEST");
        }
        if (loginFence!=null) jdbc.update("UPDATE auth_identities SET login_generation=? WHERE user_id=?",loginFence,target);
        jdbc.update("UPDATE users SET admin_version=admin_version+1,updated_at=clock_timestamp() WHERE id=?",target);
        // Nicknames are personal information and are never copied into access history.
        access.record(request,actor,target,"USER_"+field.toUpperCase(Locale.ROOT),"SUCCESS",reason,
            field.equals("nickname")?null:before,field.equals("nickname")?null:value);
        return find(target);
    }

    @Transactional
    public Map<String,Object> delete(HttpServletRequest request, UUID target, Delete body) {
        if (body.requestId()==null || !target.equals(body.confirmId()) || body.expectedGeneration()==null || body.expectedVersion()==null)
            throw new AdminFailure(400,"INVALID_REQUEST");
        String reason=reason(body.reason());
        accounts.advanceLoginGeneration();
        UUID actor=access.lockActor(request,true);
        var prior=jdbc.queryForList("SELECT r.actor_id,r.target_id,r.expected_generation,r.expected_version,a.reason FROM admin_delete_receipt r JOIN admin_activity a ON a.actor_id=r.actor_id AND a.target_id=r.target_id AND a.action='USER_DELETE' AND a.result='SUCCESS' WHERE r.request_id=?",body.requestId());
        if (!prior.isEmpty()) {
            var row=prior.getFirst();
            if (!actor.equals(row.get("actor_id")) || !target.equals(row.get("target_id")) || !body.expectedGeneration().equals(row.get("expected_generation"))
                || !body.expectedVersion().equals(row.get("expected_version")) || !reason.equals(row.get("reason"))) conflict();
            return Map.of("result","DELETED","id",target);
        }
        lockTarget(target);
        var user=find(target);
        if (actor.equals(target) || AccountTiers.isTest(target) || !"USER".equals(user.get("role"))) deny();
        if (!body.expectedGeneration().equals(user.get("generation")) || !body.expectedVersion().equals(user.get("version"))) conflict();
        access.recent(request,actor);
        withdrawal.deleteLockedAccount(target,body.expectedGeneration());
        jdbc.update("INSERT INTO admin_delete_receipt(request_id,actor_id,target_id,expected_generation,expected_version) VALUES (?,?,?,?,?)",
            body.requestId(),actor,target,body.expectedGeneration(),body.expectedVersion());
        access.record(request,actor,target,"USER_DELETE","SUCCESS",reason,null,null);
        return Map.of("result","DELETED","id",target);
    }

    private void revoke(UUID target) {
        jdbc.update("DELETE FROM spring_session WHERE principal_name=?",target.toString());
    }

    private void lockTarget(UUID target) {
        if (jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",UUID.class,target).isEmpty())
            throw new AdminFailure(404,"NOT_FOUND");
    }

    private Map<String,Object> find(UUID id) {
        return jdbc.queryForList(SELECT+" WHERE u.id=?",id).stream().findFirst().orElseThrow(()->new AdminFailure(404,"NOT_FOUND"));
    }

    String emailLookup(String query) {
        try { return protection.lookup(VerifiedIdentity.email(query).subject()); }
        catch (IllegalArgumentException invalid) { throw new AdminFailure(400,"INVALID_REQUEST"); }
    }

    static void enumValue(String value,String... allowed) {
        if (value==null || !Arrays.asList(allowed).contains(value)) throw new AdminFailure(400,"INVALID_REQUEST");
    }

    static String reason(String value) {
        enumValue(value,"ACCOUNT_SUPPORT","ACCESS_APPROVAL","OPERATIONS","POLICY_VIOLATION","USER_REQUEST","CORRECTION");
        return value;
    }

    static int page(Integer page) {
        if (page==null) return 0;
        if (page<0 || page>100000) throw new AdminFailure(400,"INVALID_REQUEST");
        return page;
    }

    static int size(Integer size) {
        if (size==null) return 20;
        if (size<1 || size>100) throw new AdminFailure(400,"INVALID_REQUEST");
        return size;
    }

    static void deny() { throw new AdminFailure(403,"ACCESS_DENIED"); }
    static void conflict() { throw new AdminFailure(409,"STATE_CHANGED"); }
}
