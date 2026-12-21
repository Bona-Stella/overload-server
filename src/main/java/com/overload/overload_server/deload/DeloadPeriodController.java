package com.overload.overload_server.deload;

import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/deload-periods")
class DeloadPeriodController {
    private final DeloadPeriodService service;
    private final DeloadTemporaryPlans plans;
    private final DeloadPeriodLifecycle lifecycle;
    DeloadPeriodController(DeloadPeriodService service,DeloadTemporaryPlans plans,DeloadPeriodLifecycle lifecycle){this.service=service;this.plans=plans;this.lifecycle=lifecycle;}
    @PostMapping(path="/{period}/routines",consumes="application/json")
    ResponseEntity<?> create(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.create(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.create(raw)));
    }
    @PutMapping(path="/{period}/routines/{routine}",consumes="application/json")
    ResponseEntity<?> edit(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@PathVariable String routine,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.edit(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.edit(raw,DeloadPeriodRequests.id(routine))));
    }
    @PutMapping(path="/{period}/routines/{routine}/retention",consumes="application/json")
    ResponseEntity<?> retain(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@PathVariable String routine,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.retain(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.retain(raw,DeloadPeriodRequests.id(routine))));
    }
    @DeleteMapping(path="/{period}/routines/{routine}",consumes="application/json")
    ResponseEntity<?> remove(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@PathVariable String routine,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.remove(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.id(routine),DeloadPeriodRequests.remove(raw)));
    }
    @DeleteMapping(path="/{period}/routines",consumes="application/json")
    ResponseEntity<?> bulkDelete(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.bulkDelete(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.bulkDelete(raw)));
    }
    @PutMapping(path="/{period}/schedule",consumes="application/json")
    ResponseEntity<?> schedule(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.schedule(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.schedule(raw)));
    }
    @PutMapping(path="/{period}/method",consumes="application/json")
    ResponseEntity<?> method(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r) {
        query(r);return ok(plans.change(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.change(raw)));
    }
    @GetMapping("/{period}/method/options")
    ResponseEntity<?> methodOptions(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,HttpServletRequest r) {
        read(r);return ok(plans.methodOptions(p.userId(),DeloadPeriodRequests.id(period)));
    }
    @PostMapping(path="/{period}/method/preview",consumes="application/json") ResponseEntity<?> methodPreview(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r){
        query(r);return ok(plans.methodPreview(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.methodPreview(raw)));
    }
    @GetMapping("/eligibility") ResponseEntity<?> eligibility(@AuthenticationPrincipal SessionPrincipal p,HttpServletRequest r){read(r);return ok(service.eligibility(p.userId()));}
    @GetMapping("/options") ResponseEntity<?> options(@AuthenticationPrincipal SessionPrincipal p,HttpServletRequest r) {
        rejectBody(r);
        String query = r.getQueryString();
        if (query != null && !query.isEmpty() && !query.matches("presetId=[0-9a-fA-F-]{36}")) throw DeloadPeriodFailure.invalid();
        var preset = query == null || query.isEmpty() ? null : DeloadPeriodRequests.id(query.substring("presetId=".length()));
        return ok(service.options(p.userId(),preset));
    }
    @GetMapping("/current") ResponseEntity<?> current(@AuthenticationPrincipal SessionPrincipal p,HttpServletRequest r) {
        read(r);return ok(service.current(p.userId()));
    }
    @GetMapping("/{period}") ResponseEntity<?> detail(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,HttpServletRequest r) {
        read(r);return ok(service.detail(p.userId(),DeloadPeriodRequests.id(period)));
    }
    @GetMapping("/history") ResponseEntity<?> history(@AuthenticationPrincipal SessionPrincipal p,HttpServletRequest r) {
        var query=r.getQueryString();
        if(query!=null&&!query.isEmpty()&&!query.matches("offset=(0|[1-9][0-9]{0,9})"))throw DeloadPeriodFailure.invalid();
        rejectBody(r);
        long offset=query==null||query.isEmpty()?0:Long.parseLong(query.substring(7));
        if(offset>Integer.MAX_VALUE-50)throw DeloadPeriodFailure.invalid();
        return ok(service.history(p.userId(),(int)offset));
    }
    @PostMapping(path="/{period}/complete",consumes="application/json") ResponseEntity<?> complete(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r){query(r);return ok(lifecycle.end(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.end(raw),false));}
    @PostMapping(path="/{period}/cancel",consumes="application/json") ResponseEntity<?> cancel(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,@RequestBody String raw,HttpServletRequest r){query(r);return ok(lifecycle.end(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.end(raw),true));}
    @PostMapping(path="/{period}/completion-notice",consumes="application/json")
    ResponseEntity<?> completionNotice(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,
                                       @RequestBody String raw,HttpServletRequest r) {
        query(r);
        return ok(service.completionNotice(p.userId(),DeloadPeriodRequests.id(period),DeloadPeriodRequests.notice(raw)));
    }
    @PutMapping(path="/{period}/return-to-general", consumes="application/json")
    ResponseEntity<?> returnToGeneral(@AuthenticationPrincipal SessionPrincipal p, @PathVariable String period,
                                      @RequestBody String raw, HttpServletRequest request) {
        query(request);
        return ok(lifecycle.returnToGeneral(p.userId(), DeloadPeriodRequests.id(period), DeloadPeriodRequests.returnGeneration(raw)));
    }
    @PostMapping(path="/preview",consumes="application/json") ResponseEntity<?> preview(@AuthenticationPrincipal SessionPrincipal p,@RequestBody String raw,HttpServletRequest r){query(r);var input=DeloadPeriodRequests.preview(raw);return ok(service.preview(p.userId(),input.generation(),input.presetId(),input.choice()));}
    @PostMapping(consumes="application/json") ResponseEntity<?> start(@AuthenticationPrincipal SessionPrincipal p,@RequestBody String raw,HttpServletRequest r){query(r);return ok(service.start(p.userId(),DeloadPeriodRequests.start(raw)));}
    private static void query(HttpServletRequest r){if(r.getQueryString()!=null&&!r.getQueryString().isEmpty())throw DeloadPeriodFailure.invalid();}
    private static void read(HttpServletRequest r){query(r);rejectBody(r);}
    private static void rejectBody(HttpServletRequest r){if(r.getContentLengthLong()>0||r.getHeader("Transfer-Encoding")!=null)throw DeloadPeriodFailure.invalid();}
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}
