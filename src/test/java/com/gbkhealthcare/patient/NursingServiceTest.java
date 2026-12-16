package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import jakarta.validation.Validation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NursingServiceTest {
    private NursingQueueEntryRepository queue;
    private NursingIntakeRecordRepository intakes;
    private NursingIntakeAuditEventRepository audit;
    private DoctorQueueEntryRepository doctorQueue;
    private NursingService service;
    private StaffAccount nurse;

    @BeforeEach void setUp() {
        queue = mock(NursingQueueEntryRepository.class); intakes = mock(NursingIntakeRecordRepository.class);
        audit = mock(NursingIntakeAuditEventRepository.class); doctorQueue = mock(DoctorQueueEntryRepository.class);
        service = new NursingService(queue, intakes, audit, doctorQueue); nurse = mock(StaffAccount.class); when(nurse.getId()).thenReturn(12L);
    }

    @Test void queueRetrievalUsesSharedEmergencyOrderedRepositoryQuery() {
        when(queue.findActiveQueue()).thenReturn(List.of());
        assertTrue(service.activeQueue().isEmpty());
        verify(queue).findActiveQueue();
    }

    @Test void exactEncounterContextReturnsTheOriginalComplaintOnlyToTheCurrentClaimOwner() {
        var entry = claimedQueue();
        var visit = entry.getVisit();
        when(visit.getPatientReportedComplaints()).thenReturn("Synthetic original statement");
        when(queue.findByVisit_Id(31L)).thenReturn(Optional.of(entry));

        var context = service.encounterContext(31L, nurse);

        assertEquals(31L, context.patientVisitId());
        assertEquals(9L, context.queueEntryId());
        assertEquals("CLAIMED", context.status());
        assertTrue(context.ownedByCurrentNurse());
        assertEquals("Synthetic original statement", context.patientReportedComplaints());
        assertNull(context.handoff());
        verify(visit, never()).getChiefComplaints();
        verifyNoInteractions(intakes, audit, doctorQueue);
    }

    @Test void unclaimedAndOtherNursesClaimsExposeOnlyTheirQueueState() {
        var entry = claimedQueue();
        var visit = entry.getVisit();
        when(entry.getStatus()).thenReturn("WAITING", "CLAIMED");
        when(entry.getClaimedByStaffId()).thenReturn(null, 88L);
        when(queue.findByVisit_Id(31L)).thenReturn(Optional.of(entry));

        var waiting = service.encounterContext(31L, nurse);
        assertEquals("WAITING", waiting.status());
        assertFalse(waiting.ownedByCurrentNurse());
        assertNull(waiting.patientReportedComplaints());
        assertNull(waiting.handoff());

        var claimedByAnother = service.encounterContext(31L, nurse);
        assertEquals("CLAIMED", claimedByAnother.status());
        assertFalse(claimedByAnother.ownedByCurrentNurse());
        assertNull(claimedByAnother.patientReportedComplaints());
        assertNull(claimedByAnother.handoff());
        verifyNoInteractions(visit, intakes, audit, doctorQueue);
    }

    @Test void handedOffContextConfirmsDoctorQueuePlacementForTheFormerClaimOwner() {
        var entry = claimedQueue();
        var visit = entry.getVisit();
        var doctor = mock(Doctor.class);
        var target = mock(DoctorQueueEntry.class);
        LocalDateTime handedOffAt = LocalDateTime.of(2026, 12, 7, 11, 30);
        when(entry.getStatus()).thenReturn("HANDED_OFF");
        when(entry.getHandedOffAt()).thenReturn(handedOffAt);
        when(visit.getId()).thenReturn(31L);
        when(doctor.getId()).thenReturn(4L);
        when(target.getPatientVisit()).thenReturn(visit);
        when(target.getAssignedDoctor()).thenReturn(doctor);
        when(target.getId()).thenReturn(76L);
        when(queue.findByVisit_Id(31L)).thenReturn(Optional.of(entry));
        when(doctorQueue.findByNursingQueueEntry_Id(9L)).thenReturn(Optional.of(target));

        var confirmed = service.encounterContext(31L, nurse);

        assertEquals("HANDED_OFF", confirmed.status());
        assertNull(confirmed.patientReportedComplaints());
        assertEquals(new NursingHandoffResponse(76L, 31L, 4L, "WAITING", handedOffAt), confirmed.handoff());
        verify(visit, never()).getPatientReportedComplaints();
        verify(target, never()).getStatus();
        verifyNoInteractions(intakes, audit);
    }

    @Test void handedOffContextAllowsTheOriginalReceptionActorToSeeOnlyTheState() {
        var entry = claimedQueue();
        var visit = entry.getVisit();
        when(entry.getStatus()).thenReturn("HANDED_OFF");
        when(entry.getClaimedByStaffId()).thenReturn(88L);
        when(visit.getCheckedInByStaffId()).thenReturn(12L, 77L);
        when(queue.findByVisit_Id(31L)).thenReturn(Optional.of(entry));

        var originalActor = service.encounterContext(31L, nurse);

        assertEquals("HANDED_OFF", originalActor.status());
        assertFalse(originalActor.ownedByCurrentNurse());
        assertNull(originalActor.patientReportedComplaints());
        assertNull(originalActor.handoff());
        var unrelated = assertThrows(ResponseStatusException.class, () -> service.encounterContext(31L, nurse));
        assertEquals(HttpStatus.NOT_FOUND, unrelated.getStatusCode());
        verify(visit, never()).getPatientReportedComplaints();
        verifyNoInteractions(intakes, audit, doctorQueue);
    }

    @Test void missingVisitReturnsNotFoundAndMissingActorCannotLookUpAVisit() {
        var absent = assertThrows(ResponseStatusException.class, () -> service.encounterContext(99L, nurse));
        assertEquals(HttpStatus.NOT_FOUND, absent.getStatusCode());
        var anonymous = assertThrows(ResponseStatusException.class, () -> service.encounterContext(98L, null));
        assertEquals(HttpStatus.UNAUTHORIZED, anonymous.getStatusCode());
        verify(queue).findByVisit_Id(99L);
        verifyNoMoreInteractions(queue);
    }

    @Test void claimUsesLockedRowAndPreventsSecondClaim() {
        NursingQueueEntry entry = responseQueueEntry();
        when(entry.getStatus()).thenReturn("WAITING", "CLAIMED", "CLAIMED");
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        assertEquals("CLAIMED", service.claim(9L, nurse).status());
        assertThrows(ResponseStatusException.class, () -> service.claim(9L, nurse));
        verify(queue, times(2)).findByIdForUpdate(9L);
        verify(queue).save(entry);
        verify(audit).save(argThat(event -> event.getActionType().equals("CLAIMED") && event.getActorStaffId().equals(12L)));
    }

    @Test void claimingNurseCanReleaseClaimOnceAndAuditTheCurrentIntakeRevision() {
        NursingQueueEntry entry = responseQueueEntry();
        when(entry.getStatus()).thenReturn("CLAIMED", "WAITING", "WAITING");
        when(entry.getClaimedByStaffId()).thenReturn(12L, null);
        when(entry.getClaimedAt()).thenReturn(null);
        when(intakes.findMaxRevision(9L)).thenReturn(3);
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        when(queue.save(entry)).thenReturn(entry);

        NursingQueueItemResponse released = service.releaseClaim(9L, nurse);

        assertEquals("WAITING", released.status());
        assertNull(released.claimedByStaffId());
        assertNull(released.claimedAt());
        verify(entry).releaseClaim();
        verify(queue).save(entry);
        verify(audit).save(argThat(event -> event.getActionType().equals("CLAIM_RELEASED")
                && event.getActorStaffId().equals(12L) && event.getRevision().equals(3)));
        verify(intakes, never()).save(any(NursingIntakeRecord.class));

        ResponseStatusException duplicate = assertThrows(
                ResponseStatusException.class, () -> service.releaseClaim(9L, nurse));
        assertEquals(HttpStatus.CONFLICT, duplicate.getStatusCode());
        verify(audit, times(1)).save(any(NursingIntakeAuditEvent.class));
    }

    @Test void anotherNurseCannotReleaseAClaim() {
        NursingQueueEntry entry = claimedQueue();
        when(entry.getClaimedByStaffId()).thenReturn(88L);
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));

        ResponseStatusException denied = assertThrows(
                ResponseStatusException.class, () -> service.releaseClaim(9L, nurse));

        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
        verify(queue, never()).save(any(NursingQueueEntry.class));
        verify(audit, never()).save(any(NursingIntakeAuditEvent.class));
        verifyNoInteractions(intakes);
    }

    @Test void releasedClaimCanBeReclaimedThroughLockedStateTransitions() {
        NursingQueueEntry entry = realClaimedQueueEntry();
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        when(queue.save(entry)).thenReturn(entry);
        when(intakes.findMaxRevision(9L)).thenReturn(2);

        NursingQueueItemResponse released = service.releaseClaim(9L, nurse);
        NursingQueueItemResponse reclaimed = service.claim(9L, nurse);

        assertEquals("WAITING", released.status());
        assertNull(released.claimedByStaffId());
        assertNull(released.claimedAt());
        assertEquals("CLAIMED", reclaimed.status());
        assertEquals(12L, reclaimed.claimedByStaffId());
        assertNotNull(reclaimed.claimedAt());
        verify(queue, times(2)).findByIdForUpdate(9L);
        verify(queue, times(2)).save(entry);
        verify(audit).save(argThat(event -> event.getActionType().equals("CLAIM_RELEASED")));
        verify(audit).save(argThat(event -> event.getActionType().equals("CLAIMED")));
    }

    @Test void handedOffOrDoctorStartedEncountersCannotBeReleased() {
        NursingQueueEntry handedOff = claimedQueue();
        when(handedOff.getStatus()).thenReturn("HANDED_OFF");
        when(handedOff.getHandedOffAt()).thenReturn(LocalDateTime.now());
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(handedOff));

        ResponseStatusException handedOffConflict = assertThrows(
                ResponseStatusException.class, () -> service.releaseClaim(9L, nurse));
        assertEquals(HttpStatus.CONFLICT, handedOffConflict.getStatusCode());

        NursingQueueEntry doctorStarted = claimedQueue();
        when(doctorStarted.getVisit().getEncounterStatus()).thenReturn("IN_CONSULTATION");
        when(queue.findByIdForUpdate(10L)).thenReturn(Optional.of(doctorStarted));

        ResponseStatusException consultationConflict = assertThrows(
                ResponseStatusException.class, () -> service.releaseClaim(10L, nurse));
        assertEquals(HttpStatus.CONFLICT, consultationConflict.getStatusCode());
        verify(queue, never()).save(any(NursingQueueEntry.class));
        verify(audit, never()).save(any(NursingIntakeAuditEvent.class));
    }

    @Test void bmiIsCalculatedFromHeightAndWeightAndUnavailableValuesStayNull() {
        NursingIntakeRequest request = request(new BigDecimal("170"), new BigDecimal("70"));
        assertEquals(new BigDecimal("24.22"), NursingService.calculateBmi(request));
        assertNull(NursingService.calculateBmi(request(null, null)));
        assertNull(NursingService.calculateBmi(request(new BigDecimal("170"), null)));
    }

    @Test void clinicalValuesAreValidatedWhileUnavailableMeasurementsMayRemainNull() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        assertTrue(validator.validate(request(null, null)).isEmpty());
        NursingIntakeRequest invalid = new NursingIntakeRequest(70, 90, 300, new BigDecimal("50"), 2, 120,
                new BigDecimal("10"), new BigDecimal("700"), "", "", "");
        assertFalse(validator.validate(invalid).isEmpty());
    }

    @Test void oxygenSaturationMustBeAtLeastOneAndBloodPressureMustBeConsistent() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        NursingIntakeRequest zeroOxygen = new NursingIntakeRequest(120, 80, 70, new BigDecimal("36.5"), 16, 0,
                null, null, "", "", "");
        var oxygenViolations = validator.validate(zeroOxygen);
        assertEquals(1, oxygenViolations.size());
        assertEquals("oxygenSaturation", oxygenViolations.iterator().next().getPropertyPath().toString());
        assertTrue(validator.validate(new NursingIntakeRequest(120, 80, 70, new BigDecimal("36.5"), 16, 1,
                null, null, "", "", "")).isEmpty());

        NursingIntakeRequest inconsistentPressure = new NursingIntakeRequest(80, 80, 70, new BigDecimal("36.5"), 16, 98,
                null, null, "", "", "");
        var pressureViolations = validator.validate(inconsistentPressure);
        assertEquals(1, pressureViolations.size());
        assertEquals("bloodPressureConsistent", pressureViolations.iterator().next().getPropertyPath().toString());
    }

    @Test void controllerRequiresActiveNurseRole() {
        StaffAccessService access = mock(StaffAccessService.class);
        NursingService nursing = mock(NursingService.class);
        NursingController controller = new NursingController(access, nursing);
        org.springframework.security.oauth2.jwt.Jwt jwt = mock(org.springframework.security.oauth2.jwt.Jwt.class);
        when(access.requireRole(jwt, StaffRole.NURSE)).thenReturn(nurse);
        when(queue.findActiveQueue()).thenReturn(List.of());
        assertTrue(controller.queue(jwt).isEmpty());
        verify(access).requireRole(jwt, StaffRole.NURSE);
        controller.release(jwt, 9L);
        verify(access, times(2)).requireRole(jwt, StaffRole.NURSE);
        verify(nursing).releaseClaim(9L, nurse);
        when(access.requireRole(jwt, StaffRole.NURSE)).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThrows(ResponseStatusException.class, () -> controller.queue(jwt));
        assertThrows(ResponseStatusException.class, () -> controller.release(jwt, 9L));
    }

    @Test void saveIntakePersistsRevisionAndAuditWithoutChangingVisit() {
        NursingQueueEntry entry = claimedQueue();
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        when(intakes.findMaxRevision(9L)).thenReturn(2);
        when(intakes.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        NursingIntakeResponse saved = service.saveIntake(9L, nurse, request(new BigDecimal("170"), new BigDecimal("70")));
        assertEquals(3, saved.revision()); assertEquals("DRAFT", saved.recordState()); assertEquals(new BigDecimal("24.22"), saved.bmi());
        verify(intakes).save(any(NursingIntakeRecord.class)); verify(audit).save(argThat(event -> event.getActionType().equals("INTAKE_SAVED")));
        verifyNoInteractions(doctorQueue);
    }

    @Test void handoffCreatesSignedSnapshotDoctorQueueAndAuditAtomically() {
        NursingQueueEntry entry = claimedQueue(); PatientVisit visit = mock(PatientVisit.class); Doctor doctor = mock(Doctor.class);
        when(entry.getVisit()).thenReturn(visit); when(visit.getAssignedDoctor()).thenReturn(doctor); when(visit.getId()).thenReturn(31L); when(doctor.getId()).thenReturn(4L);
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        NursingIntakeRecord latest = mock(NursingIntakeRecord.class);
        when(intakes.findTopByQueueEntry_IdOrderByRevisionDesc(9L)).thenReturn(Optional.of(latest));
        when(intakes.findMaxRevision(9L)).thenReturn(1);
        when(intakes.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(doctorQueue.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        NursingHandoffResponse response = service.handoff(9L, nurse);
        assertEquals(31L, response.patientVisitId()); assertEquals(4L, response.assignedDoctorId()); assertEquals("WAITING", response.status());
        verify(queue).save(entry); verify(doctorQueue).save(any(DoctorQueueEntry.class));
        verify(audit).save(argThat(event -> event.getActionType().equals("HANDED_OFF")));
    }

    @Test void sharedHandoffPreservesOriginalMeasurementsAndIndependentDoctorQueue() {
        var entry = eligibleSharedTarget();
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        when(queue.findById(9L)).thenReturn(Optional.of(entry));
        NursingIntakeRecord source = stubSharedOriginal();
        var preview = service.sharedVitals(9L, nurse);
        assertEquals(91L, preview.origin().recordId());
        assertEquals(80, preview.pulseRate());
        assertEquals("Documented allergy", preview.allergies());
        when(intakes.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(doctorQueue.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var receipt = service.handoffSharedVitals(9L, nurse, new SharedVitalsRequest(91L, true, "", "Reviewed current medication", "Current visit note"));
        assertEquals(31L, receipt.patientVisitId());
        assertEquals(4L, receipt.assignedDoctorId());
        var captor = org.mockito.ArgumentCaptor.forClass(NursingIntakeRecord.class);
        verify(intakes).save(captor.capture());
        NursingIntakeRecord snapshot = captor.getValue();
        assertSame(source, snapshot.getSharedFrom());
        assertEquals(80, snapshot.getPulseRate());
        assertEquals(12L, snapshot.getNurseStaffId());
        assertEquals("Documented allergy", snapshot.getAllergies());
        assertEquals("Reviewed current medication", snapshot.getMedicationReconciliation());
        assertEquals("Current visit note", snapshot.getNursingNotes());
        assertEquals(91L, NursingIntakeResponse.from(snapshot).sharedVitalsOrigin().recordId());
        assertEquals("HANDED_OFF", entry.getStatus());
        verify(audit).save(argThat(event -> event.getActionType().equals("SHARED_VITALS_HANDOFF")));
        verify(doctorQueue).save(argThat(q -> q.getPatientVisit().getId().equals(31L)));
        assertThrows(ResponseStatusException.class, () -> service.handoffSharedVitals(9L, nurse,
                new SharedVitalsRequest(91L, true, "", "", "")));
        verify(doctorQueue, times(1)).save(any());
    }

    @Test void staleSourceOrMissingConfirmationCannotHandoff() {
        var entry = eligibleSharedTarget();
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        stubSharedOriginal();
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.handoffSharedVitals(9L, nurse, new SharedVitalsRequest(91L, false, "", "", ""))).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.handoffSharedVitals(9L, nurse, new SharedVitalsRequest(92L, true, "", "", ""))).getStatusCode());
        verify(intakes, never()).save(any());
        verifyNoInteractions(audit, doctorQueue);
    }

    @Test void emergencyOrSavedDraftRequiresRegularIntake() {
        var entry = eligibleSharedTarget();
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        var request = new SharedVitalsRequest(91L, true, "", "", "");
        when(entry.getVisit().isEmergencyPriority()).thenReturn(true);
        assertThrows(ResponseStatusException.class, () -> service.handoffSharedVitals(9L, nurse, request));
        when(entry.getVisit().isEmergencyPriority()).thenReturn(false);
        when(intakes.findMaxRevision(9L)).thenReturn(1);
        assertThrows(ResponseStatusException.class, () -> service.handoffSharedVitals(9L, nurse, request));
        verify(intakes, never()).findSharedVitalsSources(anyLong(), anyLong(), anyLong(), any(), any(), any(), any());
        verify(intakes, never()).save(any());
        verifyNoInteractions(audit, doctorQueue);
    }

    @Test void otherStaffCannotReadOrReuseSharedVitals() {
        var entry = claimedQueue();
        when(entry.getClaimedByStaffId()).thenReturn(99L);
        when(queue.findById(9L)).thenReturn(Optional.of(entry));
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.sharedVitals(9L, nurse)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.handoffSharedVitals(9L, nurse, new SharedVitalsRequest(91L, true, "", "", ""))).getStatusCode());
        verifyNoInteractions(intakes, audit, doctorQueue);
    }

    private NursingQueueEntry eligibleSharedTarget() {
        var entry = realClaimedQueueEntry();
        var visit = entry.getVisit();
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        when(visit.getVisitDate()).thenReturn(day);
        when(visit.getCreatedAt()).thenReturn(day.atStartOfDay());
        when(visit.getEffectiveAttendanceId()).thenReturn(30L);
        return entry;
    }

    private NursingIntakeRecord stubSharedOriginal() {
        var originalQueue = mock(NursingQueueEntry.class);
        var originalVisit = mock(PatientVisit.class);
        when(originalQueue.getVisit()).thenReturn(originalVisit);
        when(originalVisit.getId()).thenReturn(30L);
        var source = spy(new NursingIntakeRecord(originalQueue, 11L, 2,
                new NursingIntakeRequest(120, 80, 80, new BigDecimal("36.5"), null, 98, null, null,
                        "Documented allergy", "Previous medication", "Other visit note"),
                null, "HANDED_OFF", LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))));
        doReturn(91L).when(source).getId();
        when(intakes.findSharedVitalsSources(eq(54L), eq(30L), eq(31L), any(), any(), any(), any()))
                .thenReturn(List.of(source));
        return source;
    }

    @Test void anotherNurseCannotCompleteClaimedIntake() {
        NursingQueueEntry entry = claimedQueue(); when(entry.getClaimedByStaffId()).thenReturn(88L);
        when(queue.findByIdForUpdate(9L)).thenReturn(Optional.of(entry));
        assertThrows(ResponseStatusException.class, () -> service.saveIntake(9L, nurse, request(null, null)));
        verifyNoInteractions(intakes);
    }

    @Test void auditHistoryIsReadableByTheClaimingNurseAndContainsOnlyAuditMetadata() {
        NursingQueueEntry entry = claimedQueue(); when(queue.findById(9L)).thenReturn(Optional.of(entry));
        NursingIntakeAuditEvent event = new NursingIntakeAuditEvent(9L, 33L, 12L, "INTAKE_SAVED", 1, LocalDateTime.now());
        when(audit.findAllByQueueEntryIdOrderByOccurredAtAscIdAsc(9L)).thenReturn(List.of(event));
        List<NursingAuditEventResponse> events = service.auditHistory(9L, nurse);
        assertEquals(1, events.size()); assertEquals("INTAKE_SAVED", events.get(0).actionType());
        assertEquals(12L, events.get(0).actorStaffId());
        verify(audit).findAllByQueueEntryIdOrderByOccurredAtAscIdAsc(9L);
    }

    @Test void concurrencyAndAtomicityAreBackedByPessimisticLockAndTransactions() throws Exception {
        var lock = NursingQueueEntryRepository.class.getMethod("findByIdForUpdate", Long.class).getAnnotation(org.springframework.data.jpa.repository.Lock.class);
        assertNotNull(lock); assertEquals(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE, lock.value());
        assertNotNull(NursingService.class.getMethod("claim", Long.class, StaffAccount.class).getAnnotation(org.springframework.transaction.annotation.Transactional.class));
        assertNotNull(NursingService.class.getMethod("releaseClaim", Long.class, StaffAccount.class).getAnnotation(org.springframework.transaction.annotation.Transactional.class));
        assertNotNull(NursingService.class.getMethod("saveIntake", Long.class, StaffAccount.class, NursingIntakeRequest.class).getAnnotation(org.springframework.transaction.annotation.Transactional.class));
        assertNotNull(NursingService.class.getMethod("handoff", Long.class, StaffAccount.class).getAnnotation(org.springframework.transaction.annotation.Transactional.class));
    }

    private NursingQueueEntry realClaimedQueueEntry() {
        PatientVisit visit = mock(PatientVisit.class);
        Patient patient = mock(Patient.class);
        Doctor doctor = mock(Doctor.class);
        when(visit.getPatient()).thenReturn(patient);
        when(visit.getAssignedDoctor()).thenReturn(doctor);
        when(visit.getId()).thenReturn(31L);
        when(patient.getId()).thenReturn(54L);
        when(patient.getFullName()).thenReturn("Test Patient");
        when(patient.getAge()).thenReturn(42);
        when(patient.getGender()).thenReturn("Other");
        when(patient.getPhone()).thenReturn("9000000000");
        when(doctor.getId()).thenReturn(4L);
        when(doctor.getFullName()).thenReturn("Assigned Doctor");

        NursingQueueEntry entry = spy(new NursingQueueEntry(visit));
        doReturn(9L).when(entry).getId();
        doReturn(LocalDateTime.now().minusMinutes(2)).when(entry).getCreatedAt();
        entry.claim(12L, LocalDateTime.now().minusMinutes(1));
        return entry;
    }


    private NursingQueueEntry claimedQueue() {
        NursingQueueEntry entry = mock(NursingQueueEntry.class); when(entry.getId()).thenReturn(9L);
        when(entry.getStatus()).thenReturn("CLAIMED"); when(entry.getClaimedByStaffId()).thenReturn(12L);
        PatientVisit visit = mock(PatientVisit.class); when(entry.getVisit()).thenReturn(visit); return entry;
    }
    private NursingQueueEntry responseQueueEntry() {
        NursingQueueEntry entry = claimedQueue(); PatientVisit visit = mock(PatientVisit.class); Patient patient = mock(Patient.class); Doctor doctor = mock(Doctor.class);
        when(entry.getVisit()).thenReturn(visit); when(entry.getCreatedAt()).thenReturn(LocalDateTime.now().minusMinutes(2));
        when(visit.getId()).thenReturn(31L); when(visit.getPatient()).thenReturn(patient); when(visit.getAssignedDoctor()).thenReturn(doctor);
        when(patient.getId()).thenReturn(54L); when(patient.getFullName()).thenReturn("Test Patient"); when(patient.getAge()).thenReturn(42); when(patient.getGender()).thenReturn("Other");
        when(patient.getPhone()).thenReturn("9000000000");
        when(doctor.getId()).thenReturn(4L); when(doctor.getFullName()).thenReturn("Assigned Doctor"); return entry;
    }
    private static NursingIntakeRequest request(BigDecimal height, BigDecimal weight) {
        return new NursingIntakeRequest(120, 80, 70, new BigDecimal("36.5"), 16, 98, height, weight, "", "", "");
    }
}
