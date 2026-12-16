package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/nursing")
public class NursingController {
    private final StaffAccessService access;
    private final NursingService nursing;
    public NursingController(StaffAccessService access, NursingService nursing) { this.access = access; this.nursing = nursing; }
    @GetMapping("/queue") public List<NursingQueueItemResponse> queue(@AuthenticationPrincipal Jwt jwt) { requireNurse(jwt); return nursing.activeQueue(); }
    @GetMapping("/visits/{visitId}/intake-context")
    public ResponseEntity<NursingEncounterContext> encounterContext(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long visitId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(nursing.encounterContext(visitId, requireNurse(jwt)));
    }

    @PostMapping("/queue/{queueId}/claim") public NursingQueueItemResponse claim(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) { return nursing.claim(queueId, requireNurse(jwt)); }
    @PostMapping("/queue/{queueId}/release") public NursingQueueItemResponse release(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) { return nursing.releaseClaim(queueId, requireNurse(jwt)); }
    @GetMapping("/queue/{queueId}/intakes") public List<NursingIntakeResponse> history(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) { return nursing.intakeHistory(queueId, requireNurse(jwt)); }
    @PostMapping("/queue/{queueId}/intakes") @ResponseStatus(HttpStatus.CREATED)
    public NursingIntakeResponse save(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId, @Valid @RequestBody NursingIntakeRequest request) { return nursing.saveIntake(queueId, requireNurse(jwt), request); }
    @GetMapping("/queue/{queueId}/audit") public List<NursingAuditEventResponse> audit(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) { return nursing.auditHistory(queueId, requireNurse(jwt)); }
    @PostMapping("/queue/{queueId}/handoff") public NursingHandoffResponse handoff(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) { return nursing.handoff(queueId, requireNurse(jwt)); }
    @GetMapping("/queue/{queueId}/shared-vitals")
    public ResponseEntity<SharedNursingVitals> sharedVitals(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId) {
        SharedNursingVitals result = nursing.sharedVitals(queueId, requireNurse(jwt));
        return result == null ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
    @PostMapping("/queue/{queueId}/shared-vitals/handoff")
    public NursingHandoffResponse handoffSharedVitals(@AuthenticationPrincipal Jwt jwt, @PathVariable Long queueId,
            @Valid @RequestBody SharedVitalsRequest request) {
        return nursing.handoffSharedVitals(queueId, requireNurse(jwt), request);
    }
    private StaffAccount requireNurse(Jwt jwt) { return access.requireRole(jwt, StaffRole.NURSE); }
}
