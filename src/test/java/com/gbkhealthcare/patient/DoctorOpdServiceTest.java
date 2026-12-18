package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DoctorOpdServiceTest {
    private DoctorRepository doctors; private DoctorQueueEntryRepository queue; private PatientVisitRepository visits;
    private NursingIntakeRecordRepository intakes; private StaffAccountRepository staff;
    private PatientHistoryAccessEventRepository historyAudit; private DoctorOpdAuditEventRepository audit;
    private ConsultationAddendumRepository addenda; private DoctorOpdService service; private Doctor doctor; private Jwt jwt;
    private PatientFollowUpRepository followUps; private PatientFollowUpAuditEventRepository followUpAudit;

    @BeforeEach void setUp() {
        doctors = mock(DoctorRepository.class); queue = mock(DoctorQueueEntryRepository.class); visits = mock(PatientVisitRepository.class);
        intakes = mock(NursingIntakeRecordRepository.class); staff = mock(StaffAccountRepository.class);
        historyAudit = mock(PatientHistoryAccessEventRepository.class); audit = mock(DoctorOpdAuditEventRepository.class);
        addenda = mock(ConsultationAddendumRepository.class); followUps = mock(PatientFollowUpRepository.class); followUpAudit = mock(PatientFollowUpAuditEventRepository.class);
        service = new DoctorOpdService(doctors, queue, visits, intakes, staff, historyAudit, audit, addenda, followUps, followUpAudit);
        doctor = new Doctor(); doctor.setId(41L); doctor.setEmail("doctor@example.test"); doctor.setEnabled(true); doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        jwt = mock(Jwt.class); when(jwt.getSubject()).thenReturn("doctor@example.test"); when(jwt.getClaims()).thenReturn(Map.of("doctorId", 41L));
        when(doctors.findById(41L)).thenReturn(Optional.of(doctor));
    }

    @Test void queueIsScopedToTheAuthenticatedDoctor() {
        when(queue.findActiveForDoctor(41L)).thenReturn(List.of());
        assertTrue(service.queue(jwt).isEmpty()); verify(queue).findActiveForDoctor(41L);
        verify(queue, never()).findActiveForDoctor(42L);
    }

    @Test void summaryCountsOnlyTheAuthenticatedDoctorOnTheClinicCalendar() {
        when(queue.countSignedBetween(eq(41L), any(), any())).thenReturn(5L);
        when(queue.countCheckoutCompletedBetween(eq(41L), any(), any())).thenReturn(4L);
        var summary = service.queueSummary(jwt);
        assertEquals(5L, summary.signedToday());
        assertEquals(4L, summary.checkoutCompletedToday());
        var start = summary.clinicDate().atStartOfDay();
        var end = summary.clinicDate().plusDays(1).atStartOfDay();
        verify(queue).countSignedBetween(41L, start, end);
        verify(queue).countCheckoutCompletedBetween(41L, start, end);
        verifyNoMoreInteractions(queue);
    }

    @Test void summaryRejectsDisabledDoctorBeforeCounting() {
        doctor.setEnabled(false);
        assertThrows(ResponseStatusException.class, () -> service.queueSummary(jwt));
        verifyNoInteractions(queue);
    }

    @Test void unassignedDoctorCannotClaimEncounter() {
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.claim(jwt, 7L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(queue, never()).save(any());
    }

    @Test void consultationReturnsComplaintFromTheAssignedVisit() {
        DoctorQueueEntry entry = queueEntry();
        when(entry.getPatientVisit().getPatientReportedComplaints()).thenReturn("Synthetic complaint for visit 70");
        when(queue.findAssigned(7L, 41L)).thenReturn(Optional.of(entry));

        DoctorConsultationResponse response = service.consultation(jwt, 7L);

        assertEquals(7L, response.queueEntryId());
        assertEquals(70L, response.patientVisitId());
        assertEquals("Synthetic complaint for visit 70", response.patientReportedComplaints());
        verify(queue).findAssigned(7L, 41L);
    }

    @Test void anotherDoctorCannotReadAssignedVisitComplaint() {
        Doctor otherDoctor = new Doctor();
        otherDoctor.setId(42L); otherDoctor.setEmail("other-doctor@example.test");
        otherDoctor.setEnabled(true); otherDoctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        Jwt otherJwt = mock(Jwt.class);
        when(otherJwt.getSubject()).thenReturn("other-doctor@example.test");
        when(otherJwt.getClaims()).thenReturn(Map.of("doctorId", 42L));
        when(doctors.findById(42L)).thenReturn(Optional.of(otherDoctor));
        when(queue.findAssigned(7L, 42L)).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.consultation(otherJwt, 7L));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(queue).findAssigned(7L, 42L);
        verify(queue, never()).findAssigned(7L, 41L);
    }

    @Test void inactiveOrUnapprovedDoctorCannotUseOpdService() {
        doctor.setEnabled(false);
        assertThrows(ResponseStatusException.class, () -> service.queue(jwt));
        doctor.setEnabled(true); doctor.setApprovalStatus(Doctor.ApprovalStatus.REJECTED);
        assertThrows(ResponseStatusException.class, () -> service.queue(jwt));
    }

    @Test void doctorQueueLifecycleTransitionsAreStrict() {
        DoctorQueueEntry entry = new DoctorQueueEntry(mock(NursingQueueEntry.class), mock(PatientVisit.class), doctor, LocalDateTime.now());
        assertThrows(IllegalStateException.class, () -> entry.start(LocalDateTime.now()));
        entry.claim(LocalDateTime.now()); entry.start(LocalDateTime.now()); entry.hold(LocalDateTime.now()); entry.resume();
        assertEquals("IN_CONSULTATION", entry.getStatus());
        entry.sign(LocalDateTime.now()); assertEquals("CONSULTATION_SIGNED", entry.getStatus());
        assertThrows(IllegalStateException.class, () -> entry.resume());
    }

    @Test void claimUsesLockedAssignedQueueAndConcurrentSecondClaimConflicts() {
        DoctorQueueEntry entry = realQueueEntry();
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry)); when(queue.save(entry)).thenReturn(entry);
        assertEquals("CLAIMED", service.claim(jwt, 7L).status());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.claim(jwt, 7L));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode()); verify(queue, times(2)).findAssignedForUpdate(7L, 41L);
        verify(audit).save(argThat(event -> event.getActionType().equals("QUEUE_CLAIMED") && event.getDoctorId().equals(41L)));
    }

    @Test void historicalReadsAreEncounterScopedCappedAndAuditedPerRecord() {
        DoctorQueueEntry entry = queueEntry(); PatientVisit current = entry.getPatientVisit(); Patient patient = current.getPatient();
        PatientVisit historical = mock(PatientVisit.class); when(historical.getId()).thenReturn(98L); when(historical.getVisitNumber()).thenReturn(3);
        when(queue.findAssigned(7L, 41L)).thenReturn(Optional.of(entry)); when(visits.findRelevantClinicalHistory(
                eq(55L), eq(70L), any(), eq(41L), any(PageRequest.class))).thenReturn(List.of(historical));
        var history = service.relevantHistory(jwt, 7L);
        assertEquals(1, history.size());
        assertEquals(Integer.valueOf(3), history.get(0).visitNumber());
        verify(visits).findRelevantClinicalHistory(
                eq(55L), eq(70L), any(), eq(41L), eq(PageRequest.of(0, 20)));
        verify(historyAudit).save(argThat(event -> event.getDoctorId().equals(41L) && event.getPatientId().equals(55L)
                && event.getEncounterId().equals(70L) && event.getAccessedResourceId().equals(98L)));
        verify(queue).findAssigned(7L, 41L);
    }

    @Test void historyAccessWithNoRelevantRecordsStillCreatesAccessAudit() {
        DoctorQueueEntry entry = queueEntry(); when(queue.findAssigned(7L, 41L)).thenReturn(Optional.of(entry));
        when(visits.findRelevantClinicalHistory(
                eq(55L), eq(70L), any(), eq(41L), any(PageRequest.class))).thenReturn(List.of());
        assertTrue(service.relevantHistory(jwt, 7L).isEmpty());
        verify(visits).findRelevantClinicalHistory(
                eq(55L), eq(70L), any(), eq(41L), eq(PageRequest.of(0, 20)));
        verify(historyAudit).save(argThat(event -> event.getAccessedResource().equals("PATIENT_HISTORY_EMPTY") && event.getAccessedResourceId() == null));
    }

    @Test void signedNursingIntakeUsesNursingQueueIdAndReturnsLatestHandoffRevision() {
        DoctorQueueEntry entry = queueEntry();
        NursingQueueEntry nursingQueue = nursingQueueEntry(8L);
        when(entry.getNursingQueueEntry()).thenReturn(nursingQueue);
        when(queue.findAssigned(7L, 41L)).thenReturn(Optional.of(entry));
        NursingIntakeRecord latest = handedOffIntake(nursingQueue, 3, "Latest nursing note");
        when(intakes.findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(8L, "HANDED_OFF"))
                .thenReturn(Optional.of(latest));
        StaffAccount nurse = mock(StaffAccount.class);
        when(nurse.getFullName()).thenReturn("Nurse One");
        when(staff.findById(12L)).thenReturn(Optional.of(nurse));

        DoctorNursingIntakeResponse response = service.nursingIntake(jwt, 7L);

        assertEquals("Nurse One", response.nurseName());
        assertEquals(8L, response.intake().queueEntryId());
        assertEquals(3, response.intake().revision());
        assertEquals("Latest nursing note", response.intake().nursingNotes());
        assertNotNull(response.handoffAt());
        verify(queue).findAssigned(7L, 41L);
        verify(intakes).findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(8L, "HANDED_OFF");
        verify(intakes, never()).findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(7L, "HANDED_OFF");
    }

    @Test void signedNursingIntakeCannotReturnAnotherEncountersIdCollisionRecord() {
        DoctorQueueEntry entry = queueEntry();
        NursingQueueEntry thisNursingQueue = nursingQueueEntry(8L);
        NursingQueueEntry otherNursingQueue = nursingQueueEntry(7L);
        when(entry.getNursingQueueEntry()).thenReturn(thisNursingQueue);
        when(queue.findAssigned(7L, 41L)).thenReturn(Optional.of(entry));
        NursingIntakeRecord thisIntake = handedOffIntake(thisNursingQueue, 2, "This encounter's intake");
        NursingIntakeRecord otherIntake = handedOffIntake(otherNursingQueue, 99, "Other encounter's intake");
        when(intakes.findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(8L, "HANDED_OFF"))
                .thenReturn(Optional.of(thisIntake));
        when(intakes.findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(7L, "HANDED_OFF"))
                .thenReturn(Optional.of(otherIntake));
        StaffAccount nurse = mock(StaffAccount.class);
        when(nurse.getFullName()).thenReturn("Nurse One");
        when(staff.findById(12L)).thenReturn(Optional.of(nurse));

        DoctorNursingIntakeResponse response = service.nursingIntake(jwt, 7L);

        assertEquals(8L, response.intake().queueEntryId());
        assertEquals(2, response.intake().revision());
        assertEquals("This encounter's intake", response.intake().nursingNotes());
        verify(intakes).findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(8L, "HANDED_OFF");
        verify(intakes, never()).findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(7L, "HANDED_OFF");
    }

    private static NursingQueueEntry nursingQueueEntry(Long id) {
        NursingQueueEntry entry = mock(NursingQueueEntry.class);
        when(entry.getId()).thenReturn(id);
        return entry;
    }

    private static NursingIntakeRecord handedOffIntake(NursingQueueEntry entry, int revision, String notes) {
        return new NursingIntakeRecord(entry, 12L, revision,
                new NursingIntakeRequest(120, 80, 72, null, 16, 98, null, null,
                        "Penicillin", "None", notes),
                null, "HANDED_OFF", LocalDateTime.now());
    }

    @Test void followUpMovesToInProgressOnlyWhenAssignedDoctorStartsConsultation() {
        DoctorQueueEntry entry = queueEntry(); PatientVisit visit = entry.getPatientVisit();
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(91L); followUp.setStatus("SCHEDULED");
        when(visit.getSourceFollowUp()).thenReturn(followUp);
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry)); when(queue.save(entry)).thenReturn(entry);
        when(followUps.findByIdForUpdate(91L)).thenReturn(Optional.of(followUp)); when(followUps.save(followUp)).thenReturn(followUp);
        service.start(jwt, 7L);
        assertEquals("IN_PROGRESS", followUp.getStatus()); assertNotNull(followUp.getStartedAt());
        verify(followUpAudit).save(argThat(event -> event.getActionType().equals("CONSULTATION_STARTED")
                && event.getPreviousStatus().equals("SCHEDULED") && event.getNewStatus().equals("IN_PROGRESS")
                && event.getActorId().equals(41L)));
    }

    @Test void followUpCompletesInTheSameSuccessfulConsultationSigningTransaction() {
        DoctorQueueEntry entry = queueEntry(); PatientVisit visit = entry.getPatientVisit();
        when(entry.getStatus()).thenReturn("IN_CONSULTATION"); when(visit.getDiagnosis()).thenReturn("Diagnosis");
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(92L); followUp.setStatus("IN_PROGRESS");
        when(visit.getSourceFollowUp()).thenReturn(followUp);
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry)); when(queue.save(entry)).thenReturn(entry);
        when(followUps.findByIdForUpdate(92L)).thenReturn(Optional.of(followUp)); when(followUps.save(followUp)).thenReturn(followUp);
        service.sign(jwt, 7L);
        assertEquals("COMPLETED", followUp.getStatus()); assertNotNull(followUp.getCompletedAt());
        verify(followUpAudit).save(argThat(event -> event.getActionType().equals("CONSULTATION_SIGNED")
                && event.getPreviousStatus().equals("IN_PROGRESS") && event.getNewStatus().equals("COMPLETED")
                && event.getActorId().equals(41L)));
    }

    @Test void signingRequiresDiagnosisAndLeavesEncounterUnsigned() {
        DoctorQueueEntry entry = queueEntry();
        when(entry.getStatus()).thenReturn("IN_CONSULTATION");
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.sign(jwt, 7L));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
        assertEquals("A diagnosis is required before signing.", ex.getReason());
        verify(queue, never()).save(any());
        verify(audit, never()).save(any());
    }

    @Test void signingRejectsQueueEntriesThatAreNotInConsultation() {
        DoctorQueueEntry entry = queueEntry();
        when(entry.getStatus()).thenReturn("WAITING");
        when(entry.getPatientVisit().getDiagnosis()).thenReturn("Diagnosis");
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.sign(jwt, 7L));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(queue, never()).save(any());
        verify(audit, never()).save(any());
    }

    @Test void duplicateSigningIsRejectedAfterTheFirstSignature() {
        DoctorQueueEntry entry = queueEntry();
        when(entry.getStatus()).thenReturn("IN_CONSULTATION", "CONSULTATION_SIGNED");
        when(entry.getPatientVisit().getDiagnosis()).thenReturn("Diagnosis");
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry));
        when(queue.save(entry)).thenReturn(entry);

        service.sign(jwt, 7L);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.sign(jwt, 7L));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(queue, times(1)).save(entry);
        verify(audit, times(1)).save(argThat(event -> event.getActionType().equals("CONSULTATION_SIGNED")));
    }

    @Test void followUpCannotBeCompletedBeforeConsultationHasStarted() {
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(93L); followUp.setStatus("SCHEDULED");
        assertThrows(IllegalStateException.class, () -> followUp.markCompleted(LocalDateTime.now()));
        assertEquals("SCHEDULED", followUp.getStatus());
    }

    @Test void consultationDraftUsesExistingVisitFieldsAndSigningMakesItImmutable() {
        DoctorQueueEntry entry = queueEntry(); when(entry.getStatus()).thenReturn("IN_CONSULTATION", "IN_CONSULTATION", "CONSULTATION_SIGNED");
        PatientVisit visit = entry.getPatientVisit(); when(visit.getConsultationStatus()).thenReturn(null, "SIGNED"); when(visit.getDiagnosis()).thenReturn("Hypertension");
        when(visit.getPatientReportedComplaints()).thenReturn("Original check-in complaint");
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry)); when(queue.save(entry)).thenReturn(entry);
        ConsultationDraftRequest draft = new ConsultationDraftRequest("Headache", "Two days", "General fixture", "Heart fixture", "Lungs fixture", "Abdomen fixture", "Rectal fixture",
                "Hypertension", "Stable", "Review", "Follow-up advised");
        DoctorConsultationResponse saved = service.saveDraft(jwt, 7L, draft);
        assertEquals("Original check-in complaint", saved.patientReportedComplaints());
        verify(visit).setChiefComplaints("Headache");
        verify(visit).setPresentIllness("Two days");
        verify(visit).setGeneralExamination("General fixture");
        verify(visit).setHeartExamination("Heart fixture");
        verify(visit).setLungsExamination("Lungs fixture");
        verify(visit).setAbdomenExamination("Abdomen fixture");
        verify(visit).setRectalExamination("Rectal fixture");
        verify(visit).setDiagnosis("Hypertension");
        verify(visit).setAssessment("Stable");
        verify(visit).setTreatmentPlan("Review");
        verify(visit).setDoctorNotes("Follow-up advised");
        DoctorConsultationResponse signed = service.sign(jwt, 7L);
        assertEquals("Original check-in complaint", signed.patientReportedComplaints());
        verify(visit).setConsultationStatus("SIGNED"); verify(visit).setConsultationSignedAt(any());
        verify(visit).setEncounterStatus("CONSULTATION_SIGNED"); verify(visit).setCheckoutStatus("PENDING");
        assertThrows(ResponseStatusException.class, () -> service.saveDraft(jwt, 7L, draft));
        verify(audit).save(argThat(event -> event.getActionType().equals("CONSULTATION_SIGNED")));
    }

    @Test void signedConsultationCorrectionsAreAppendOnlyAddenda() {
        DoctorQueueEntry entry = queueEntry(); when(entry.getStatus()).thenReturn("CONSULTATION_SIGNED");
        when(queue.findAssignedForUpdate(7L, 41L)).thenReturn(Optional.of(entry));
        when(addenda.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        ConsultationAddendumResponse saved = service.addendum(jwt, 7L, new ConsultationAddendumRequest("Clarified medication instructions."));
        assertEquals("Clarified medication instructions.", saved.text());
        verify(addenda).save(any(ConsultationAddendum.class));
        verify(audit).save(argThat(event -> event.getActionType().equals("CONSULTATION_ADDENDUM_ADDED")));
    }

    private DoctorQueueEntry queueEntry() {
        DoctorQueueEntry entry = mock(DoctorQueueEntry.class); when(entry.getId()).thenReturn(7L); when(entry.getCreatedAt()).thenReturn(LocalDateTime.now().minusMinutes(6));
        when(entry.getStatus()).thenReturn("WAITING");
        PatientVisit visit = mock(PatientVisit.class); Patient patient = mock(Patient.class);
        when(entry.getPatientVisit()).thenReturn(visit); when(visit.getId()).thenReturn(70L); when(visit.getPatient()).thenReturn(patient);
        when(visit.getCreatedAt()).thenReturn(LocalDateTime.now()); when(patient.getId()).thenReturn(55L); when(patient.getFullName()).thenReturn("Patient");
        when(patient.getAge()).thenReturn(30); when(patient.getGender()).thenReturn("Other"); when(patient.getPhone()).thenReturn("9000000000"); return entry;
    }

    private DoctorQueueEntry realQueueEntry() {
        PatientVisit visit = mock(PatientVisit.class); Patient patient = mock(Patient.class);
        when(visit.getId()).thenReturn(70L); when(visit.getPatient()).thenReturn(patient); when(visit.getEmergencyNote()).thenReturn(null);
        when(patient.getId()).thenReturn(55L); when(patient.getFullName()).thenReturn("Patient"); when(patient.getAge()).thenReturn(30);
        when(patient.getGender()).thenReturn("Other"); when(patient.getPhone()).thenReturn("9000000000");
        return new DoctorQueueEntry(mock(NursingQueueEntry.class), visit, doctor, LocalDateTime.now().minusMinutes(6));
    }
}
