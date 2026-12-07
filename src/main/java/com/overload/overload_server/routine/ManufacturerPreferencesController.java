package com.overload.overload_server.routine;

import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workout-settings/manufacturers")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ManufacturerPreferencesController {
    private final ManufacturerPreferences preferences;

    ManufacturerPreferencesController(ManufacturerPreferences preferences) {
        this.preferences = preferences;
    }

    @GetMapping
    ResponseEntity<ManufacturerPreferences.View> get(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) {
        RoutineController.validate(request, true);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(preferences.get(principal.userId()));
    }

    @PutMapping(consumes = "application/json")
    ResponseEntity<ManufacturerPreferences.View> put(@AuthenticationPrincipal SessionPrincipal principal,
            HttpServletRequest request, @RequestBody String raw) {
        RoutineController.validate(request, false);
        var body = RoutineRequests.parse(raw);
        RoutineRequests.fields(body, "dataGeneration", "expectedVersion", "useAll", "selectedIds");
        if (!body.get("useAll").isBoolean()) throw RoutineRequests.invalid();
        var selected = new HashSet<UUID>();
        for (var item : RoutineRequests.array(body, "selectedIds")) {
            if (!item.isString() || !selected.add(RoutineRequests.uuid(item.asString()))) throw RoutineRequests.invalid();
        }
        var result = preferences.save(principal.userId(), RoutineRequests.counter(body, "dataGeneration"),
                RoutineRequests.counter(body, "expectedVersion"), body.get("useAll").asBoolean(), selected);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
