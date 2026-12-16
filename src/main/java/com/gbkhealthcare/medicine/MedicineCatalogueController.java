package com.gbkhealthcare.medicine;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("gbkMedicineCatalogueControllerV2")
@RequestMapping("/api/medicines")
@ConditionalOnProperty(name = "gbk.medicine.catalogue.enabled", havingValue = "true")
public class MedicineCatalogueController {
    private final MedicineCatalogueService catalogue;

    public MedicineCatalogueController(MedicineCatalogueService catalogue) {
        this.catalogue = catalogue;
    }

    @GetMapping("/search")
    public List<MedicineCatalogueEntry> search(@AuthenticationPrincipal Jwt jwt,
            @RequestParam("q") String query,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return catalogue.search(jwt, query, limit);
    }

    @GetMapping("/{code}")
    public MedicineCatalogueEntry details(@AuthenticationPrincipal Jwt jwt,
            @PathVariable("code") String code) {
        return catalogue.details(jwt, code);
    }
}
