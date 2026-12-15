package com.overload.overload_server.workoutsession;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.security.AuthDeviceSessions;
import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workout-sessions")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WorkoutSessionController {
    private final WorkoutSessionService service;
    private final WorkoutSnapshotService snapshots;
    private final WorkoutRecordService records;
    private final WorkoutReviewService reviews;
    private final RecentWorkoutPerformance recent;
    private final AuthDeviceSessions devices;
    private final boolean averageBpmEnabled;
    WorkoutSessionController(WorkoutSessionService service,WorkoutSnapshotService snapshots,WorkoutRecordService records,WorkoutReviewService reviews,RecentWorkoutPerformance recent,AuthDeviceSessions devices,
            @Value("${OVERLOAD_CARDIO_AVERAGE_BPM_ENABLED:false}") boolean averageBpmEnabled) { this.service = service; this.snapshots=snapshots;this.records=records;this.reviews=reviews;this.recent=recent;this.devices=devices; this.averageBpmEnabled=averageBpmEnabled; }

    @PostMapping(value="/recent-performance/lookup", consumes="application/json")
    ResponseEntity<RecentWorkoutPerformance.View<RecentWorkoutPerformance.Item>> recentPerformance(
            @AuthenticationPrincipal SessionPrincipal principal, @RequestBody String body, HttpServletRequest request) {
        validate(request, false);
        return ok(recent.lookup(principal.userId(), WorkoutSessionRequests.recentPerformance(body)));
    }

    @PostMapping(value="/recent-cardio/lookup", consumes="application/json")
    ResponseEntity<RecentWorkoutPerformance.View<RecentWorkoutPerformance.CardioItem>> recentCardio(
            @AuthenticationPrincipal SessionPrincipal principal, @RequestBody String body, HttpServletRequest request) {
        validate(request, false);
        return ok(recent.cardio(principal.userId(), WorkoutSessionRequests.recentCardio(body), averageBpmEnabled));
    }
    @GetMapping("/{id}/weight-review")
    ResponseEntity<WorkoutReviewService.View> weightReview(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String id,HttpServletRequest request){validate(request,true);return ok(reviews.get(p.userId(),WorkoutSessionRequests.uuid(id)));}
    @PostMapping(value="/{id}/weight-review-approvals",consumes="application/json")
    ResponseEntity<WorkoutReviewService.View> approveReview(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String id,@RequestBody String body,HttpServletRequest request){validate(request,false);return ok(reviews.approve(p.userId(),WorkoutSessionRequests.uuid(id),WorkoutReviewService.parse(body)));}
    @PatchMapping(value="/{id}/records",consumes="application/json")
    ResponseEntity<WorkoutRecordData.Ack> edit(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,
            @RequestBody String body,HttpServletRequest request) {
        validate(request,false);return ok(records.edit(principal.userId(),WorkoutSessionRequests.uuid(id),WorkoutRecordRequests.edit(body, averageBpmEnabled)));
    }
    @DeleteMapping(value="/{id}",consumes="application/json")
    ResponseEntity<WorkoutRecordData.Ack> delete(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,
            @RequestBody String body,HttpServletRequest request) {
        validate(request,false);return ok(records.delete(principal.userId(),WorkoutSessionRequests.uuid(id),WorkoutRecordRequests.delete(body)));
    }
    @PostMapping(value="/{id}/closed-approval-resolutions",consumes="application/json")
    ResponseEntity<WorkoutRecordData.ResolutionAck> resolveClosed(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,
            @RequestBody String body,HttpServletRequest request) {
        validate(request,false);return ok(snapshots.resolveClosed(principal.userId(),WorkoutSessionRequests.uuid(id),WorkoutRecordRequests.resolve(body)));
    }
    @GetMapping("/{id}/progress-assessment")
    ResponseEntity<WorkoutRecordData.ProgressAssessment> progressAssessment(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,HttpServletRequest request) {
        validate(request,true);return ok(records.progressAssessment(principal.userId(),WorkoutSessionRequests.uuid(id)));
    }
    @GetMapping("/{id}/benchmarks")
    ResponseEntity<WorkoutBenchmarks.View> benchmarks(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,HttpServletRequest request) {
        validate(request,true);return ok(records.benchmarks(principal.userId(),WorkoutSessionRequests.uuid(id)));
    }
    @GetMapping("/{id}/record-change-events")
    ResponseEntity<WorkoutRecordData.Changes> changes(@AuthenticationPrincipal SessionPrincipal principal,@PathVariable String id,HttpServletRequest request) {
        validate(request,true);return ok(records.changes(principal.userId(),WorkoutSessionRequests.uuid(id)));
    }
    @PostMapping(value="/{id}/finish",consumes="application/json")
    ResponseEntity<WorkoutSnapshotData.FinishAck> finish(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id,HttpServletRequest request) {
        validate(request,false);
        var input = WorkoutSnapshotRequests.finish(snapshotBody(request), averageBpmEnabled);
        requireDevice(principal, request, input.state().editorDeviceId());
        return ok(snapshots.finish(principal.userId(),WorkoutSessionRequests.uuid(id),input));
    }
    @PutMapping(value="/{id}/snapshot",consumes="application/json")
    ResponseEntity<WorkoutSnapshotData.Ack> snapshot(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id,HttpServletRequest request){
        validate(request,false);
        var input = WorkoutSnapshotRequests.save(snapshotBody(request), averageBpmEnabled);
        requireDevice(principal, request, input.editorDeviceId());
        return ok(snapshots.save(principal.userId(),WorkoutSessionRequests.uuid(id),input));
    }
    private static String snapshotBody(HttpServletRequest request) {
        int max = WorkoutSnapshotRequests.MAX_SNAPSHOT_BYTES;
        try {
            byte[] body = request.getInputStream().readNBytes(max + 1);
            if (body.length > max) throw WorkoutSnapshotRequests.invalid();
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(body)).toString();
        } catch (java.io.IOException error) {
            throw WorkoutSnapshotRequests.invalid();
        }
    }

    @PostMapping(value="/{id}/approval-resolutions",consumes="application/json")
    ResponseEntity<WorkoutSnapshotData.Resolution> resolve(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id,@RequestBody String body,HttpServletRequest request){
        validate(request,false);
        var input = WorkoutSnapshotRequests.resolve(body);
        requireDevice(principal, request, input.editorDeviceId());
        return ok(snapshots.resolve(principal.userId(),WorkoutSessionRequests.uuid(id),input));
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<WorkoutSessionResponses.Detail> start(@AuthenticationPrincipal SessionPrincipal principal,
            @RequestBody String body, HttpServletRequest request) {
        validate(request, false);
        var input = WorkoutSessionRequests.start(body);
        requireDevice(principal, request, input.editorDeviceId());
        var result = service.start(principal.userId(), input);
        return result.created() ? ResponseEntity.created(URI.create("/api/v1/workout-sessions/" + result.session().id()))
                .cacheControl(CacheControl.noStore()).body(result.session()) : ok(result.session());
    }
    @PostMapping(value="/deload",consumes="application/json")
    ResponseEntity<WorkoutSessionResponses.Detail> startDeload(@AuthenticationPrincipal SessionPrincipal p,@RequestBody String body,HttpServletRequest request) {
        validate(request,false);
        var input = WorkoutSessionRequests.deloadStart(body);
        requireDevice(p, request, input.facts().editorDeviceId());
        var result=service.startDeload(p.userId(),input);
        return result.created()?ResponseEntity.created(URI.create("/api/v1/workout-sessions/"+result.session().id())).cacheControl(CacheControl.noStore()).body(result.session()):ok(result.session());
    }
    @PostMapping(value="/{id}/abandon",consumes="application/json")
    ResponseEntity<WorkoutSessionResponses.Detail> abandon(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id, @RequestBody String body, HttpServletRequest request) {
        validate(request, false);
        var input = WorkoutSessionRequests.abandon(body);
        requireDevice(principal, request, input.device());
        return ok(service.abandon(principal.userId(), WorkoutSessionRequests.uuid(id), input));
    }
    @GetMapping("/deload/{period}") ResponseEntity<?> period(@AuthenticationPrincipal SessionPrincipal p,@PathVariable String period,HttpServletRequest request){validate(request,true);return ok(service.period(p.userId(),WorkoutSessionRequests.uuid(period)));}
    @GetMapping("/active")
    ResponseEntity<WorkoutSessionResponses.Active> active(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) {
        validate(request, true); return ok(service.active(principal.userId()));
    }
    @GetMapping("/closed")
    ResponseEntity<WorkoutSessionResponses.ClosedPage> closed(@AuthenticationPrincipal SessionPrincipal principal,
            @RequestParam org.springframework.util.MultiValueMap<String,String> query,HttpServletRequest request) {
        if(request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null)throw WorkoutSessionRequests.invalid();
        return ok(service.closed(principal.userId(),ClosedRecordQuery.parse(query)));
    }
    @GetMapping("/closed/routine-candidates")
    ResponseEntity<WorkoutSessionResponses.RoutineCandidates> routineCandidates(@AuthenticationPrincipal SessionPrincipal principal,
            @RequestParam org.springframework.util.MultiValueMap<String,String> query, HttpServletRequest request) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) throw WorkoutSessionRequests.invalid();
        return ok(service.routineCandidates(principal.userId(), ClosedRecordQuery.Routines.parse(query)));
    }
    @GetMapping("/{id}")
    ResponseEntity<WorkoutSessionResponses.Detail> detail(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id, HttpServletRequest request) {
        validate(request, true); return ok(service.detail(principal.userId(), WorkoutSessionRequests.uuid(id)));
    }
    @PostMapping(value = "/{id}/takeover", consumes = "application/json")
    ResponseEntity<WorkoutSessionResponses.Detail> takeover(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String id, @RequestBody String body, HttpServletRequest request) {
        validate(request, false);
        return ok(service.takeover(principal.userId(), WorkoutSessionRequests.uuid(id), WorkoutSessionRequests.takeover(body)));
    }
    private static <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }

    private void requireDevice(SessionPrincipal principal, HttpServletRequest request, UUID claim) {
        var owner = principal.userId();
        if (PublicDemoAccount.is(owner) && !claim.equals(devices.currentDevice(owner, request.getSession(false).getId()))) {
            throw new WorkoutSessionFailure(WorkoutSessionFailure.Reason.EDITOR_OWNERSHIP_LOST);
        }
    }
    private static void validate(HttpServletRequest request, boolean read) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()
                || read && (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null)) throw WorkoutSessionRequests.invalid();
    }
}
