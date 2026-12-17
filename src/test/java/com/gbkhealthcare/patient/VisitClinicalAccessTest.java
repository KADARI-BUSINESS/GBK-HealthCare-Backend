package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import com.gbkhealthcare.auth.StaffAccountRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VisitClinicalAccessTest {
    private final PatientVisitService visits = mock(PatientVisitService.class);
    private final NursingIntakeRecordRepository intakes = mock(NursingIntakeRecordRepository.class);
    private final StaffAccountRepository staff = mock(StaffAccountRepository.class);
    private final PrescriptionRepository prescriptions = mock(PrescriptionRepository.class);
    private final InvestigationOrderRepository investigations = mock(InvestigationOrderRepository.class);
    private final DoctorRepository doctors = mock(DoctorRepository.class);
    private final PatientVisitHistoryService history =
            new PatientVisitHistoryService(visits, intakes, staff, prescriptions, investigations);
    private final PatientVisitController controller = new PatientVisitController(visits, doctors, history);

    @Test
    void anotherDoctorsDraftIsMaskedInListAndDetailButNursingHandoffSurvives() {
        PatientVisit visit = fixture();
        Jwt jwt = authorize(1L, visit);
        var request = new NursingIntakeRequest(120, 80, 72, null, null, null, null, null,
                "Synthetic allergy", null, "Synthetic nursing handoff");
        var handoff = new NursingIntakeRecord(new NursingQueueEntry(visit), 100L, 1,
                request, null, "HANDED_OFF", LocalDateTime.of(2026, 12, 1, 9, 0));
        when(intakes.findHistoryHandoffs(List.of(10L))).thenReturn(List.of(handoff));
        var listResponse = controller.getPatientVisits(5L, jwt).get(0);
        var detailResponse = controller.getVisit(10L, jwt);
        assertMasked(listResponse);
        assertMasked(detailResponse);
        assertEquals("Synthetic patient complaint", listResponse.clinicalHistory().patientReportedComplaints());
        assertNull(listResponse.clinicalHistory().consultationStatus());
        assertNull(listResponse.clinicalHistory().assessment());
        assertNull(listResponse.clinicalHistory().doctorNotes());
        assertTrue(listResponse.clinicalHistory().prescriptions().isEmpty());
        assertTrue(listResponse.clinicalHistory().investigations().isEmpty());
        assertEquals("Synthetic allergy", listResponse.clinicalHistory().nursingIntake().allergies());
        assertEquals(120, listResponse.clinicalHistory().nursingIntake().bpSystolic());
        assertNotNull(listResponse.clinicalHistory().nursingIntake().signedAt());
    }

    @Test
    void assignedDoctorCanReadOwnDraft() {
        var visit = fixture();
        Jwt jwt = authorize(2L, visit);
        var list = controller.getPatientVisits(5L, jwt).get(0);
        assertVisible(list);
        assertVisible(controller.getVisit(10L, jwt));
        assertEquals("Synthetic assessment", list.clinicalHistory().assessment());
        assertEquals("Synthetic doctor notes", list.clinicalHistory().doctorNotes());
    }

    @Test
    void authorizedOwnerCanReadSignedConsultation() {
        var visit = fixture();
        visit.setConsultationStatus("SIGNED");
        visit.setConsultationSignedAt(LocalDateTime.of(2026, 12, 1, 10, 0));
        Jwt jwt = authorize(1L, visit);
        var list = controller.getPatientVisits(5L, jwt).get(0);
        assertVisible(list);
        assertVisible(controller.getVisit(10L, jwt));
        assertEquals("SIGNED", list.clinicalHistory().consultationStatus());
    }

    @Test
    void authorizedLegacyVisitRemainsVisibleAndNullActorIsDenied() {
        var visit = fixture();
        visit.setAssignedDoctor(null);
        visit.setConsultationStatus(null);
        Jwt jwt = authorize(1L, visit);
        assertVisible(controller.getPatientVisits(5L, jwt).get(0));
        assertVisible(controller.getVisit(10L, jwt));
        assertFalse(VisitClinicalAccess.consultationVisible(visit, null));
    }

    private Jwt authorize(Long id, PatientVisit visit) {
        Doctor actor = new Doctor();
        actor.setId(id);
        actor.setEnabled(true);
        actor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        when(doctors.findByEmailIgnoreCase("fixture@example.invalid")).thenReturn(Optional.of(actor));
        when(visits.getVisitsByPatientIdForDoctor(5L, id)).thenReturn(List.of(visit));
        when(visits.getVisitByIdForDoctor(10L, id)).thenReturn(visit);
        return Jwt.withTokenValue("fixture").header("alg", "HS256")
                .subject("fixture@example.invalid").build();
    }

    private static PatientVisit fixture() {
        Patient patient = new Patient();
        patient.setId(5L);
        Doctor assigned = new Doctor();
        assigned.setId(2L);
        PatientVisit visit = new PatientVisit("Synthetic patient complaint");
        visit.setPatient(patient);
        visit.setId(10L);
        visit.setVisitNumber(1);
        visit.setVisitDate(LocalDate.of(2026, 12, 1));
        visit.setCreatedAt(LocalDateTime.of(2026, 12, 1, 8, 0));
        visit.setAssignedDoctor(assigned);
        visit.setDoctor("Fixture doctor");
        visit.setConsultationStatus("DRAFT");
        visit.setChiefComplaints("Synthetic complaint");
        visit.setPresentIllness("Synthetic illness");
        visit.setGeneralExamination("Synthetic examination");
        visit.setHeartExamination("Synthetic heart examination");
        visit.setLungsExamination("Synthetic lung examination");
        visit.setAbdomenExamination("Synthetic abdominal examination");
        visit.setRectalExamination("Synthetic rectal examination");
        visit.setDiagnosis("Synthetic diagnosis");
        visit.setTreatmentPlan("Synthetic treatment");
        visit.setAssessment("Synthetic assessment");
        visit.setDoctorNotes("Synthetic doctor notes");
        visit.setFollowUpDate(LocalDate.of(2026, 12, 8));
        visit.setFollowUpNotes("Synthetic follow up");
        visit.setTemperature(98.6);
        visit.setPulseRate(70);
        visit.setSpo2(98);
        visit.setBpSystolic(120);
        visit.setBpDiastolic(80);
        return visit;
    }

    private static void assertMasked(PatientVisitController.VisitResponse response) {
        assertTrue(response.consultationRestricted());
        assertEquals(10L, response.id());
        assertEquals(5L, response.patientId());
        assertEquals(1, response.visitNumber());
        assertEquals("Fixture doctor", response.doctor());
        assertAll(
                () -> assertNull(response.chiefComplaints()),
                () -> assertNull(response.presentIllness()),
                () -> assertNull(response.generalExamination()),
                () -> assertNull(response.heartExamination()),
                () -> assertNull(response.lungsExamination()),
                () -> assertNull(response.abdomenExamination()),
                () -> assertNull(response.rectalExamination()),
                () -> assertNull(response.diagnosis()),
                () -> assertNull(response.treatmentPlan()),
                () -> assertNull(response.followUpDate()),
                () -> assertNull(response.followUpNotes()),
                () -> assertNull(response.temperature()),
                () -> assertNull(response.pulseRate()),
                () -> assertNull(response.spo2()),
                () -> assertNull(response.bpSystolic()),
                () -> assertNull(response.bpDiastolic()));
    }

    private static void assertVisible(PatientVisitController.VisitResponse response) {
        assertFalse(response.consultationRestricted());
        assertEquals("Synthetic diagnosis", response.diagnosis());
        assertEquals("Synthetic complaint", response.chiefComplaints());
        assertEquals("Synthetic treatment", response.treatmentPlan());
        assertEquals("Synthetic follow up", response.followUpNotes());
        assertEquals(70, response.pulseRate());
    }
}
