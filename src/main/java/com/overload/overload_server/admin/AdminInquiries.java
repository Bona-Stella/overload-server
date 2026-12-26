package com.overload.overload_server.admin;

import com.overload.overload_server.auth.email.EmailProtection;
import com.overload.overload_server.auth.email.ReauthenticationEmails;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminInquiries {
    private final JdbcTemplate jdbc;
    private final AdminAccess access;
    private final ReauthenticationEmails contacts;
    private final EmailProtection protection;
    private final JsonMapper json;
    private final Clock clock;

    AdminInquiries(JdbcTemplate jdbc,AdminAccess access,ReauthenticationEmails contacts,EmailProtection protection,JsonMapper json,Clock clock) {
        this.jdbc=jdbc; this.access=access; this.contacts=contacts; this.protection=protection; this.json=json; this.clock=clock;
    }

    record Change(String expected,String value) {}

    @Transactional
    public AdminUsers.Page list(HttpServletRequest request,String kind,String status,Integer page,Integer size) {
        UUID actor=access.actor(request,false);
        var where=new StringBuilder(" WHERE true");
        var args=new ArrayList<Object>();
        if (kind!=null && !kind.isBlank()) { AdminUsers.enumValue(kind,"BUG","FEATURE","GENERAL"); where.append(" AND kind=?"); args.add(kind); }
        if ("OPEN".equals(status)) where.append(" AND status<>'DONE'");
        else if (status!=null && !status.isBlank()) { status(status); where.append(" AND status=?"); args.add(status); }
        long total=jdbc.queryForObject("SELECT count(*) FROM support_inquiries"+where,Long.class,args.toArray());
        int current=AdminUsers.page(page), limit=AdminUsers.size(size);
        args.add(limit); args.add((long)current*limit);
        var items=jdbc.queryForList("""
            SELECT id,user_id AS "userId",kind,left(body,120) AS excerpt,error_detail IS NOT NULL AS "hasError",
                app_version AS "appVersion",status,created_at AS "createdAt" FROM support_inquiries
            """+where+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",args.toArray());
        access.record(request,actor,null,"INQUIRY_LIST","SUCCESS",null,null,kind);
        for (var item : items) access.record(request,actor,(UUID)item.get("userId"),"INQUIRY_LIST_ACCESS","SUCCESS",null,null,null);
        return new AdminUsers.Page(items,total,current,limit);
    }

    @Transactional
    public Map<String,Object> detail(HttpServletRequest request,UUID id) {
        UUID actor=access.actor(request,false);
        var inquiry=find(id,false);
        access.record(request,actor,(UUID)inquiry.get("userId"),"INQUIRY_READ","SUCCESS",null,null,null);
        return inquiry;
    }

    /** The only place that shows a full member address. It is read separately so that each disclosure is recorded. */
    @Transactional
    public Map<String,Object> contact(HttpServletRequest request,UUID id) {
        UUID actor=access.actor(request,false);
        UUID owner=(UUID)find(id,false).get("userId");
        var contact=contacts.contact(owner).orElseThrow(()->new AdminFailure(409,"CONTACT_UNAVAILABLE"));
        access.record(request,actor,owner,"INQUIRY_CONTACT_READ","SUCCESS",null,null,null);
        return Map.of("email",protection.decrypt(contact.ciphertext(),contact.lookup()));
    }

    @Transactional
    public Map<String,Object> status(HttpServletRequest request,UUID id,Change change) {
        UUID actor=access.lockActor(request,false);
        status(change.value());
        var inquiry=find(id,true);
        if (!Objects.equals(change.expected(),inquiry.get("status"))) AdminUsers.conflict();
        if (change.value().equals(change.expected())) return inquiry;
        jdbc.update("UPDATE support_inquiries SET status=?,completed_at=? WHERE id=?",change.value(),
            "DONE".equals(change.value())?Timestamp.from(clock.instant()):null,id);
        access.record(request,actor,(UUID)inquiry.get("userId"),"INQUIRY_STATUS","SUCCESS",null,change.expected(),change.value());
        return find(id,false);
    }

    private static void status(String value) { AdminUsers.enumValue(value,"RECEIVED","IN_PROGRESS","DONE"); }

    private Map<String,Object> find(UUID id,boolean lock) {
        var inquiry=jdbc.queryForList("""
            SELECT id,user_id AS "userId",kind,body,app_version AS "appVersion",execution,error_detail::text AS error,status,
                created_at AS "createdAt",completed_at AS "completedAt" FROM support_inquiries WHERE id=?
            """+(lock?" FOR UPDATE":""),id).stream().findFirst().orElseThrow(()->new AdminFailure(404,"NOT_FOUND"));
        inquiry.computeIfPresent("error",(key,value)->json.readTree((String)value));
        return inquiry;
    }
}
