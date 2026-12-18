package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;

class PatientVisitServiceTest {

    private static final Long DOCTOR_A_ID = 1L;
    private static final Long PATIENT_ID = 5L;

    private PatientVisitRepository visitRepository;
    private PatientRepository patientRepository;
    private DoctorActivityService activityService;
    private PatientVisitService service;

    @BeforeEach
    void setUp() {
        visitRepository = mock(PatientVisitRepository.class);
        patientRepository = mock(PatientRepository.class);
        activityService = mock(DoctorActivityService.class);
        service = new PatientVisitService(visitRepository, patientRepository, activityService);
    }

    @Test
    void doctorCanReadVisitsForOwnedPatient() {
        Patient patient = patientOwnedBy(DOCTOR_A_ID);
        PatientVisit visit = new PatientVisit();
        visit.setId(10L);
        visit.setPatient(patient);
        when(patientRepository.findByIdVisibleToDoctor(PATIENT_ID, DOCTOR_A_ID))
                .thenReturn(Optional.of(patient));
        when(visitRepository
                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                        PATIENT_ID, DOCTOR_A_ID))
                .thenReturn(List.of(visit));

        assertEquals(List.of(visit),
                service.getVisitsByPatientIdForDoctor(PATIENT_ID, DOCTOR_A_ID));
        verify(visitRepository)
                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                        PATIENT_ID, DOCTOR_A_ID);
    }

    @Test
    void doctorCannotReadPatientHistoryWithoutOwnershipOrAssignedVisit() {
        when(patientRepository.findByIdVisibleToDoctor(PATIENT_ID, DOCTOR_A_ID))
                .thenReturn(Optional.empty());

        assertThrows(PatientNotFoundException.class,
                () -> service.getVisitsByPatientIdForDoctor(PATIENT_ID, DOCTOR_A_ID));
        verify(visitRepository, never())
                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                        anyLong(), anyLong());
    }

    @Test
    void assignedOnlyDoctorReceivesOnlyVisitsAssignedToThem() {
        Patient patient = patientWithoutOwner();
        PatientVisit firstAssignedVisit = visit(20L, patient, DOCTOR_A_ID);
        PatientVisit secondAssignedVisit = visit(21L, patient, DOCTOR_A_ID);
        when(patientRepository.findByIdVisibleToDoctor(PATIENT_ID, DOCTOR_A_ID))
                .thenReturn(Optional.of(patient));
        when(visitRepository.findByPatient_IdAndAssignedDoctor_IdOrderByVisitDateDesc(
                PATIENT_ID, DOCTOR_A_ID))
                .thenReturn(List.of(secondAssignedVisit, firstAssignedVisit));

        assertEquals(List.of(secondAssignedVisit, firstAssignedVisit),
                service.getVisitsByPatientIdForDoctor(PATIENT_ID, DOCTOR_A_ID));
        verify(visitRepository).findByPatient_IdAndAssignedDoctor_IdOrderByVisitDateDesc(
                PATIENT_ID, DOCTOR_A_ID);
        verify(visitRepository, never())
                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                        anyLong(), anyLong());
    }

    @Test
    void nonexistentPatientReturnsNotFoundWithoutQueryingVisits() {
        when(patientRepository.findByIdVisibleToDoctor(999L, DOCTOR_A_ID))
                .thenReturn(Optional.empty());

        assertThrows(PatientNotFoundException.class,
                () -> service.getVisitsByPatientIdForDoctor(999L, DOCTOR_A_ID));
        verify(visitRepository, never())
                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                        anyLong(), anyLong());
    }

    @Test
    void doctorCanReadAnOwnedLegacyVisit() {
        PatientVisit ownedVisit = new PatientVisit();
        ownedVisit.setId(20L);
        ownedVisit.setPatient(patientOwnedBy(DOCTOR_A_ID));
        when(visitRepository.findById(20L)).thenReturn(Optional.of(ownedVisit));

        assertEquals(ownedVisit, service.getVisitByIdForDoctor(20L, DOCTOR_A_ID));
    }

    @Test
    void assignedDoctorCanReadNewOpdVisitBeforeClinicalDocumentation() {
        PatientVisit assignedVisit = visit(22L, patientWithoutOwner(), DOCTOR_A_ID);
        when(visitRepository.findById(22L)).thenReturn(Optional.of(assignedVisit));

        var result = PatientVisitController.VisitResponse.forDoctor(service.getVisitByIdForDoctor(22L, DOCTOR_A_ID), DOCTOR_A_ID, null);
        assertEquals(22L, result.id());
        assertEquals(PATIENT_ID, result.patientId());
        assertNull(result.diagnosis());
    }

    @Test
    void assignedDoctorCanReadExactVisitEvenWhenPatientHasAnotherOwner() {
        PatientVisit assignedVisit = visit(22L, patientOwnedBy(2L), DOCTOR_A_ID);
        when(visitRepository.findById(22L)).thenReturn(Optional.of(assignedVisit));

        assertEquals(assignedVisit, service.getVisitByIdForDoctor(22L, DOCTOR_A_ID));
    }

    @Test
    void anotherDoctorsVisitAndMissingVisitBothReturnNotFound() {
        when(visitRepository.findById(22L))
                .thenReturn(Optional.of(visit(22L, patientOwnedBy(2L), 2L)));
        when(visitRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.getVisitByIdForDoctor(22L, DOCTOR_A_ID));
        assertThrows(IllegalArgumentException.class, () -> service.getVisitByIdForDoctor(99L, DOCTOR_A_ID));
    }

    @Test
    void controllerKeepsMissingAndOutOfScopeVisitResponsesAt404() {
        DoctorRepository doctors = mock(DoctorRepository.class);
        Doctor doctor = new Doctor();
        doctor.setId(DOCTOR_A_ID);
        doctor.setEnabled(true);
        doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        when(doctors.findByEmailIgnoreCase("fixture@example.invalid")).thenReturn(Optional.of(doctor));
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "HS256")
                .subject("fixture@example.invalid").build();
        PatientVisitController controller = new PatientVisitController(service, doctors, null);
        when(visitRepository.findById(22L))
                .thenReturn(Optional.of(visit(22L, patientOwnedBy(2L), 2L)));
        when(visitRepository.findById(99L)).thenReturn(Optional.empty());

        for (long id : new long[]{22L, 99L}) {
            var error = assertThrows(ResponseStatusException.class, () -> controller.getVisit(id, jwt));
            assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        }
    }

    @Test
    void assignedOnlyDoctorStillCannotUpdateVisitFollowUp() {
        PatientVisit assignedVisit = visit(23L, patientOwnedBy(2L), DOCTOR_A_ID);
        when(visitRepository.lockForFollowUpScheduling(23L)).thenReturn(Optional.of(assignedVisit));

        assertThrows(IllegalArgumentException.class,
                () -> service.updateFollowUpForDoctor(
                        23L, DOCTOR_A_ID, java.time.LocalDate.of(2026, 12, 1), "Follow up"));
        verify(visitRepository, never()).save(any(PatientVisit.class));
    }

    @Test
    void ownerCannotModifyAnotherAssignedDoctorsUnfinishedVisitFollowUp() {
        PatientVisit draft = visit(24L, patientOwnedBy(DOCTOR_A_ID), 2L);
        draft.setConsultationStatus("DRAFT");
        when(visitRepository.lockForFollowUpScheduling(24L)).thenReturn(Optional.of(draft));

        assertThrows(IllegalArgumentException.class,
                () -> service.updateFollowUpForDoctor(
                        24L, DOCTOR_A_ID, java.time.LocalDate.of(2026, 12, 1), "Follow up"));
        assertNull(draft.getFollowUpDate());
        verify(visitRepository, never()).save(any(PatientVisit.class));
    }

    @Test
    void legacyFollowUpWriteCannotBypassOpdWorkflow() {
        PatientVisit signed = visit(25L, patientOwnedBy(DOCTOR_A_ID), DOCTOR_A_ID);
        signed.setConsultationStatus("SIGNED");
        when(visitRepository.lockForFollowUpScheduling(25L)).thenReturn(Optional.of(signed));
        var error = assertThrows(ResponseStatusException.class, () -> service.updateFollowUpForDoctor(
                25L, DOCTOR_A_ID, java.time.LocalDate.of(2026, 12, 24), "Synthetic follow-up"));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertNull(signed.getFollowUpDate());
        verify(visitRepository, never()).save(any(PatientVisit.class));
    }

    @Test
    void legacyOnlyFollowUpUpdateRemainsSupported() {
        PatientVisit legacy = visit(26L, patientOwnedBy(DOCTOR_A_ID), DOCTOR_A_ID);
        when(visitRepository.lockForFollowUpScheduling(26L)).thenReturn(Optional.of(legacy));
        when(visitRepository.save(legacy)).thenReturn(legacy);
        var date = java.time.LocalDate.of(2026, 12, 24);
        assertEquals(date, service.updateFollowUpForDoctor(26L, DOCTOR_A_ID, date, "Synthetic").getFollowUpDate());
    }

    @Test
    void todayVisitQueryUsesRequestedIndiaDateAndDoctorScope() {
        java.time.LocalDate today = java.time.LocalDate.of(2026, 11, 13);
        Object[] row = {10L, 5L, "Patient One", today, "Doctor One", "Cough"};
        when(visitRepository.findVisitSummariesForDoctorOnDate(DOCTOR_A_ID, today))
                .thenReturn(java.util.Collections.singletonList(row));
        var results = service.getVisitSummariesForDoctorOnDate(DOCTOR_A_ID, today);
        assertEquals(1, results.size());
        assertEquals("Patient One", results.get(0).patientName());
        assertEquals("Cough", results.get(0).chiefComplaints());
        verify(visitRepository).findVisitSummariesForDoctorOnDate(DOCTOR_A_ID, today);
    }

    @Test
    void todayVisitQueryReturnsEmptyWhenNoVisitsExist() {
        java.time.LocalDate today = java.time.LocalDate.of(2026, 11, 13);
        when(visitRepository.findVisitSummariesForDoctorOnDate(DOCTOR_A_ID, today))
                .thenReturn(List.of());
        assertEquals(List.of(), service.getVisitSummariesForDoctorOnDate(DOCTOR_A_ID, today));
    }

    @Test
    void indiaTodayUsesKolkataMidnightBoundary() {
        assertEquals(java.time.LocalDate.of(2026, 11, 13),
                PatientVisitController.todayInIndia(java.time.Instant.parse("2026-11-12T18:30:00Z")));
        assertEquals(java.time.LocalDate.of(2026, 11, 12),
                PatientVisitController.todayInIndia(java.time.Instant.parse("2026-11-12T18:29:59Z")));
    }

    @Test
    void explicitVisitCreationRecordsDoctorActivity() {
        Patient patient = patientOwnedBy(DOCTOR_A_ID);
        when(patientRepository.findByIdForUpdate(PATIENT_ID)).thenReturn(Optional.of(patient));
        when(visitRepository.findMaxVisitNumberByPatientId(PATIENT_ID)).thenReturn(0);
        when(visitRepository.save(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0);
            saved.setId(10L);
            return saved;
        });

        PatientVisit saved = service.createVisitForDoctor(PATIENT_ID, DOCTOR_A_ID, new PatientVisit());

        assertEquals(10L, saved.getId());
        verify(activityService).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.VISIT_RECORDED,
                DoctorActivity.EntityType.VISIT, 10L);
    }

    @Test
    void failedVisitCreationDoesNotRecordActivity() {
        when(patientRepository.findByIdForUpdate(PATIENT_ID)).thenReturn(Optional.empty());
        assertThrows(PatientNotFoundException.class,
                () -> service.createVisitForDoctor(PATIENT_ID, DOCTOR_A_ID, new PatientVisit()));
        verify(activityService, never()).recordActivity(anyLong(), any(), any(), anyLong());
    }
    private static Patient patientOwnedBy(Long doctorId) {
        Doctor doctor = new Doctor();
        doctor.setId(doctorId);
        Patient patient = new Patient();
        patient.setId(PATIENT_ID);
        patient.setDoctorAccount(doctor);
        return patient;
    }

    private static Patient patientWithoutOwner() {
        Patient patient = new Patient();
        patient.setId(PATIENT_ID);
        return patient;
    }

    private static PatientVisit visit(Long visitId, Patient patient, Long assignedDoctorId) {
        Doctor assignedDoctor = new Doctor();
        assignedDoctor.setId(assignedDoctorId);
        PatientVisit visit = new PatientVisit();
        visit.setId(visitId);
        visit.setPatient(patient);
        visit.setAssignedDoctor(assignedDoctor);
        return visit;
    }
}


