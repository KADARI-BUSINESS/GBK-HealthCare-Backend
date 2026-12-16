package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PatientFollowUpServiceTest {

    private static final Long DOCTOR_A_ID = 1L;
    private static final Long DOCTOR_B_ID = 2L;
    private static final Long VISIT_ID = 10L;
    private static final Long FOLLOW_UP_ID = 20L;

    private PatientFollowUpRepository followUpRepository;
    private PatientVisitRepository visitRepository;
    private DoctorActivityService activityService;
    private PatientFollowUpAuditEventRepository lifecycleAudit;
    private PatientFollowUpService service;

    @BeforeEach
    void setUp() {
        followUpRepository = mock(PatientFollowUpRepository.class);
        visitRepository = mock(PatientVisitRepository.class);
        activityService = mock(DoctorActivityService.class);
        lifecycleAudit = mock(PatientFollowUpAuditEventRepository.class);
        service = new PatientFollowUpService(
                followUpRepository, visitRepository, activityService, lifecycleAudit);
    }

    @Test
    void doctorCanReadOwnFollowUpsForVisit() {
        when(visitRepository.findForDoctorFollowUp(
                VISIT_ID, DOCTOR_A_ID)).thenReturn(Optional.of(visit(DOCTOR_A_ID)));
        PatientFollowUp followUp = followUp();
        when(followUpRepository.findByVisitIdAndDoctorAccountIdWithDetails(
                VISIT_ID, DOCTOR_A_ID)).thenReturn(java.util.List.of(followUp));

        assertEquals(java.util.List.of(followUp),
                service.getFollowUpsByVisit(VISIT_ID, DOCTOR_A_ID));
    }

    @Test
    void doctorCannotReadAnotherDoctorsFollowUp() {
        when(visitRepository.existsPatientVisitForDoctor(5L, DOCTOR_A_ID)).thenReturn(false);

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.getFollowUpsByPatient(5L, DOCTOR_A_ID));
        verify(followUpRepository, never())
                .findByPatientIdAndDoctorAccountIdWithDetails(5L, DOCTOR_A_ID);
    }

    @Test
    void doctorCannotUpdateAnotherDoctorsFollowUp() {
        when(followUpRepository.findByIdAndDoctorAccountIdWithDetails(
                FOLLOW_UP_ID, DOCTOR_A_ID)).thenReturn(Optional.empty());

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.rescheduleFollowUp(
                        FOLLOW_UP_ID, DOCTOR_A_ID, LocalDate.now(), null));
        verify(followUpRepository, never()).save(any());
    }

    @Test
    void doctorCannotCompleteAnotherDoctorsFollowUp() {
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp(DOCTOR_B_ID)));

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.completeFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID));
        verify(followUpRepository, never()).save(any());
    }

    @Test
    void doctorCannotCancelAnotherDoctorsFollowUp() {
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp(DOCTOR_B_ID)));

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.cancelFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, "Patient requested cancellation"));
        verify(followUpRepository, never()).save(any());
    }

    @Test
    void doctorCannotCreateFollowUpForAnotherDoctorsVisit() {
        when(visitRepository.lockForFollowUpScheduling(VISIT_ID)).thenReturn(Optional.of(visit(DOCTOR_B_ID)));

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.scheduleFollowUp(
                        VISIT_ID, DOCTOR_A_ID, LocalDate.now(), null));
        verify(followUpRepository, never()).save(any());
        verify(activityService, never()).recordActivity(anyLong(), any(), any(), anyLong());
    }

    @Test
    void visitQueryUsesAuthenticatedDoctorOwnershipScope() {
        PatientVisit visit = visit(DOCTOR_B_ID);
        when(visitRepository.findForDoctorFollowUp(
                VISIT_ID, DOCTOR_A_ID)).thenReturn(Optional.empty());

        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.getFollowUpsByVisit(VISIT_ID, DOCTOR_A_ID));
        verify(followUpRepository, never())
                .findByVisitIdAndDoctorAccountIdWithDetails(VISIT_ID, DOCTOR_A_ID);
    }

    @Test
    void doctorCanRescheduleOwnFollowUp() {
        PatientFollowUp followUp = followUp();
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID))
                .thenReturn(Optional.of(followUp));
        when(followUpRepository.save(followUp)).thenReturn(followUp);
        LocalDate newDate = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(7);
        assertEquals(followUp, service.rescheduleFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, newDate, "updated"));
        assertEquals(newDate, followUp.getFollowUpDate());
        assertEquals("updated", followUp.getFollowUpNotes());
        verify(activityService).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.FOLLOW_UP_RESCHEDULED,
                DoctorActivity.EntityType.FOLLOW_UP, FOLLOW_UP_ID);
    }

    @Test
    void cannotMoveScheduledFollowUpToPastDate() {
        PatientFollowUp followUp = followUp();
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp));
        LocalDate original = followUp.getFollowUpDate();
        LocalDate past = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusDays(1);
        if (past.equals(original)) past = past.minusDays(1);
        final LocalDate invalidDate = past;
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.rescheduleFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, invalidDate, "test"));
        assertEquals(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, error.getStatusCode());
        assertEquals(original, followUp.getFollowUpDate());
        verify(followUpRepository, never()).save(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void checkedInAppointmentCannotBeRescheduledOrCancelled() {
        PatientFollowUp followUp = followUp();
        PatientVisit linked = visit(DOCTOR_A_ID);
        linked.setId(99L);
        followUp.setLinkedVisit(linked);
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp));
        var reschedule = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.rescheduleFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID,
                        LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(7), null));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, reschedule.getStatusCode());
        var cancel = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.cancelFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, "test"));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, cancel.getStatusCode());
        assertEquals(99L, PatientFollowUpController.FollowUpResponse.from(followUp).checkedInVisitId().longValue());
        verify(followUpRepository, never()).save(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void repeatingSameFollowUpDateDoesNotCreateASecondRescheduleEvent() {
        PatientFollowUp followUp = followUp();
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID))
                .thenReturn(Optional.of(followUp));
        when(followUpRepository.save(followUp)).thenReturn(followUp);

        service.rescheduleFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, followUp.getFollowUpDate(), "same date");

        verify(activityService, never()).recordActivity(anyLong(), any(), any(), anyLong());
    }

    @Test
    void doctorCanCompleteOwnFollowUp() {
        PatientFollowUp followUp = followUp();
        followUp.setStatus("IN_PROGRESS");
        PatientVisit linked = visit(DOCTOR_A_ID); linked.setAssignedDoctor(linked.getPatient().getDoctorAccount());
        linked.setConsultationStatus("SIGNED"); linked.setConsultationSignedAt(java.time.LocalDateTime.now()); followUp.setLinkedVisit(linked);
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp));
        when(followUpRepository.save(followUp)).thenReturn(followUp);
        assertEquals(followUp, service.completeFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID));
        assertEquals("COMPLETED", followUp.getStatus());
        assertNotNull(followUp.getCompletedAt());
        verify(activityService).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.FOLLOW_UP_COMPLETED,
                DoctorActivity.EntityType.FOLLOW_UP, FOLLOW_UP_ID);
    }

    @Test
    void doctorCanCancelOwnFollowUp() {
        PatientFollowUp followUp = followUp();
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID)).thenReturn(Optional.of(followUp));
        when(followUpRepository.save(followUp)).thenReturn(followUp);
        assertEquals(followUp, service.cancelFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID, "Patient request"));
        assertEquals("CANCELLED", followUp.getStatus());
        verify(activityService).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.FOLLOW_UP_CANCELLED,
                DoctorActivity.EntityType.FOLLOW_UP, FOLLOW_UP_ID);
    }

    @Test
    void schedulesFollowUpAndRecordsActivityForAuthenticatedDoctor() {
        PatientVisit visit = visit(DOCTOR_A_ID);
        when(visitRepository.lockForFollowUpScheduling(VISIT_ID))
                .thenReturn(Optional.of(visit));
        when(followUpRepository.save(any(PatientFollowUp.class))).thenAnswer(invocation -> {
            PatientFollowUp saved = invocation.getArgument(0);
            saved.setId(FOLLOW_UP_ID);
            return saved;
        });

        PatientFollowUp saved = service.scheduleFollowUp(
                VISIT_ID, DOCTOR_A_ID, LocalDate.of(2026, 12, 1), "review");

        assertEquals(FOLLOW_UP_ID, saved.getId());
        verify(activityService).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.FOLLOW_UP_SCHEDULED,
                DoctorActivity.EntityType.FOLLOW_UP, FOLLOW_UP_ID);
    }

    private PatientVisit signedVisitForScheduling() {
        PatientVisit visit = visit(DOCTOR_A_ID);
        visit.setConsultationStatus("SIGNED");
        visit.setConsultationSignedAt(java.time.LocalDateTime.now());
        when(visitRepository.lockForFollowUpScheduling(VISIT_ID)).thenReturn(Optional.of(visit));
        return visit;
    }

    @Test
    void nextFollowUpRetryReturnsExistingRecordWithoutNewAudit() {
        var visit = signedVisitForScheduling();
        var date = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(7);
        var prior = new PatientFollowUp();
        prior.setId(FOLLOW_UP_ID); prior.setVisit(visit); prior.setFollowUpDate(date);
        prior.setFollowUpNotes("Review"); prior.setStatus("SCHEDULED");
        when(followUpRepository.lockForNextFollowUp(VISIT_ID)).thenReturn(java.util.List.of(prior));
        assertSame(prior, service.scheduleNextFollowUp(VISIT_ID, DOCTOR_A_ID, date, " Review "));
        // Existing signed-record endpoint shares the same protection.
        assertSame(prior, service.scheduleFollowUp(VISIT_ID, DOCTOR_A_ID, date, "Review"));
        verify(followUpRepository, never()).save(any());
        verifyNoInteractions(lifecycleAudit, activityService);
    }

    @Test
    void nextFollowUpDoesNotOverwriteDifferentActivePlan() {
        var visit = signedVisitForScheduling();
        var date = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(7);
        var prior = new PatientFollowUp();
        prior.setVisit(visit); prior.setFollowUpDate(date); prior.setStatus("SCHEDULED");
        when(followUpRepository.lockForNextFollowUp(VISIT_ID)).thenReturn(java.util.List.of(prior));
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.scheduleNextFollowUp(VISIT_ID, DOCTOR_A_ID, date.plusDays(1), ""));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, error.getStatusCode());
        verify(followUpRepository, never()).save(any());
    }

    @Test
    void nextFollowUpRequiresSignedVisitAndAuthorizedDoctor() {
        var visit = signedVisitForScheduling();
        visit.setConsultationStatus("DRAFT");
        var date = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(1);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.scheduleNextFollowUp(VISIT_ID, DOCTOR_A_ID, date, ""));
        assertThrows(FollowUpResourceNotFoundException.class,
                () -> service.scheduleNextFollowUp(VISIT_ID, DOCTOR_B_ID, date, ""));
        verify(followUpRepository, never()).save(any());
    }

    @Test
    void nextFollowUpCreatesAuditedRecordOnlyOnceAndRejectsPastDate() {
        signedVisitForScheduling();
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.scheduleNextFollowUp(VISIT_ID, DOCTOR_A_ID, today.minusDays(1), ""));
        when(followUpRepository.lockForNextFollowUp(VISIT_ID)).thenReturn(java.util.List.of());
        when(followUpRepository.save(any(PatientFollowUp.class))).thenAnswer(invocation -> {
            PatientFollowUp saved = invocation.getArgument(0);
            saved.setId(FOLLOW_UP_ID); return saved;
        });
        assertEquals(FOLLOW_UP_ID, service.scheduleNextFollowUp(VISIT_ID, DOCTOR_A_ID, today, "").getId());
        verify(lifecycleAudit, times(1)).save(any());
        verify(activityService, times(1)).recordActivity(DOCTOR_A_ID,
                DoctorActivity.ActionType.FOLLOW_UP_SCHEDULED, DoctorActivity.EntityType.FOLLOW_UP, FOLLOW_UP_ID);
    }

    @Test
    void repeatedCompletionAndCancellationDoNotRecordDuplicateEvents() {
        PatientFollowUp completed = followUp();
        completed.setStatus("COMPLETED");
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID))
                .thenReturn(Optional.of(completed));
        service.completeFollowUp(FOLLOW_UP_ID, DOCTOR_A_ID);

        PatientFollowUp cancelled = followUp();
        cancelled.setStatus("CANCELLED");
        when(followUpRepository.findByIdForUpdate(FOLLOW_UP_ID + 1))
                .thenReturn(Optional.of(cancelled));
        service.cancelFollowUp(FOLLOW_UP_ID + 1, DOCTOR_A_ID, "Already cancelled");

        verify(activityService, never()).recordActivity(anyLong(), any(), any(), anyLong());
    }
    @Test
    void bulkFollowUpsMapsAllStatusesAndUsesDoctorScopedRepositoryQuery() {
        LocalDate followUpDate = LocalDate.of(2026, 11, 20);
        LocalDate visitDate = LocalDate.of(2026, 10, 1);
        var scheduled = new Object[] {20L, 10L, 5L, "Ada Patient", followUpDate, visitDate,
                "notes", "SCHEDULED", java.time.LocalDateTime.now(), null, null};
        var completed = new Object[] {21L, 11L, 6L, "Grace Patient", followUpDate, visitDate,
                null, "COMPLETED", java.time.LocalDateTime.now(), java.time.LocalDateTime.now(), null};
        var cancelled = new Object[] {22L, 12L, 7L, "Lin Patient", followUpDate, visitDate,
                null, "CANCELLED", java.time.LocalDateTime.now(), null, null};
        when(followUpRepository.findAllWithDetailsForDoctor(DOCTOR_A_ID))
                .thenReturn(java.util.List.of(scheduled, completed, cancelled));

        var rows = service.getAllFollowUpsForDoctor(DOCTOR_A_ID);

        assertEquals(3, rows.size());
        assertEquals(java.util.List.of("SCHEDULED", "COMPLETED", "CANCELLED"),
                rows.stream().map(PatientFollowUpService.BulkFollowUpRow::status).toList());
        assertEquals("Ada Patient", rows.get(0).patientName());
        assertEquals(5L, rows.get(0).patientId());
        assertEquals(20L, rows.get(0).followUpId());
        assertEquals(10L, rows.get(0).visitId());
        assertEquals(visitDate, rows.get(0).previousVisitDate());
        verify(followUpRepository).findAllWithDetailsForDoctor(DOCTOR_A_ID);
    }

    @Test
    void bulkFollowUpsReturnsEmptyListWhenDoctorHasNoFollowUps() {
        when(followUpRepository.findAllWithDetailsForDoctor(DOCTOR_A_ID))
                .thenReturn(java.util.List.of());
        assertTrue(service.getAllFollowUpsForDoctor(DOCTOR_A_ID).isEmpty());
        verify(followUpRepository).findAllWithDetailsForDoctor(DOCTOR_A_ID);
    }
    private static PatientFollowUp followUp() {
        return followUp(DOCTOR_A_ID);
    }
    private static PatientFollowUp followUp(Long doctorId) {
        PatientFollowUp followUp = new PatientFollowUp();
        followUp.setId(FOLLOW_UP_ID);
        followUp.setVisit(visit(doctorId));
        followUp.setFollowUpDate(LocalDate.of(2026, 11, 20));
        followUp.setStatus("SCHEDULED");
        return followUp;
    }

    private static PatientVisit visit(Long doctorId) {
        Doctor doctor = new Doctor();
        doctor.setId(doctorId);
        Patient patient = new Patient();
        patient.setId(5L);
        patient.setDoctorAccount(doctor);
        PatientVisit visit = new PatientVisit();
        visit.setId(VISIT_ID);
        visit.setPatient(patient);
        return visit;
    }
}


