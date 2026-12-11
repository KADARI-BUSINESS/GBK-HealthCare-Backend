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
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DoctorQueueEntryRepositoryTest {
    @Autowired private DoctorQueueEntryRepository queueRepository;
    @Autowired private PatientVisitRepository visitRepository;
    @PersistenceContext private EntityManager entityManager;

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
