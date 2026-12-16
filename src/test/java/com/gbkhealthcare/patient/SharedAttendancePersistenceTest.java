package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.StaffAccount;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:shared-attendance;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SharedAttendancePersistenceTest {
    @PersistenceContext EntityManager em;
    @Autowired PatientVisitRepository visits;
    @Autowired NursingQueueEntryRepository queue;
    @Autowired NursingIntakeRecordRepository intakes;
    @Autowired NursingIntakeAuditEventRepository audit;
    @Autowired DoctorQueueEntryRepository doctorQueue;

    @Test void explicitAttendanceAndPatientScopeExcludeSameDayUnlinkedAndPreviousDayVitals() {
        LocalDate day = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        LocalDateTime at = day.atStartOfDay();
        Doctor first = doctor("shared-first@example.test");
        Doctor second = doctor("shared-second@example.test");
        Patient patient = patient(first, "9000000011", "shared-patient@example.test");
        Patient other = patient(first, "9000000012", "shared-other@example.test");

        NursingQueueEntry root = visit(patient, first, null, at, 1);
        Long rootId = root.getVisit().getId();
        NursingIntakeRecord original = sign(root, 77, at);
        NursingQueueEntry target = visit(patient, second, rootId, at, 2);
        // A different attendance for the very same patient must not be offered.
        sign(visit(patient, first, null, at, 3), 99, at.plusSeconds(3));
        // Deliberately invalid cross-patient attendance reference must not be offered.
        sign(visit(other, first, rootId, at, 1), 101, at.plusSeconds(4));
        sign(visit(patient, first, rootId, at.minusDays(1), 4), 111, at.minusDays(1));
        NursingQueueEntry draftOnly = visit(patient, first, rootId, at, 5);
        intakes.save(new NursingIntakeRecord(draftOnly, 11L, 1, measurements(122), null, "DRAFT", at));
        // An already reused copy is never allowed to become the original source.
        NursingQueueEntry alreadyShared = visit(patient, first, rootId, at, 6);
        alreadyShared.claim(12L, at);
        alreadyShared.handoff(at.plusSeconds(6));
        var copy = new NursingIntakeRecord(alreadyShared, 12L, 1, measurements(77), null, "HANDED_OFF", at.plusSeconds(6));
        copy.markSharedFrom(original);
        intakes.save(copy);
        // A completed root can only remain linked while there is an unfinished member.
        root.getVisit().setCheckoutStatus("COMPLETE");
        em.flush();
        Long targetId = target.getVisit().getId();
        Long queueId = target.getId();
        Long originalId = original.getId();
        em.clear();

        assertTrue(visits.findOpenAttendanceVisits(patient.getId(), day, at, at.plusDays(1)).stream()
                .noneMatch(v -> rootId.equals(v.getId())));
        List<PatientVisit> open = visits.lockOpenAttendanceVisits(patient.getId(), rootId, day, at, at.plusDays(1));
        assertTrue(open.stream().anyMatch(v -> targetId.equals(v.getId())));
        assertTrue(open.stream().allMatch(v -> rootId.equals(v.getEffectiveAttendanceId())));
        var eligible = intakes.findSharedVitalsSources(patient.getId(), rootId, targetId, day, at,
                at.plusDays(1), PageRequest.of(0, 1));
        assertEquals(List.of(originalId), eligible.stream().map(NursingIntakeRecord::getId).toList());

        // Exercise real persistence of the shared snapshot and independent doctor queue.
        StaffAccount nurse = mock(StaffAccount.class); when(nurse.getId()).thenReturn(12L);
        NursingService service = new NursingService(queue, intakes, audit, doctorQueue);
        service.claim(queueId, nurse);
        assertEquals(originalId, service.sharedVitals(queueId, nurse).origin().recordId());
        var handoff = service.handoffSharedVitals(queueId, nurse, new SharedVitalsRequest(originalId, true, "", "", "New notes"));
        assertEquals(targetId, handoff.patientVisitId());
        assertEquals(second.getId(), handoff.assignedDoctorId());
        em.flush(); em.clear();
        var stored = intakes.findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(queueId, "HANDED_OFF").orElseThrow();
        assertEquals(77, stored.getPulseRate());
        assertEquals(originalId, stored.getSharedFrom().getId());
        assertEquals("New notes", stored.getNursingNotes());
        assertEquals(11L, stored.getSharedFrom().getNurseStaffId());
        assertEquals("Source note", stored.getSharedFrom().getNursingNotes());
        assertEquals(second.getId(), doctorQueue.findByNursingQueueEntry_Id(queueId).orElseThrow().getAssignedDoctor().getId());
        assertEquals("DOCTOR_WAITING", visits.findById(targetId).orElseThrow().getEncounterStatus());
        assertEquals("COMPLETE", visits.findById(rootId).orElseThrow().getCheckoutStatus());
        assertTrue(audit.findAllByQueueEntryIdOrderByOccurredAtAscIdAsc(queueId).stream()
                .anyMatch(event -> "SHARED_VITALS_HANDOFF".equals(event.getActionType())));
    }

    private NursingIntakeRequest measurements(int pulse) {
        return new NursingIntakeRequest(120, 80, pulse, new BigDecimal("36.5"), 16, 98,
                null, null, "Source allergy", "Source medication", "Source note");
    }
    private NursingIntakeRecord sign(NursingQueueEntry entry, int pulse, LocalDateTime at) {
        entry.claim(11L, at);
        entry.handoff(at);
        NursingIntakeRecord record = intakes.save(new NursingIntakeRecord(entry, 11L, 1,
                measurements(pulse), null, "HANDED_OFF", at));
        em.flush();
        return record;
    }
    private Doctor doctor(String email) {
        Doctor d = new Doctor();
        d.setFullName("Synthetic Doctor"); d.setEmail(email); d.setPasswordHash("test-only-hash"); d.setEnabled(true);
        em.persist(d); em.flush(); return d;
    }
    private Patient patient(Doctor doctor, String phone, String email) {
        Patient p = new Patient(); p.setFullName("Synthetic Patient"); p.setAge(40); p.setGender("Other");
        p.setVisitDate(LocalDate.of(2026, 1, 1)); p.setPhone(phone); p.setEmail(email);
        p.setDoctor(doctor.getFullName()); p.setDoctorAccount(doctor);
        em.persist(p); em.flush(); return p;
    }
    private NursingQueueEntry visit(Patient patient, Doctor doctor, Long root, LocalDateTime at, int number) {
        PatientVisit v = new PatientVisit(); v.setPatient(patient); v.setAssignedDoctor(doctor);
        v.setCheckedInByStaffId(12L); v.setEncounterType(EncounterType.NEW); v.setVisitNumber(number);
        v.setVisitDate(at.toLocalDate()); v.setCreatedAt(at); v.setAttendanceRootVisitId(root);
        em.persist(v); em.flush();
        NursingQueueEntry entry = new NursingQueueEntry(v); em.persist(entry); em.flush(); return entry;
    }
}
