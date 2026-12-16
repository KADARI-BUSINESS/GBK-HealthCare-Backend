package com.gbkhealthcare.medicine;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MedicineCatalogueServiceTest {
    private DoctorRepository doctors;
    private Doctor doctor;
    private MedicineCatalogueService service;
    private Jwt jwt;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medicine_import_history (id BIGINT PRIMARY KEY, source_version DATE NOT NULL)");
        jdbc.execute("""
                CREATE TABLE medicine_generic (
                  generic_code VARCHAR(24) PRIMARY KEY, generic_name VARCHAR_IGNORECASE(512),
                  substance_names VARCHAR_IGNORECASE(512), dosage_form VARCHAR(255),
                  administration_routes VARCHAR(255))
                """);
        jdbc.execute("""
                CREATE TABLE medicine_master (
                  medicine_code VARCHAR(24) PRIMARY KEY, medicine_name VARCHAR_IGNORECASE(255),
                  product_name VARCHAR_IGNORECASE(255), manufacturer VARCHAR(255),
                  generic_code VARCHAR(24) REFERENCES medicine_generic(generic_code),
                  source_licence_status VARCHAR(32), catalogue_enabled BOOLEAN,
                  source_import_id BIGINT REFERENCES medicine_import_history(id))
                """);
        jdbc.update("INSERT INTO medicine_import_history VALUES (?,?)", 1L, LocalDate.of(2026, 12, 15));
        jdbc.update("INSERT INTO medicine_generic VALUES (?,?,?,?,?)", "11", "Acetaminophen 650 mg oral tablet",
                "Acetaminophen", "Oral tablet", "Oral route");
        jdbc.update("INSERT INTO medicine_master VALUES (?,?,?,?,?,?,?,?)", "1148541000189109",
                "Dolo 650 mg oral tablet", "Dolo", "Micro Labs Limited", "11", "UNKNOWN", true, 1L);
        jdbc.update("INSERT INTO medicine_master VALUES (?,?,?,?,?,?,?,?)", "123456789012345678",
                "Dolo 650 test fixture", "Dolo test", "Synthetic supplier", "11", "UNKNOWN", true, 1L);
        jdbc.update("INSERT INTO medicine_master VALUES (?,?,?,?,?,?,?,?)", "999",
                "Dolo disabled", "Dolo", "Synthetic supplier", "11", "UNKNOWN", false, 1L);

        doctors = mock(DoctorRepository.class);
        doctor = new Doctor();
        doctor.setId(7L);
        doctor.setEmail("doctor@example.test");
        doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        jwt = Jwt.withTokenValue("synthetic").header("alg", "HS256").subject("doctor@example.test")
                .claim("doctorId", 7L).claim("scope", "DOCTOR").build();
        service = new MedicineCatalogueService(new NamedParameterJdbcTemplate(ds), doctors);
    }

    @Test void prefixSearchReturnsMetadataAndHidesDisabledRecords() {
        var result = service.search(jwt, " dolo ", 20);
        assertEquals(2, result.size());
        assertEquals("1148541000189109", result.get(0).medicineCode());
        assertEquals("Micro Labs Limited", result.get(0).manufacturer());
        assertEquals("UNKNOWN", result.get(0).sourceLicenceStatus());
        assertEquals(LocalDate.of(2026, 12, 15), result.get(0).sourceVersion());
    }

    @Test void genericSearchAndLimit() {
        assertEquals(2, service.search(jwt, "Acetaminophen", 20).size());
        assertEquals(1, service.search(jwt, "Dolo", 1).size());
    }

    @Test void exactCodeAndDetailsPreserveStringIdentifier() {
        String code = "123456789012345678";
        assertEquals(code, service.search(jwt, code, 20).get(0).medicineCode());
        assertEquals(code, service.details(jwt, code).medicineCode());
    }

    @Test void wildcardAndSqlTextDoNotBroadenSearch() {
        assertTrue(service.search(jwt, "%_", 20).isEmpty());
        assertTrue(service.search(jwt, "!' OR 1=1", 20).isEmpty());
        assertTrue(service.search(jwt, "unknown fixture", 20).isEmpty());
    }

    @Test void invalidInputsAndMissingOrDisabledMedicine() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.search(jwt, " ", 20));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.search(jwt, "Dolo", 31));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.search(jwt, "x".repeat(101), 20));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.details(jwt, "1 OR 1=1"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.details(jwt, "999"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.details(jwt, "123"));
    }

    @Test void activeApprovalAndJwtIdentityAreRequired() {
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.search(null, "Dolo", 20));
        doctor.setEnabled(false);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.search(jwt, "Dolo", 20));
        doctor.setEnabled(true);
        doctor.setApprovalStatus(Doctor.ApprovalStatus.PENDING);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.details(jwt, "1148541000189109"));
        doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        doctor.setEmail("other@example.test");
        assertStatus(HttpStatus.FORBIDDEN, () -> service.search(jwt, "Dolo", 20));
    }

    private static void assertStatus(HttpStatus status, Runnable action) {
        assertEquals(status, assertThrows(ResponseStatusException.class, action::run).getStatusCode());
    }
}
