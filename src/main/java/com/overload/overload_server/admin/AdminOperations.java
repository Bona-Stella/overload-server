package com.overload.overload_server.admin;

import com.overload.overload_server.account.PublicDemoAccount;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminOperations {
    private final JdbcTemplate jdbc;
    private final AdminAccess access;
    private final com.overload.overload_server.notice.NoticeService notices;
    private final String latest;
    private final String minimum;
    private final boolean manualResetEnabled;

    AdminOperations(JdbcTemplate jdbc,AdminAccess access,com.overload.overload_server.notice.NoticeService notices,
                    @Value("${OVERLOAD_APP_LATEST_VERSION:0.1.0}") String latest,
                    @Value("${OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION:0.1.0}") String minimum,
                    @Value("${OVERLOAD_ADMIN_DEMO_RESET_ENABLED:false}") boolean manualResetEnabled) {
        this.jdbc=jdbc; this.access=access; this.notices=notices; this.latest=latest; this.minimum=minimum; this.manualResetEnabled=manualResetEnabled;
    }

    @Transactional
    public Map<String,Object> dashboard(HttpServletRequest request) {
        UUID actor=access.actor(request,false);
        var result=jdbc.queryForMap("""
            SELECT count(*) AS "totalUsers",
              count(*) FILTER (WHERE created_at >= date_trunc('day',statement_timestamp() AT TIME ZONE 'Asia/Seoul') AT TIME ZONE 'Asia/Seoul'
                      AND created_at < (date_trunc('day',statement_timestamp() AT TIME ZONE 'Asia/Seoul')+interval '1 day') AT TIME ZONE 'Asia/Seoul') AS "newUsers",
              count(*) FILTER (WHERE suspended) AS suspended,
              count(*) FILTER (WHERE EXISTS (SELECT 1 FROM exercise_video_access v WHERE v.user_id=users.id)) AS "plusUsers",
              (SELECT count(*) FROM support_inquiries WHERE status<>'DONE') AS "openInquiries"
            FROM users WHERE id NOT IN ('3c395d21-a451-47af-88fe-6951aaa4c5d7','19ba717d-5187-4386-bdaa-89945b66be68')
            """);
        result.put("publishedNotices",notices.visibleCount());
        result.putAll(services());
        access.record(request,actor,null,"DASHBOARD_READ","SUCCESS",null,null,null);
        return result;
    }

    @Transactional
    public Map<String,Object> operations(HttpServletRequest request) {
        UUID actor=access.actor(request,false);
        var result=services();
        var demo=jdbc.queryForList("""
            SELECT u.data_generation AS generation,b.baseline_date::text AS "baselineDate",b.seeded_generation AS "seededGeneration",
                   (date_trunc('day',statement_timestamp() AT TIME ZONE 'Asia/Seoul')+interval '1 day') AT TIME ZONE 'Asia/Seoul' AS "nextScheduledAt"
            FROM users u LEFT JOIN public_demo_baseline b ON b.user_id=u.id WHERE u.id=?
            """, PublicDemoAccount.ID);
        result.put("demo",demo.isEmpty()?null:demo.getFirst());
        var worker=jdbc.queryForList("SELECT checked_at AS \"checkedAt\",result FROM admin_demo_worker").stream().findFirst().orElse(null);
        boolean ready=Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM admin_demo_worker WHERE result='SUCCESS' AND checked_at>statement_timestamp()-interval '3 minutes')",Boolean.class));
        result.put("worker",worker);
        result.put("manualResetAvailable",manualResetEnabled && ready && !demo.isEmpty());
        result.put("lastReset",jdbc.queryForList("""
            SELECT request_id AS "requestId",result,requested_at AS "requestedAt",
                   completed_at AS "completedAt",applied_generation AS "appliedGeneration"
            FROM admin_demo_reset ORDER BY requested_at DESC LIMIT 1
            """).stream().findFirst().orElse(null));
        access.record(request,actor,null,"OPERATIONS_READ","SUCCESS",null,null,null);
        return result;
    }

    record Reset(UUID requestId,Long expectedGeneration,String reason) {}

    @Transactional
    public Map<String,Object> reset(HttpServletRequest request,Reset reset) {
        UUID actor=access.lockActor(request,true);

        if (reset.requestId()==null || reset.expectedGeneration()==null) throw new AdminFailure(400,"INVALID_REQUEST");
        String reason=AdminUsers.reason(reset.reason());
        var old=jdbc.queryForList("SELECT * FROM admin_demo_reset WHERE request_id=?",reset.requestId());
        if (!old.isEmpty()) {
            var row=old.getFirst();
            if (!actor.equals(row.get("actor_id")) || !reset.expectedGeneration().equals(row.get("expected_generation"))
                || !reason.equals(row.get("reason"))) AdminUsers.conflict();
            return Map.of("requestId",reset.requestId(),"result",row.get("result"));
        }
        if (!manualResetEnabled || !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM admin_demo_worker WHERE result='SUCCESS' AND checked_at>statement_timestamp()-interval '3 minutes')",Boolean.class))) throw new AdminFailure(503,"DEMO_WORKER_UNAVAILABLE");
        access.recent(request,actor);
        jdbc.queryForList("SELECT pg_advisory_xact_lock(181840018)");
        var generation=jdbc.queryForList("SELECT data_generation FROM users WHERE id=? FOR UPDATE",Long.class,PublicDemoAccount.ID);
        if (generation.isEmpty() || !reset.expectedGeneration().equals(generation.getFirst())) AdminUsers.conflict();
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM admin_demo_reset WHERE result='PENDING')",Boolean.class)))
            throw new AdminFailure(409,"DEMO_RESET_PENDING");
        jdbc.update("INSERT INTO admin_demo_reset(request_id,actor_id,expected_generation,reason) VALUES (?,?,?,?)",
            reset.requestId(),actor,reset.expectedGeneration(),reason);
        access.record(request,actor,PublicDemoAccount.ID,"DEMO_RESET","ACCEPTED",reason,null,null);
        return Map.of("requestId",reset.requestId(),"result","PENDING");
    }

    private Map<String,Object> services() {
        var result=new LinkedHashMap<String,Object>();
        result.put("server","UP");
        result.put("latestVersion",latest); result.put("minimumSupportedVersion",minimum);
        result.put("postgresVersion",jdbc.queryForObject("SHOW server_version",String.class));
        result.put("flywayVersion",jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1",String.class));
        return result;
    }

    @Transactional
    public AdminUsers.Page audit(HttpServletRequest request,UUID actor,UUID target,String action,String outcome,
                                 java.time.OffsetDateTime from,java.time.OffsetDateTime to,Integer page,Integer size) {
        UUID current=access.actor(request,false);
        var where=new StringBuilder(" WHERE true");
        var args=new ArrayList<Object>();
        if (access.role(current)!=AdminAccess.Role.SUPER_ADMIN) { where.append(" AND actor_id=?"); args.add(current); }
        else if (actor!=null) { where.append(" AND actor_id=?"); args.add(actor); }
        if (target!=null) { where.append(" AND target_id=?"); args.add(target); }
        if (action!=null && !action.isBlank()) { where.append(" AND action=?"); args.add(action); }
        if (outcome!=null && !outcome.isBlank()) { where.append(" AND result=?"); args.add(outcome); }
        if (from!=null) { where.append(" AND occurred_at>=?"); args.add(from); }
        if (to!=null) { where.append(" AND occurred_at<?"); args.add(to); }
        long count=jdbc.queryForObject("SELECT count(*) FROM admin_activity"+where,Long.class,args.toArray());
        int currentPage=AdminUsers.page(page), limit=AdminUsers.size(size);
        args.add(limit); args.add((long)currentPage*limit);
        var items=jdbc.queryForList("""
            SELECT id,actor_id AS "actorId",target_id AS "targetId",occurred_at AS "occurredAt",
                host(client_address) AS "clientAddress",action,result,request_id AS "requestId",reason,
                before_value AS "beforeValue",after_value AS "afterValue" FROM admin_activity
            """+where+" ORDER BY occurred_at DESC,id DESC LIMIT ? OFFSET ?",args.toArray());
        access.record(request,current,target,"AUDIT_READ","SUCCESS",null,null,null);
        return new AdminUsers.Page(items,count,currentPage,limit);
    }
}
