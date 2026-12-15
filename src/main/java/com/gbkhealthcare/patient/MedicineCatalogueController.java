package com.gbkhealthcare.patient;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Local-test-only read API. Existing SecurityConfig requires SCOPE_DOCTOR for /api/**. */
@RestController
@Profile("opd-test")
@ConditionalOnProperty(name = "gbk.medicine-catalog.enabled", havingValue = "true")
@RequestMapping("/api/doctor-opd/medicine-catalogue")
public class MedicineCatalogueController {
    private final JdbcTemplate jdbc;
    public MedicineCatalogueController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Medicine(String sourceCode, String brandName, String productName,
            String genericName, String ingredientNames, String supplierName,
            String formNames, String routeNames, String sourceLicenseStatus, String sourceUpdated) {}
    public record SearchResult(List<Medicine> items, int page, int size, boolean hasMore) {}

    static String prefix(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    @GetMapping("/search")
    public SearchResult search(@RequestParam("q") String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        String term = query.strip();
        if (term.length() < 2 || term.length() > 100 || page < 0 || page > 500 || size < 1 || size > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid medicine search parameters");
        }
        if (!"gbk_healthcare_opd_test".equals(jdbc.queryForObject("SELECT DATABASE()", String.class))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Local test database required");
        }
        String p = prefix(term);
        List<Medicine> rows = jdbc.query("""
            SELECT source_code, brand_name, product_name, generic_name, ingredient_names,
                   supplier_name, form_names, route_names, source_license_status, source_updated
            FROM medicine_catalog_search
            WHERE brand_name LIKE ? ESCAPE '!' OR product_name LIKE ? ESCAPE '!'
               OR generic_name LIKE ? ESCAPE '!' OR synonym_name LIKE ? ESCAPE '!'
            ORDER BY CASE WHEN brand_name LIKE ? ESCAPE '!' THEN 0
                          WHEN product_name LIKE ? ESCAPE '!' THEN 1 ELSE 2 END,
                     brand_name, source_code
            LIMIT ? OFFSET ?
            """, (rs, row) -> new Medicine(rs.getString("source_code"),rs.getString("brand_name"),
                    rs.getString("product_name"),rs.getString("generic_name"),rs.getString("ingredient_names"),
                    rs.getString("supplier_name"),rs.getString("form_names"),rs.getString("route_names"),
                    rs.getString("source_license_status"),rs.getString("source_updated")),
                p,p,p,p,p,p,size+1,page*size);
        boolean more = rows.size() > size;
        return new SearchResult(List.copyOf(rows.subList(0, Math.min(rows.size(),size))),page,size,more);
    }
}
