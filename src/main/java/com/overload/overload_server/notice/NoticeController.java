package com.overload.overload_server.notice;

import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.security.SessionPrincipal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notices")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class NoticeController {
    private final NoticeService notices;

    NoticeController(NoticeService notices) {
        this.notices = notices;
    }

    @GetMapping
    ResponseEntity<NoticeService.ListView> list(@AuthenticationPrincipal SessionPrincipal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notices.list(principal.userId()));
    }

    @GetMapping("/{id}")
    ResponseEntity<?> detail(@AuthenticationPrincipal SessionPrincipal principal, @PathVariable UUID id) {
        return notices.detail(principal.userId(), id)
                .map(detail -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detail))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }

    @PutMapping("/{id}/read")
    ResponseEntity<Void> markRead(@AuthenticationPrincipal SessionPrincipal principal, @PathVariable UUID id,
                                   @RequestBody ReadRequest body) {
        if (PublicDemoAccount.is(principal.userId())) {
            return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
        }
        if (!principal.userId().equals(body.expectedUserId())) {
            return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).build();
        }
        if (body.revision() <= 0) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        int status = switch (notices.markRead(principal.userId(), id, body.revision())) {
            case CONFIRMED -> 204;
            case NOT_FOUND -> 404;
            case REVISION_CHANGED -> 409;
        };
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    record ReadRequest(UUID expectedUserId, int revision) {}
}
