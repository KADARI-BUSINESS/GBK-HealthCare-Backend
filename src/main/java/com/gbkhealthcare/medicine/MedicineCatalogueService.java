package com.gbkhealthcare.medicine;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(name = "gbk.medicine.catalogue.enabled", havingValue = "true")
public class MedicineCatalogueService {
    private static final String SELECT = """
            SELECT m.medicine_code, m.medicine_name, m.product_name, m.manufacturer,
                   g.generic_code, g.generic_name, g.substance_names, g.dosage_form,
                   g.administration_routes, m.source_licence_status, h.source_version
            FROM medicine_master m
            JOIN medicine_generic g ON g.generic_code = m.generic_code
            JOIN medicine_import_history h ON h.id = m.source_import_id
            WHERE m.catalogue_enabled = TRUE
            """;

    private static final String SEARCH = SELECT + """
              AND (m.medicine_name LIKE :prefix ESCAPE '!'
                   OR m.product_name LIKE :prefix ESCAPE '!'
                   OR g.generic_name LIKE :prefix ESCAPE '!'
                   OR g.substance_names LIKE :prefix ESCAPE '!'
                   OR m.medicine_code = :query)
            ORDER BY CASE
                WHEN m.medicine_code = :query THEN 0
                WHEN m.medicine_name = :query THEN 1
                WHEN m.product_name = :query THEN 2
                WHEN m.medicine_name LIKE :prefix ESCAPE '!' THEN 3
                WHEN m.product_name LIKE :prefix ESCAPE '!' THEN 4
                ELSE 5 END,
                m.medicine_name, m.medicine_code
            LIMIT :limit
            """;

    private static final RowMapper<MedicineCatalogueEntry> MAPPER = (rs, row) ->
            new MedicineCatalogueEntry(
                    rs.getString("medicine_code"), rs.getString("medicine_name"),
                    rs.getString("product_name"), rs.getString("manufacturer"),
                    rs.getString("generic_code"), rs.getString("generic_name"),
                    rs.getString("substance_names"), rs.getString("dosage_form"),
                    rs.getString("administration_routes"), rs.getString("source_licence_status"),
                    rs.getObject("source_version", LocalDate.class));

    private final NamedParameterJdbcTemplate jdbc;
    private final DoctorRepository doctors;

    public MedicineCatalogueService(NamedParameterJdbcTemplate jdbc, DoctorRepository doctors) {
        this.jdbc = jdbc;
        this.doctors = doctors;
    }

    public List<MedicineCatalogueEntry> search(Jwt jwt, String text, int limit) {
        requireActiveDoctor(jwt);
        String query = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (query.length() < 2 || query.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search must contain 2 to 100 characters.");
        }
        if (limit < 1 || limit > 30) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limit must be between 1 and 30.");
        }
        String prefix = query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return jdbc.query(SEARCH, Map.of("query", query, "prefix", prefix, "limit", limit), MAPPER);
    }

    public MedicineCatalogueEntry details(Jwt jwt, String code) {
        requireActiveDoctor(jwt);
        if (code == null || !code.matches("[0-9]{1,24}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid medicine code.");
        }
        return jdbc.query(SELECT + " AND m.medicine_code = :code", Map.of("code", code), MAPPER).stream()
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Medicine not found."));
    }

    // Match DoctorOpdService and DoctorClinicalOrderService's account checks.
    private void requireActiveDoctor(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor authentication is required.");
        }
        Long id = null;
        try {
            Object claim = jwt.getClaims().get("doctorId");
            if (claim instanceof Number number) {
                id = new BigDecimal(number.toString()).longValueExact();
            }
        } catch (RuntimeException ignored) {
            // Invalid numeric identity is rejected below.
        }
        if (id == null || id < 1) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A valid Doctor identity is required.");
        }
        doctors.findById(id).filter(Doctor::isEnabled)
                .filter(d -> d.getApprovalStatus() == Doctor.ApprovalStatus.APPROVED)
                .filter(d -> d.getEmail().equalsIgnoreCase(jwt.getSubject()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Active approved Doctor account not found."));
    }
}
