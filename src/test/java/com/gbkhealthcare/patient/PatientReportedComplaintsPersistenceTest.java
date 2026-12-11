package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class PatientReportedComplaintsPersistenceTest {
    @Test
    void clinicalUpdatesLeaveTheInsertedComplaintAndAttributionIntact() throws SQLException {
        var dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:st03-complaint-isolation;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection()) {
            assertTrue(connection.getMetaData().getURL().startsWith("jdbc:h2:mem:st03-complaint-isolation"));
        }
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.connection.datasource", dataSource)
                .applySetting("hibernate.physical_naming_strategy",
                        org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy.class.getName())
                .applySetting("hibernate.hbm2ddl.auto", "create-drop")
                .applySetting("hibernate.hbm2ddl.halt_on_error", true)
                .build();
        try (var sessions = new MetadataSources(registry)
                .addAnnotatedClass(PatientVisit.class)
                .addAnnotatedClass(PatientFollowUp.class)
                .addAnnotatedClass(Patient.class)
                .addAnnotatedClass(Doctor.class)
                .buildMetadata().buildSessionFactory()) {
            LocalDateTime checkInTime = LocalDateTime.of(2026, 12, 5, 10, 0);
            Long visitId = sessions.fromTransaction(session -> {
                Patient patient = new Patient();
                patient.setFullName("Synthetic patient");
                patient.setAge(40);
                patient.setGender("Other");
                patient.setPhone("9000000000");
                patient.setDoctor("Synthetic doctor");
                patient.setVisitDate(LocalDate.of(2026, 12, 5));
                session.persist(patient);

                PatientVisit legacy = new PatientVisit();
                legacy.setPatient(patient);
                session.persist(legacy);

                PatientVisit visit = new PatientVisit("Original synthetic statement");
                visit.setPatient(patient);
                visit.setCreatedAt(checkInTime);
                visit.setCheckedInByStaffId(33L);
                session.persist(visit);
                return visit.getId();
            });

            sessions.inTransaction(session -> {
                PatientVisit visit = session.find(PatientVisit.class, visitId);
                assertEquals("Original synthetic statement", visit.getPatientReportedComplaints());
                visit.setChiefComplaints("Updated clinical summary");
                // Simulate stale state to prove Hibernate omits these fields from the SQL update.
                ReflectionTestUtils.setField(visit, "patientReportedComplaints", "Stale value");
                visit.setCheckedInByStaffId(99L);
                visit.setCreatedAt(checkInTime.plusHours(1));
            });

            sessions.inTransaction(session -> {
                PatientVisit visit = session.find(PatientVisit.class, visitId);
                assertEquals("Original synthetic statement", visit.getPatientReportedComplaints());
                assertEquals(33L, visit.getCheckedInByStaffId());
                assertEquals(checkInTime, visit.getCreatedAt());
                assertEquals("Updated clinical summary", visit.getChiefComplaints());
                assertNull(visit.getPatient().getChiefComplaints());
                assertEquals(1L, session.createSelectionQuery(
                        "select count(v) from PatientVisit v where v.patientReportedComplaints is null", Long.class)
                        .getSingleResult());
            });
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    @Test
    void blankTextNormalizesToNullIncludingBrowserWhitespace() {
        var request = new ReceptionCheckInRequest(EncounterType.NEW, 5L,
                "00000000-0000-4000-8000-000000000001", 7L, null, null, false, null, " \u00a0\uFEFF\t");
        assertNull(request.normalizedPatientReportedComplaints());
    }
}
