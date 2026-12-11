package com.gbkhealthcare.patient;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/staff/opd")
public class StaffOpdOverviewController {
    private final StaffOpdOverviewService service;

    public StaffOpdOverviewController(StaffOpdOverviewService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    public ResponseEntity<StaffOpdOverviewResponse> overview(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.overview(jwt));
    }
}
