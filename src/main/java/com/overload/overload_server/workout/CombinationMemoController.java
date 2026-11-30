package com.overload.overload_server.workout;

import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/exercise-combination-memos/{exerciseId}")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CombinationMemoController {
    private final CombinationMemoService memos;

    CombinationMemoController(CombinationMemoService memos) { this.memos = memos; }

    @GetMapping
    ResponseEntity<CombinationMemoService.View> get(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String exerciseId, HttpServletRequest request) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) {
            throw CombinationMemoRequests.invalid();
        }
        var combination = CombinationMemoRequests.combination(exerciseId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memos.get(principal.userId(), combination));
    }

    @PutMapping(consumes = "application/json")
    ResponseEntity<CombinationMemoService.Result> put(@AuthenticationPrincipal SessionPrincipal principal,
            @PathVariable String exerciseId, @RequestBody String body, HttpServletRequest request) {
        var combination = CombinationMemoRequests.combination(exerciseId, request);
        var edit = CombinationMemoRequests.edit(body);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memos.put(principal.userId(), combination, edit));
    }
}
