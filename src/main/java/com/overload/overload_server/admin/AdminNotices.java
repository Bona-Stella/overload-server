package com.overload.overload_server.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminNotices {
    private static final String STATE = """
        CASE WHEN status='PUBLISHED' AND published_at<=statement_timestamp() THEN 'PUBLISHED'
             WHEN status='PUBLISHED' THEN 'SCHEDULED' WHEN ever_published THEN 'STOPPED' ELSE 'DRAFT' END
        """;
    private static final String SELECT = """
        SELECT id, notice_key AS "key", title, body, type, importance, revision, ever_published AS "everPublished",
            published_at AS "publishedAt", updated_at AS "updatedAt", effective_on AS "effectiveOn",
            terms_version AS "termsVersion", privacy_version AS "privacyVersion",
        """+ STATE+" AS status FROM notices";
    private static final org.springframework.jdbc.core.ColumnMapRowMapper NOTICE_ROW = new org.springframework.jdbc.core.ColumnMapRowMapper() {
        @Override protected Object getColumnValue(java.sql.ResultSet row,int index) throws java.sql.SQLException {
            // Preserve PostgreSQL microseconds for expectedUpdatedAt, including after JSON round trips.
            if ("timestamptz".equals(row.getMetaData().getColumnTypeName(index))) {
                var value=row.getObject(index,OffsetDateTime.class);
                return value==null?null:value.toString();
            }
            return super.getColumnValue(row,index);
        }
    };
    private final JdbcTemplate jdbc;
    private final AdminAccess access;

    AdminNotices(JdbcTemplate jdbc,AdminAccess access) { this.jdbc=jdbc; this.access=access; }

    record Draft(String title, String body, String type, String importance, LocalDate effectiveOn, String termsVersion,
                 String privacyVersion, OffsetDateTime expectedUpdatedAt, String revisionChange, UUID requestId) {}
    record Publication(OffsetDateTime expectedUpdatedAt, OffsetDateTime publishedAt) {}

    @Transactional
    public AdminUsers.Page list(HttpServletRequest request,String query,String type,String importance,String status,Integer page,Integer size) {
        UUID actor=access.actor(request,false);
        var where=new StringBuilder(" WHERE true");
        var args=new ArrayList<Object>();
        if (query!=null && !query.isBlank()) {
            if (query.length()>200) throw new AdminFailure(400,"INVALID_REQUEST");
            where.append(" AND strpos(lower(title),lower(?))>0"); args.add(query);
        }
        if (type!=null && !type.isBlank()) { AdminUsers.enumValue(type,"GENERAL","UPDATE","POLICY","GUIDE"); where.append(" AND type=?"); args.add(type); }
        if (importance!=null && !importance.isBlank()) { AdminUsers.enumValue(importance,"NORMAL","IMPORTANT"); where.append(" AND importance=?"); args.add(importance); }
        if (status!=null && !status.isBlank()) { AdminUsers.enumValue(status,"DRAFT","SCHEDULED","PUBLISHED","STOPPED"); where.append(" AND ").append(STATE).append("=?"); args.add(status); }
        long total=jdbc.queryForObject("SELECT count(*) FROM notices"+where,Long.class,args.toArray());
        int current=AdminUsers.page(page), limit=AdminUsers.size(size);
        args.add(limit); args.add((long)current*limit);
        var items=jdbc.query(SELECT+where+" ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?",NOTICE_ROW,args.toArray());
        access.record(request,actor,null,"NOTICE_LIST","SUCCESS",null,null,null);
        return new AdminUsers.Page(items,total,current,limit);
    }

    @Transactional
    public Map<String,Object> detail(HttpServletRequest request,UUID id) {
        UUID actor=access.actor(request,false);
        var notice=find(id,false);
        access.record(request,actor,id,"NOTICE_READ","SUCCESS",null,null,null);
        return notice;
    }

    @Transactional
    public Map<String,Object> create(HttpServletRequest request,Draft input) {
        UUID actor=access.lockActor(request,false);
        validate(input);
        if (input.requestId()==null) throw new AdminFailure(400,"INVALID_REQUEST");
        UUID id=input.requestId();
        var previous=jdbc.query(SELECT+" WHERE id=?",NOTICE_ROW,id);
        if (!previous.isEmpty()) {
            var value=previous.getFirst();
            if (!Objects.equals(input.title().strip(),value.get("title")) || !Objects.equals(input.body(),value.get("body"))
                    || !Objects.equals(input.type(),value.get("type")) || !Objects.equals(input.importance(),value.get("importance"))
                    || !Objects.equals(input.effectiveOn()==null?null:input.effectiveOn().toString(),value.get("effectiveOn")==null?null:value.get("effectiveOn").toString())
                    || !Objects.equals(input.termsVersion(),value.get("termsVersion")) || !Objects.equals(input.privacyVersion(),value.get("privacyVersion")))
                AdminUsers.conflict();
            return value;
        }
        jdbc.update("""
            INSERT INTO notices(id,notice_key,title,body,type,importance,effective_on,terms_version,privacy_version)
            VALUES (?,?,?,?,?,?,?,?,?)
            """,id,"admin-"+id,input.title().strip(),input.body(),input.type(),input.importance(),input.effectiveOn(),input.termsVersion(),input.privacyVersion());
        access.record(request,actor,id,"NOTICE_CREATE","SUCCESS",null,null,"DRAFT");
        return find(id,false);
    }

    @Transactional
    public Map<String,Object> edit(HttpServletRequest request,UUID id,Draft input) {
        UUID actor=access.lockActor(request,false);
        var previous=find(id,true);
        expected(id,input.expectedUpdatedAt());
        validate(input);
        AdminUsers.enumValue(input.revisionChange(),"KEEP","INCREASE");
        jdbc.update("""
            UPDATE notices SET title=?,body=?,type=?,importance=?,effective_on=?,terms_version=?,privacy_version=?,
                revision=revision+?,updated_at=clock_timestamp() WHERE id=?
            """,input.title().strip(),input.body(),input.type(),input.importance(),input.effectiveOn(),input.termsVersion(),input.privacyVersion(),
            "INCREASE".equals(input.revisionChange())?1:0,id);
        access.record(request,actor,id,"NOTICE_EDIT","SUCCESS",null,String.valueOf(previous.get("revision")),input.revisionChange());
        return find(id,false);
    }

    @Transactional
    public Map<String,Object> publish(HttpServletRequest request,UUID id,Publication body,boolean publish) {
        UUID actor=access.lockActor(request,false);
        var previous=find(id,true);
        expected(id,body.expectedUpdatedAt());
        if (publish) {
            jdbc.update("""
                UPDATE notices SET status='PUBLISHED',
                    published_at=COALESCE(CAST(? AS timestamptz),statement_timestamp()),updated_at=clock_timestamp() WHERE id=?
                """,body.publishedAt(),id);
        } else {
            if (!"PUBLISHED".equals(previous.get("status")) && !"SCHEDULED".equals(previous.get("status"))) AdminUsers.conflict();
            jdbc.update("UPDATE notices SET status='DRAFT',published_at=NULL,updated_at=clock_timestamp() WHERE id=?",id);
        }
        var result=find(id,false);
        access.record(request,actor,id,publish?"NOTICE_PUBLISH":"NOTICE_STOP","SUCCESS",null,
            String.valueOf(previous.get("status")),String.valueOf(result.get("status")));
        return result;
    }

    @Transactional
    public void delete(HttpServletRequest request,UUID id,Publication body) {
        UUID actor=access.lockActor(request,false);
        var previous=find(id,true);
        expected(id,body.expectedUpdatedAt());
        if (!"DRAFT".equals(previous.get("status")) || Boolean.TRUE.equals(previous.get("everPublished"))) AdminUsers.conflict();
        jdbc.update("DELETE FROM notices WHERE id=?",id);
        access.record(request,actor,id,"NOTICE_DELETE","SUCCESS",null,"DRAFT",null);
    }

    private void expected(UUID id,OffsetDateTime expected) {
        if (expected==null || !Boolean.TRUE.equals(jdbc.queryForObject("SELECT updated_at=? FROM notices WHERE id=?",Boolean.class,expected,id)))
            AdminUsers.conflict();
    }

    private Map<String,Object> find(UUID id,boolean lock) {
        return jdbc.query(SELECT+" WHERE id=?"+(lock?" FOR UPDATE":""),NOTICE_ROW,id).stream().findFirst()
            .orElseThrow(()->new AdminFailure(404,"NOT_FOUND"));
    }

    private static void validate(Draft draft) {
        if (draft.title()==null || draft.title().isBlank() || draft.title().strip().length()>200 || draft.body()==null
            || draft.body().isBlank() || draft.body().length()>30000) throw new AdminFailure(400,"INVALID_REQUEST");
        AdminUsers.enumValue(draft.type(),"GENERAL","UPDATE","POLICY","GUIDE");
        AdminUsers.enumValue(draft.importance(),"NORMAL","IMPORTANT");
        for (String version : new String[]{draft.termsVersion(),draft.privacyVersion()})
            if (version!=null && (version.length()>20 || !version.matches("[0-9]+[.][0-9]+"))) throw new AdminFailure(400,"INVALID_REQUEST");
    }
}
