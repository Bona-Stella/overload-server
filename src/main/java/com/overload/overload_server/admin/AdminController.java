package com.overload.overload_server.admin;

import com.overload.overload_server.security.ReauthenticationSessionRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Supplier;

@RestController
@RequestMapping(AdminScope.PREFIX)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AdminController {
    private final AdminAccess access;
    private final AdminUsers users;
    private final AdminNotices notices;
    private final AdminOperations operations;
    private final AdminInvitations invitations;
    private final AdminInquiries inquiries;
    private final org.springframework.core.env.Environment environment;

    AdminController(AdminAccess access,AdminUsers users,AdminNotices notices,AdminOperations operations,AdminInvitations invitations,AdminInquiries inquiries, org.springframework.core.env.Environment environment) {
        this.access=access; this.users=users; this.notices=notices; this.operations=operations; this.invitations=invitations; this.inquiries=inquiries; this.environment=environment;
    }

    @GetMapping("/auth/options")
    Map<String,Object> options() {
        return Map.of("google",environment.getProperty("GOOGLE_OIDC_ENABLED",Boolean.class,false)
            && environment.getProperty("OVERLOAD_ADMIN_GOOGLE_ENABLED",Boolean.class,false));
    }

    @GetMapping("/me")
    Map<String,Object> me(HttpServletRequest request) {
        UUID id=access.actor(request,false);
        return Map.of("id",id,"role",access.role(id));
    }
    @GetMapping("/dashboard")
    Object dashboard(HttpServletRequest r) { return checked(r,null,"DASHBOARD_READ",()->operations.dashboard(r)); }
    @PostMapping("/users/search")
    Object search(HttpServletRequest r,@RequestBody AdminUsers.Search body) { return checked(r,null,"USER_SEARCH",()->users.search(r,body)); }
    @GetMapping("/users/{id}")
    Object user(HttpServletRequest r,@PathVariable UUID id) { return checked(r,id,"USER_READ",()->users.detail(r,id)); }
    @PostMapping("/users/invitations")
    Object invite(HttpServletRequest r,@RequestBody AdminInvitations.Invitation body) { return checked(r,null,"USER_INVITE",()->invitations.invite(r,body)); }
    @PatchMapping("/users/{id}")
    Object nickname(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Change body) {
        return change(r,id,"nickname",body);
    }
    @PutMapping("/users/{id}/tier")
    Object tier(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Change body) {
        return change(r,id,"tier",body);
    }
    @PutMapping("/users/{id}/role")
    Object role(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Change body) {
        return change(r,id,"role",body);
    }
    @PutMapping("/users/{id}/status")
    Object status(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Change body) {
        return change(r,id,"status",body);
    }
    @PostMapping("/users/{id}/revoke-sessions")
    Object revoke(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Change body) {
        return change(r,id,"sessions",body);
    }
    @DeleteMapping("/users/{id}")
    Object delete(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminUsers.Delete body) {
        return checked(r,id,"USER_DELETE",()->users.delete(r,id,body));
    }
    private Object change(HttpServletRequest r,UUID id,String field,AdminUsers.Change body) {
        return checked(r,id,"USER_"+field.toUpperCase(Locale.ROOT),()->users.change(r,id,field,body));
    }
    @GetMapping("/notices")
    Object notices(HttpServletRequest r,@RequestParam(required=false) String query,@RequestParam(required=false) String type,
        @RequestParam(required=false) String importance,@RequestParam(required=false) String status,
        @RequestParam(required=false) Integer page,@RequestParam(required=false) Integer size) {
        return checked(r,null,"NOTICE_LIST",()->notices.list(r,query,type,importance,status,page,size));
    }
    @PostMapping("/notices")
    Object createNotice(HttpServletRequest r,@RequestBody AdminNotices.Draft body) { return checked(r,null,"NOTICE_CREATE",()->notices.create(r,body)); }
    @GetMapping("/notices/{id}")
    Object notice(HttpServletRequest r,@PathVariable UUID id) { return checked(r,id,"NOTICE_READ",()->notices.detail(r,id)); }
    @PatchMapping("/notices/{id}")
    Object editNotice(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminNotices.Draft body) { return checked(r,id,"NOTICE_EDIT",()->notices.edit(r,id,body)); }
    @PostMapping("/notices/{id}/publish")
    Object publish(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminNotices.Publication body) {
        return checked(r,id,"NOTICE_PUBLISH",()->notices.publish(r,id,body,true));
    }
    @PostMapping("/notices/{id}/unpublish")
    Object unpublish(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminNotices.Publication body) {
        return checked(r,id,"NOTICE_STOP",()->notices.publish(r,id,body,false));
    }
    @DeleteMapping("/notices/{id}")
    Object deleteNotice(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminNotices.Publication body) {
        return checked(r,id,"NOTICE_DELETE",()->{ notices.delete(r,id,body); return ResponseEntity.noContent().build(); });
    }
    @GetMapping("/inquiries")
    Object inquiries(HttpServletRequest r,@RequestParam(required=false) String kind,@RequestParam(required=false) String status,
        @RequestParam(required=false) Integer page,@RequestParam(required=false) Integer size) {
        return checked(r,null,"INQUIRY_LIST",()->inquiries.list(r,kind,status,page,size));
    }
    @GetMapping("/inquiries/{id}")
    Object inquiry(HttpServletRequest r,@PathVariable UUID id) { return checked(r,null,"INQUIRY_READ",()->inquiries.detail(r,id)); }
    @GetMapping("/inquiries/{id}/contact")
    Object inquiryContact(HttpServletRequest r,@PathVariable UUID id) { return checked(r,null,"INQUIRY_CONTACT_READ",()->inquiries.contact(r,id)); }
    @PutMapping("/inquiries/status")
    Object inquiryStatuses(HttpServletRequest r,@RequestBody AdminInquiries.Selection body) {
        return checked(r,null,"INQUIRY_STATUS",()->inquiries.statuses(r,body));
    }
    @DeleteMapping("/inquiries")
    Object inquiryDelete(HttpServletRequest r,@RequestBody AdminInquiries.Selection body) {
        return checked(r,null,"INQUIRY_DELETE",()->inquiries.delete(r,body));
    }
    @PutMapping("/inquiries/{id}/status")
    Object inquiryStatus(HttpServletRequest r,@PathVariable UUID id,@RequestBody AdminInquiries.Change body) {
        return checked(r,null,"INQUIRY_STATUS",()->inquiries.status(r,id,body));
    }
    @GetMapping("/operations")
    Object operations(HttpServletRequest r) { return checked(r,null,"OPERATIONS_READ",()->operations.operations(r)); }
    @PostMapping("/operations/demo/reset")
    Object demoReset(HttpServletRequest r,@RequestBody AdminOperations.Reset body) {
        return checked(r,com.overload.overload_server.account.PublicDemoAccount.ID,"DEMO_RESET",()->operations.reset(r,body));
    }

    @GetMapping("/audit-logs")
    Object audit(HttpServletRequest r,@RequestParam(required=false) UUID actor,@RequestParam(required=false) UUID target,
        @RequestParam(required=false) String action,@RequestParam(required=false) String result,
        @RequestParam(required=false) OffsetDateTime from,@RequestParam(required=false) OffsetDateTime to,
        @RequestParam(required=false) Integer page,@RequestParam(required=false) Integer size) {
        return checked(r,target,"AUDIT_READ",()->operations.audit(r,actor,target,action,result,from,to,page,size));
    }

    private Object checked(HttpServletRequest request,UUID target,String action,Supplier<Object> work) {
        UUID actor=access.actor(request,false);
        try { return work.get(); }
        catch (RuntimeException failure) {
            access.failed(request,actor,target,action,failure instanceof AdminFailure a && a.status()==403?"DENIED":"FAILED");
            throw failure;
        }
    }

    @ExceptionHandler(AdminFailure.class)
    ResponseEntity<Map<String,String>> failure(AdminFailure failure) {
        return ResponseEntity.status(failure.status()).body(Map.of("code",failure.code()));
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    ResponseEntity<Map<String,String>> unavailable(org.springframework.dao.DataAccessException error) {
        com.overload.overload_server.observability.OperationalLog.failure("admin","admin.storage.failed","ADMIN_UNAVAILABLE",error,org.slf4j.event.Level.WARN);
        return ResponseEntity.status(503).body(Map.of("code","ADMIN_UNAVAILABLE"));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<Map<String,String>> invalid() {
        return ResponseEntity.badRequest().body(Map.of("code","INVALID_REQUEST"));
    }

    @ExceptionHandler(com.overload.overload_server.auth.identity.IdentityChangeFailure.class)
    ResponseEntity<Map<String,String>> proofContact() {
        return ResponseEntity.status(409).body(Map.of("code","REAUTH_EMAIL_REQUIRED"));
    }

    @ExceptionHandler(ReauthenticationSessionRepository.EmailProofRequired.class)
    ResponseEntity<Map<String,String>> proof() {
        return ResponseEntity.status(409).body(Map.of("code","RECENT_REAUTHENTICATION_REQUIRED"));
    }
}
