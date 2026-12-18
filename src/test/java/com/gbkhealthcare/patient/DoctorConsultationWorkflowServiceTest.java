package com.gbkhealthcare.patient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gbkhealthcare.auth.Doctor;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

// Real, isolated database transactions. No application production datasource.
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:clinical-workflow-safety;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DoctorOpdService.class, DoctorClinicalOrderService.class, DoctorConsultationWorkflowService.class,
        DoctorConsultationWorkflowServiceTest.JsonConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DoctorConsultationWorkflowServiceTest {
    @TestConfiguration
    static class JsonConfig {
        @Bean ObjectMapper workflowMapper() { return new ObjectMapper().findAndRegisterModules(); }
    }

    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DoctorOpdService opd;
    @Autowired DoctorClinicalOrderService orders;
    @Autowired DoctorConsultationWorkflowService workflow;
    @Autowired DoctorOpdAuditEventRepository opdAudit;
    @Autowired ClinicalOrderAuditEventRepository orderAudit;

    private record Fixture(Jwt jwt, Long queueId, Long visitId, Long followUpId) {}

    @Test void failedLinkedFollowUpCompletionRollsBackPrescriptionNotesAndAudits() {
        Fixture f = fixture(true);
        var rx = orders.createPrescription(f.jwt, f.queueId, prescription());
        var review = workflow.review(f.jwt, f.queueId);
        var original = opd.consultation(f.jwt, f.queueId);
        long originalOpdAudit = opdAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size(), originalOrderAudit = orderAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size();
        var request = new DoctorConsultationWorkflowService.CompleteRequest(
                review.notesToken(), review.reviewToken(), draft("Reviewed synthetic notes"));

        // Initial prescription signing must not be possible separately via the old API route.
        assertConflict(() -> orders.signReplacement(f.jwt, f.queueId, rx.id(), rx.discardToken()));
        // The deliberately inconsistent source follow-up fails after the signing writes.
        assertConflict(() -> workflow.complete(f.jwt, f.queueId, request));
        assertEquals(original, opd.consultation(f.jwt, f.queueId));
        assertEquals(Prescription.State.DRAFT, orders.prescriptions(f.jwt, f.queueId, true).get(0).status());
        assertEquals(originalOpdAudit, opdAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size());
        assertEquals(originalOrderAudit, orderAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size());
        assertEquals("SCHEDULED", followUpStatus(f));

        new TransactionTemplate(transactions).executeWithoutResult(tx ->
                em.find(PatientFollowUp.class, f.followUpId).markInProgress(LocalDateTime.now()));
        var fresh = workflow.review(f.jwt, f.queueId);
        var confirmed = new DoctorConsultationWorkflowService.CompleteRequest(
                fresh.notesToken(), fresh.reviewToken(), draft("Reviewed synthetic notes"));
        var signed = workflow.complete(f.jwt, f.queueId, confirmed);
        assertEquals("SIGNED", signed.consultationStatus());
        assertEquals("PENDING", signed.checkoutStatus());
        assertEquals("Reviewed synthetic notes", signed.diagnosis());
        assertEquals(Prescription.State.SIGNED, orders.prescriptions(f.jwt, f.queueId, true).get(0).status());
        assertEquals("COMPLETED", followUpStatus(f));
        long signedAudit = opdAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size(), signedOrderAudit = orderAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size();
        assertConflict(() -> workflow.complete(f.jwt, f.queueId, confirmed));
        var persisted = opd.consultation(f.jwt, f.queueId);
        assertEquals(signed.notesToken(), persisted.notesToken());
        assertEquals("SIGNED", persisted.consultationStatus());
        assertNotNull(persisted.signedAt());
        assertEquals(signedAudit, opdAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size());
        assertEquals(signedOrderAudit, orderAudit.findAllByPatientVisitIdOrderByOccurredAtAscIdAsc(f.visitId()).size());
    }

    @Test void staleNotesAndChangedReviewCannotOverwriteCurrentRecord() {
        Fixture f = fixture(false);
        var old = opd.consultation(f.jwt, f.queueId);
        var saved = workflow.save(f.jwt, f.queueId,
                new DoctorConsultationWorkflowService.SaveRequest(old.notesToken(), draft("Tab A")));
        assertNotEquals(old.notesToken(), saved.notesToken());
        assertConflict(() -> workflow.save(f.jwt, f.queueId,
                new DoctorConsultationWorkflowService.SaveRequest(old.notesToken(), draft("Tab B"))));
        assertEquals("Tab A", opd.consultation(f.jwt, f.queueId).diagnosis());
        var review = workflow.review(f.jwt, f.queueId);
        orders.createPrescription(f.jwt, f.queueId, prescription());
        assertConflict(() -> workflow.complete(f.jwt, f.queueId,
                new DoctorConsultationWorkflowService.CompleteRequest(review.notesToken(), review.reviewToken(), draft("Old review"))));
        assertEquals("Tab A", opd.consultation(f.jwt, f.queueId).diagnosis());
        assertEquals(Prescription.State.DRAFT, orders.prescriptions(f.jwt, f.queueId, true).get(0).status());
    }

    @Test void completionWithoutPrescriptionIsSupported() {
        Fixture f = fixture(false);
        var review = workflow.review(f.jwt, f.queueId);
        var signed = workflow.complete(f.jwt, f.queueId,
                new DoctorConsultationWorkflowService.CompleteRequest(review.notesToken(), review.reviewToken(), draft("Synthetic")));
        assertEquals("SIGNED", signed.consultationStatus());
        assertEquals("PENDING", signed.checkoutStatus());
        assertTrue(orders.prescriptions(f.jwt, f.queueId, true).isEmpty());
    }

    private String followUpStatus(Fixture f) {
        return new TransactionTemplate(transactions).execute(tx -> em.find(PatientFollowUp.class, f.followUpId).getStatus());
    }
    private static void assertConflict(Runnable action) {
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, action::run).getStatusCode());
    }
    private static ConsultationDraftRequest draft(String diagnosis) {
        return new ConsultationDraftRequest("Synthetic complaint", null, null, null, null, null, null,
                diagnosis, null, null, null);
    }
    // Test-only record, not a real medicine or treatment recommendation.
    private static PrescriptionRequest prescription() {
        return new PrescriptionRequest(null, List.of(new PrescriptionItemRequest("Synthetic medicine",
                "Test dose", "Test route", "Test frequency", "Test duration", BigDecimal.ONE, null,
                LocalDate.of(2026, 12, 18))), null);
    }

    private Fixture fixture(boolean linked) {
        return new TransactionTemplate(transactions).execute(tx -> {
            var at = LocalDateTime.of(2026, 12, 18, 9, 0);
            Doctor doctor = new Doctor();
            doctor.setFullName("Synthetic Doctor");
            doctor.setEmail(UUID.randomUUID() + "@example.test");
            doctor.setPasswordHash("test-only-hash");
            doctor.setEnabled(true);
            doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
            em.persist(doctor);
            Patient patient = new Patient();
            patient.setFullName("Synthetic patient");
            patient.setAge(40);
            patient.setGender("Other");
            patient.setVisitDate(at.toLocalDate());
            patient.setPhone("9000000000");
            patient.setEmail(UUID.randomUUID() + "@example.test");
            patient.setDoctor(doctor.getFullName());
            patient.setDoctorAccount(doctor);
            em.persist(patient);
            PatientVisit visit = visit(patient, doctor, 2, at);
            visit.setEncounterStatus("IN_CONSULTATION");
            visit.setConsultationStatus("DRAFT");
            visit.setDiagnosis("Original synthetic notes");
            PatientFollowUp followUp = null;
            if (linked) {
                var prior = visit(patient, doctor, 1, at.minusDays(1));
                em.persist(prior);
                followUp = new PatientFollowUp();
                followUp.setVisit(prior);
                followUp.setFollowUpDate(at.toLocalDate());
                followUp.setStatus("SCHEDULED");
                em.persist(followUp);
                visit.setSourceFollowUp(followUp);
            }
            em.persist(visit);
            var nursing = new NursingQueueEntry(visit);
            em.persist(nursing);
            var queue = new DoctorQueueEntry(nursing, visit, doctor, at);
            queue.claim(at);
            queue.start(at.plusMinutes(1));
            em.persist(queue);
            em.flush();
            Jwt jwt = Jwt.withTokenValue("test-only").header("alg", "HS256")
                    .subject(doctor.getEmail()).claim("doctorId", doctor.getId()).build();
            return new Fixture(jwt, queue.getId(), visit.getId(), followUp == null ? null : followUp.getId());
        });
    }

    private static PatientVisit visit(Patient patient, Doctor doctor, int number, LocalDateTime at) {
        var visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setAssignedDoctor(doctor);
        visit.setVisitNumber(number);
        visit.setVisitDate(at.toLocalDate());
        visit.setCreatedAt(at);
        return visit;
    }
}
