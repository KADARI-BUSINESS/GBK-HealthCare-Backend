package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:doctor-queue-active;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DoctorQueueEntryRepositoryTest {
    @Autowired private DoctorQueueEntryRepository queueRepository;
    @Autowired private PatientVisitRepository visitRepository;
    @PersistenceContext private EntityManager entityManager;
    @Autowired private NursingIntakeRecordRepository intakes;
    @Autowired private com.gbkhealthcare.auth.StaffAccountRepository staff;
    @Autowired private PrescriptionRepository prescriptions;
    @Autowired private InvestigationOrderRepository investigations;

    @Test
    void completionCountsUseEventDayAndDoctorAndIncludeAlreadyCheckedOutVisits() {
        Doctor doctor = saveDoctor("summary-doctor@example.test");
        Doctor other = saveDoctor("summary-other@example.test");
        Patient patient = savePatient(doctor);
        LocalDateTime start = LocalDateTime.of(2026, 12, 18, 0, 0);
        LocalDateTime end = start.plusDays(1);
        DoctorQueueEntry earlier = saveQueueEntry(patient, doctor, 1, start.minusDays(1), false, "CONSULTATION_SIGNED", "COMPLETE");
        earlier.getPatientVisit().setCheckoutCompletedAt(start);
        DoctorQueueEntry signed = saveQueueEntry(patient, doctor, 2, start.plusHours(2), false, "CONSULTATION_SIGNED", "PENDING");
        DoctorQueueEntry completed = saveQueueEntry(patient, doctor, 3, start.plusHours(3), false, "CONSULTATION_SIGNED", "COMPLETE");
        completed.getPatientVisit().setCheckoutCompletedAt(start.plusHours(4));
        DoctorQueueEntry tomorrow = saveQueueEntry(patient, doctor, 4, end.minusMinutes(10), false, "CONSULTATION_SIGNED", "COMPLETE");
        tomorrow.getPatientVisit().setCheckoutCompletedAt(end);
        DoctorQueueEntry unrelated = saveQueueEntry(patient, other, 5, start.plusHours(1), false, "CONSULTATION_SIGNED", "COMPLETE");
        unrelated.getPatientVisit().setCheckoutCompletedAt(start.plusHours(2));
        saveQueueEntry(patient, doctor, 6, start.plusHours(1), false, "WAITING", "PENDING");
        entityManager.flush();
        entityManager.clear();
        assertEquals(2L, queueRepository.countSignedBetween(doctor.getId(), start, end));
        assertEquals(2L, queueRepository.countCheckoutCompletedBetween(doctor.getId(), start, end));
        assertEquals(1L, queueRepository.countSignedBetween(other.getId(), start, end));
        assertEquals(1L, queueRepository.countCheckoutCompletedBetween(other.getId(), start, end));
        assertTrue(queueRepository.findActiveForDoctor(doctor.getId()).stream().anyMatch(q -> q.getId().equals(signed.getId())));
        assertTrue(queueRepository.findActiveForDoctor(doctor.getId()).stream().noneMatch(q -> q.getId().equals(completed.getId())));
        var pendingCheckout = visitRepository.findAllByConsultationStatusAndCheckoutStatusOrderByCreatedAtAsc("SIGNED", "PENDING");
        assertEquals(List.of(signed.getPatientVisit().getId()), pendingCheckout.stream().map(PatientVisit::getId).toList());
        assertTrue(org.hibernate.Hibernate.isInitialized(pendingCheckout.get(0).getPatient()));
        assertTrue(org.hibernate.Hibernate.isInitialized(pendingCheckout.get(0).getAssignedDoctor()));

    }

    @Test
    void activeQueueExcludesCompletedCheckoutAndPreservesPendingOrderingAndHistoryAccess() {
        Doctor assignedDoctor = saveDoctor("queue-active@example.test");
        Doctor otherDoctor = saveDoctor("queue-other@example.test");
        Patient patient = savePatient(assignedDoctor);
        LocalDateTime base = LocalDateTime.of(2026, 11, 1, 9, 0);

        DoctorQueueEntry waiting = saveQueueEntry(
                patient, assignedDoctor, 1, base, false, "WAITING", null);
        DoctorQueueEntry signedPending = saveQueueEntry(
                patient, assignedDoctor, 2, base.plusDays(1), false, "CONSULTATION_SIGNED", "PENDING");
        DoctorQueueEntry emergencyInConsultation = saveQueueEntry(
                patient, assignedDoctor, 3, base.plusDays(5), true, "IN_CONSULTATION", "PENDING");
        DoctorQueueEntry completed = saveQueueEntry(
                patient, assignedDoctor, 4, base.minusDays(1), false, "CONSULTATION_SIGNED", "COMPLETE");
        DoctorQueueEntry anotherDoctor = saveQueueEntry(
                patient, otherDoctor, 5, base.plusDays(2), false, "CONSULTATION_SIGNED", "PENDING");
        entityManager.flush();
        entityManager.clear();

        List<DoctorQueueEntry> active = queueRepository.findActiveForDoctor(assignedDoctor.getId());

        assertEquals(List.of(emergencyInConsultation.getId(), waiting.getId(), signedPending.getId()),
                active.stream().map(DoctorQueueEntry::getId).toList());
        assertTrue(active.stream().noneMatch(entry -> entry.getId().equals(completed.getId())));
        assertTrue(active.stream().noneMatch(entry -> entry.getId().equals(anotherDoctor.getId())));

        assertTrue(queueRepository.findAssigned(completed.getId(), assignedDoctor.getId()).isPresent());
        assertTrue(queueRepository.findAssigned(completed.getId(), otherDoctor.getId()).isEmpty());
        assertTrue(visitRepository.findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                patient.getId(), assignedDoctor.getId()).stream()
                .anyMatch(visit -> visit.getId().equals(completed.getPatientVisit().getId())));
    }

    @Test
    void historyUsesOnlyEachVisitsLatestSignedSnapshotIncludingAfterCheckout() {
        Doctor doctor = saveDoctor("history-owner@example.test");
        Patient patient = savePatient(doctor);
        LocalDateTime at = LocalDateTime.of(2026, 11, 1, 9, 0);
        DoctorQueueEntry legacy = saveQueueEntry(patient, doctor, 1, at, false, "WAITING", null);
        DoctorQueueEntry first = saveQueueEntry(patient, doctor, 2, at.plusDays(1), false, "CONSULTATION_SIGNED", "PENDING");
        DoctorQueueEntry second = saveQueueEntry(patient, doctor, 3, at.plusDays(2), false, "CONSULTATION_SIGNED", "COMPLETE");
        DoctorQueueEntry draftOnly = saveQueueEntry(patient, doctor, 4, at.plusDays(3), false, "WAITING", null);
        record(draftOnly, 1, 91, 21, "DRAFT", at);
        record(first, 1, 65, null, "HANDED_OFF", at);
        record(first, 2, 74, 18, "HANDED_OFF", at);
        record(first, 3, 97, 24, "DRAFT", at);
        record(second, 1, 88, null, "HANDED_OFF", at);
        entityManager.flush();
        entityManager.clear();
        PatientVisitService access = org.mockito.Mockito.mock(PatientVisitService.class);
        org.mockito.Mockito.when(access.getVisitsByPatientIdForDoctor(patient.getId(), doctor.getId()))
                .thenReturn(List.of(first.getPatientVisit(), second.getPatientVisit(), legacy.getPatientVisit(), draftOnly.getPatientVisit()));
        PatientVisitHistoryService history = new PatientVisitHistoryService(access, intakes, staff, prescriptions, investigations);

        var beforeCheckout = history.getVisits(patient.getId(), doctor.getId());
        var firstIntake = beforeCheckout.get(0).clinicalHistory().nursingIntake();
        var secondIntake = beforeCheckout.get(1).clinicalHistory().nursingIntake();
        assertEquals(74, firstIntake.pulseRate());
        assertEquals(18, firstIntake.respiratoryRate());
        assertEquals(2, firstIntake.revision());
        assertEquals(88, secondIntake.pulseRate());
        org.junit.jupiter.api.Assertions.assertNull(secondIntake.respiratoryRate());
        assertEquals("COMPLETE", beforeCheckout.get(1).clinicalHistory().checkoutStatus());
        org.junit.jupiter.api.Assertions.assertNull(beforeCheckout.get(2).clinicalHistory().nursingIntake());
        org.junit.jupiter.api.Assertions.assertNull(beforeCheckout.get(3).clinicalHistory().nursingIntake());
        assertTrue(beforeCheckout.get(3).clinicalHistory().nursingIntakePending());
        assertEquals(firstIntake, history.getVisits(patient.getId(), doctor.getId()).get(0).clinicalHistory().nursingIntake());
        org.mockito.Mockito.when(access.getVisitsByPatientIdForDoctor(patient.getId(), -1L))
                .thenThrow(new PatientNotFoundException(patient.getId()));
        org.junit.jupiter.api.Assertions.assertThrows(PatientNotFoundException.class,
                () -> history.getVisits(patient.getId(), -1L));
    }

    private void record(DoctorQueueEntry entry, int revision, int pulse, Integer respirations, String state, LocalDateTime at) {
        NursingIntakeRequest request = new NursingIntakeRequest(null, null, pulse, null, respirations,
                null, null, null, null, null, null);
        intakes.save(new NursingIntakeRecord(entry.getNursingQueueEntry(), 100L, revision, request, null, state, at));
    }

    private Doctor saveDoctor(String email) {
        Doctor doctor = new Doctor();
        doctor.setFullName("Test Doctor");
        doctor.setEmail(email);
        doctor.setPasswordHash("test-only-hash");
        doctor.setEnabled(true);
        entityManager.persist(doctor);
        entityManager.flush();
        return doctor;
    }

    private Patient savePatient(Doctor owner) {
        Patient patient = new Patient();
        patient.setFullName("Queue Test Patient");
        patient.setAge(40);
        patient.setGender("Other");
        patient.setVisitDate(LocalDate.of(2026, 1, 1));
        patient.setPhone("9000000000");
        patient.setEmail("queue-patient@example.test");
        patient.setDoctor(owner.getFullName());
        patient.setDoctorAccount(owner);
        entityManager.persist(patient);
        entityManager.flush();
        return patient;
    }

    private DoctorQueueEntry saveQueueEntry(
            Patient patient,
            Doctor doctor,
            int visitNumber,
            LocalDateTime createdAt,
            boolean emergency,
            String queueStatus,
            String checkoutStatus) {
        PatientVisit visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setAssignedDoctor(doctor);
        visit.setVisitDate(createdAt.toLocalDate());
        visit.setCreatedAt(createdAt);
        visit.setVisitNumber(visitNumber);
        visit.setEmergencyPriority(emergency);
        visit.setEncounterStatus(queueStatus);
        if ("CONSULTATION_SIGNED".equals(queueStatus)) {
            visit.setConsultationStatus("SIGNED");
            visit.setConsultationSignedAt(createdAt.plusMinutes(10));
        }
        visit.setCheckoutStatus(checkoutStatus);
        entityManager.persist(visit);
        entityManager.flush();

        NursingQueueEntry nursingQueue = new NursingQueueEntry(visit);
        entityManager.persist(nursingQueue);
        entityManager.flush();

        DoctorQueueEntry queueEntry = new DoctorQueueEntry(nursingQueue, visit, doctor, createdAt);
        if (!"WAITING".equals(queueStatus)) queueEntry.claim(createdAt);
        if ("IN_CONSULTATION".equals(queueStatus) || "ON_HOLD".equals(queueStatus)
                || "CONSULTATION_SIGNED".equals(queueStatus)) {
            queueEntry.start(createdAt.plusMinutes(1));
        }
        if ("ON_HOLD".equals(queueStatus)) queueEntry.hold(createdAt.plusMinutes(2));
        if ("CONSULTATION_SIGNED".equals(queueStatus)) queueEntry.sign(createdAt.plusMinutes(3));
        entityManager.persist(queueEntry);
        entityManager.flush();
        return queueEntry;
    }
}
