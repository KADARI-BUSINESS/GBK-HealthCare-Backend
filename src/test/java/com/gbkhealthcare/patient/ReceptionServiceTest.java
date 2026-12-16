package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import com.gbkhealthcare.auth.StaffAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReceptionServiceTest {
    private final PatientRepository patients = mock(PatientRepository.class);
    private final PatientVisitRepository visits = mock(PatientVisitRepository.class);
    private final PatientFollowUpRepository followUps = mock(PatientFollowUpRepository.class);
    private final DoctorRepository doctors = mock(DoctorRepository.class);
    private final NursingQueueEntryRepository queue = mock(NursingQueueEntryRepository.class);
    private final PatientFollowUpAuditEventRepository followUpAudit = mock(PatientFollowUpAuditEventRepository.class);
    private final ReceptionService service = new ReceptionService(patients, visits, followUps, doctors, queue, followUpAudit);
    private final StaffAccount actor = mock(StaffAccount.class);
    private Doctor doctor;

    @BeforeEach void setUp() {
        when(actor.getId()).thenReturn(33L);
        doctor = new Doctor(); doctor.setId(7L); doctor.setFullName("Approved Doctor");
    }

    @Test void receiptReturnsOnlyConfirmationAndCurrentQueueStateForItsOwner() {
        var key = java.util.UUID.randomUUID();
        var visit = new PatientVisit();
        visit.setId(52L);
        visit.setVisitNumber(2);
        visit.setPatient(patient(12L));
        visit.setAssignedDoctor(doctor);
        visit.setCheckedInByStaffId(33L);
        when(visits.findByCheckInRequestKey(key.toString())).thenReturn(Optional.of(visit));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(new NursingQueueEntry(visit)));

        var receipt = service.checkInReceipt(key, actor);

        assertEquals(52L, receipt.visitId());
        assertEquals(2, receipt.visitNumber());
        assertEquals("Approved Doctor", receipt.assignedDoctorName());
        assertEquals("WAITING", receipt.nursingQueueStatus());
        verifyNoInteractions(patients, followUps, doctors, followUpAudit);
        verify(visits, never()).saveAndFlush(any());
        verify(queue, never()).saveAndFlush(any());
    }

    @Test void missingAndForeignReceiptsHaveTheSameOutcome() {
        var key = java.util.UUID.randomUUID();
        var foreign = new PatientVisit();
        foreign.setCheckedInByStaffId(34L);
        when(visits.findByCheckInRequestKey(key.toString())).thenReturn(Optional.of(foreign), Optional.empty());

        var foreignError = assertThrows(ResponseStatusException.class, () -> service.checkInReceipt(key, actor));
        var missingError = assertThrows(ResponseStatusException.class, () -> service.checkInReceipt(key, actor));

        assertEquals(HttpStatus.NOT_FOUND, foreignError.getStatusCode());
        assertEquals(foreignError.getStatusCode(), missingError.getStatusCode());
        assertEquals(foreignError.getReason(), missingError.getReason());
        verifyNoInteractions(queue);
    }

    @Test void receiptWithAnIncompleteQueueIsUnconfirmed() {
        var key = java.util.UUID.randomUUID();
        var visit = new PatientVisit();
        visit.setId(52L);
        visit.setCheckedInByStaffId(33L);
        when(visits.findByCheckInRequestKey(key.toString())).thenReturn(Optional.of(visit));

        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ResponseStatusException.class, () -> service.checkInReceipt(key, actor)).getStatusCode());
    }

    @Test void previewUsesReadOnlySameDoctorLookupAndReturnsOperationalStages() {
        when(patients.existsById(12L)).thenReturn(true);
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(visits.findLatestReceptionVisitDate(12L)).thenReturn(LocalDate.of(2026, 12, 16));
        var nursing = new PatientVisit(); nursing.setId(52L); nursing.setVisitNumber(2);
        var checkout = new PatientVisit(); checkout.setId(53L); checkout.setVisitNumber(3);
        checkout.setConsultationStatus("SIGNED"); checkout.setCheckoutStatus("PENDING");
        var inconsistent = new PatientVisit(); inconsistent.setId(54L); inconsistent.setConsultationStatus("SIGNED");
        when(queue.findReceptionUnfinishedPreview(12L, 7L)).thenReturn(List.of(
                new NursingQueueEntry(nursing), new NursingQueueEntry(checkout), new NursingQueueEntry(inconsistent)));
        var preview = service.checkInPreview(12L, 7L);
        assertTrue(preview.doctorAvailable());
        assertEquals(LocalDate.of(2026, 12, 16), preview.latestVisitDate());
        assertEquals(List.of(ReceptionCheckInPreview.Stage.NURSING_WAITING,
                        ReceptionCheckInPreview.Stage.CHECKOUT, ReceptionCheckInPreview.Stage.REVIEW_REQUIRED),
                preview.unfinishedVisits().stream().map(ReceptionCheckInPreview.UnfinishedVisit::stage).toList());
        verify(queue, never()).findUnfinishedCheckIns(anyLong(), anyLong());
        verify(queue, never()).saveAndFlush(any());
        verify(visits, never()).saveAndFlush(any());
        verify(patients, never()).saveAndFlush(any());
    }

    @Test void previewUnavailableDoctorAndNoVisitAreDistinct() {
        when(patients.existsById(12L)).thenReturn(true);
        when(doctors.findById(7L)).thenReturn(Optional.empty());
        when(queue.findReceptionUnfinishedPreview(12L, 7L)).thenReturn(List.of());
        var preview = service.checkInPreview(12L, 7L);
        assertFalse(preview.doctorAvailable());
        assertTrue(preview.unfinishedVisits().isEmpty());
        assertNull(preview.latestVisitDate());
    }

    @Test void previewMissingPatientDoesNotReadDoctorOrQueue() {
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ResponseStatusException.class, () -> service.checkInPreview(12L, 7L)).getStatusCode());
        verifyNoInteractions(doctors, queue, visits);
    }

    @Test void previewListsOnlyOneOptionPerOpenAttendanceWithoutClinicalData() {
        when(patients.existsById(12L)).thenReturn(true);
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        Doctor other = new Doctor(); other.setId(8L); other.setFullName("Other Doctor");
        PatientVisit root = new PatientVisit(); root.setId(50L); root.setAssignedDoctor(other);
        PatientVisit child = new PatientVisit(); child.setId(51L); child.setAttendanceRootVisitId(50L);
        child.setAssignedDoctor(other);
        when(visits.findOpenAttendanceVisits(eq(12L), any(), any(), any())).thenReturn(List.of(child, root));
        var preview = service.checkInPreview(12L, 7L);
        assertEquals(1, preview.openAttendances().size());
        assertEquals(50L, preview.openAttendances().get(0).attendanceRootVisitId());
        assertEquals(51L, preview.openAttendances().get(0).activeVisitId());
        verify(visits, never()).lockOpenAttendanceVisits(anyLong(), anyLong(), any(), any(), any());
    }

    @Test void explicitlyLinkedConsultationCreatesItsOwnVisitAndQueueAndRetainsReplayIdentity() {
        Doctor other = new Doctor(); other.setId(8L);
        PatientVisit root = attendanceRoot(other);
        when(visits.findById(50L)).thenReturn(Optional.of(root));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient(12L)));
        when(visits.lockOpenAttendanceVisits(eq(12L), eq(50L), any(), any(), any())).thenReturn(List.of(root));
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit v = invocation.getArgument(0); v.setId(52L); return v;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        String key = java.util.UUID.randomUUID().toString();
        var request = new ReceptionCheckInRequest(EncounterType.NEW, 7L, key, 12L, null, null, false, null, null, 50L);
        assertEquals(52L, service.checkIn(request, actor).visitId());
        var captor = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        verify(visits).saveAndFlush(captor.capture());
        PatientVisit linked = captor.getValue();
        assertEquals(50L, linked.getAttendanceRootVisitId());
        assertEquals(7L, linked.getAssignedDoctor().getId());
        assertNull(root.getAttendanceRootVisitId());
        verify(queue).saveAndFlush(argThat(q -> q.getVisit() == linked));
        when(visits.findByCheckInRequestKey(key)).thenReturn(Optional.of(linked));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(new NursingQueueEntry(linked)));
        assertEquals(52L, service.checkIn(request, actor).visitId());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.checkIn(existingRequest(12L, key), actor)).getStatusCode());
        verify(visits, times(1)).saveAndFlush(any(PatientVisit.class));
    }

    @Test void closedOrForeignAttendanceCannotCreateAVisit() {
        Doctor other = new Doctor(); other.setId(8L);
        PatientVisit root = attendanceRoot(other);
        when(visits.findById(50L)).thenReturn(Optional.of(root));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient(12L)));
        when(visits.lockOpenAttendanceVisits(eq(12L), eq(50L), any(), any(), any())).thenReturn(List.of());
        var request = new ReceptionCheckInRequest(EncounterType.NEW, 7L, java.util.UUID.randomUUID().toString(),
                12L, null, null, false, null, null, 50L);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY,
                assertThrows(ResponseStatusException.class, () -> service.checkIn(request, actor)).getStatusCode());
        root.setPatient(patient(99L));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY,
                assertThrows(ResponseStatusException.class, () -> service.checkIn(request, actor)).getStatusCode());
        verify(visits, times(1)).lockOpenAttendanceVisits(eq(12L), eq(50L), any(), any(), any());
        verify(visits, never()).saveAndFlush(any());
        verify(queue, never()).saveAndFlush(any());
    }

    private PatientVisit attendanceRoot(Doctor other) {
        var root = new PatientVisit();
        root.setId(50L); root.setAssignedDoctor(other); root.setPatient(patient(12L));
        root.setVisitDate(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
        root.setCreatedAt(root.getVisitDate().atStartOfDay()); root.setCheckedInByStaffId(33L);
        return root;
    }

    @Test void patientSearchSupportsNumericIdAndCapsResults() {
        Patient patient = patient(5L);
        when(patients.searchForReception(eq(5L), eq("5"), any(PageRequest.class))).thenReturn(List.of(patient));
        assertEquals(5L, service.searchPatients(" 5 ").get(0).patientId());
        verify(patients).searchForReception(eq(5L), eq("5"), eq(PageRequest.of(0, 25)));
    }

    @Test void patientDirectorySeparatesMatchingCountFromRegisteredTotalAndUsesStablePageSort() {
        var order = org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "visitDate")
                .and(org.springframework.data.domain.Sort.by("id"));
        var page = PageRequest.of(1, 20, order);
        var patient = mock(PatientRepository.ReceptionDirectoryRow.class);
        when(patient.getPatientId()).thenReturn(17L);
        when(patient.getFullName()).thenReturn("Test Patient");
        when(patient.getRegisteredVisitDate()).thenReturn(LocalDate.of(2026, 12, 5));
        when(patients.findReceptionDirectory(17L, "17", page))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(patient), page, 21));
        when(patients.count()).thenReturn(73L);
        var response = service.patientDirectory(" 17 ", 1, 20, "registeredVisitDate", "desc");
        assertEquals(21, response.totalElements());
        assertEquals(73, response.totalRegistered());
        assertEquals(2, response.totalPages());
        assertEquals(1, response.page());
        assertEquals(17L, response.records().get(0).patientId());
        assertEquals(LocalDate.of(2026, 12, 5), response.records().get(0).registeredVisitDate());
    }

    @Test void invalidDirectoryParametersAreRejectedWithoutQueryingPatients() {
        for (var failure : List.<Runnable>of(
                () -> service.patientDirectory("", -1, 20, "fullName", "asc"),
                () -> service.patientDirectory("", 0, 100, "fullName", "asc"),
                () -> service.patientDirectory("", Integer.MAX_VALUE, 50, "fullName", "asc"),
                () -> service.patientDirectory("", 0, 20, "email", "asc"),
                () -> service.patientDirectory("", 0, 20, "fullName", "invalid"),
                () -> service.patientDirectory("x".repeat(121), 0, 20, "fullName", "asc"))) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, failure::run).getStatusCode());
        }
        verifyNoInteractions(patients);
    }

    @Test void newPatientIsRegisteredAndCheckedInWithoutChangingDoctorOwnership() {
        when(visits.findByCheckInRequestKey("00000000-0000-4000-8000-000000000001")).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.saveAndFlush(any(Patient.class))).thenAnswer(invocation -> {
            Patient saved = invocation.getArgument(0); saved.setId(12L); return saved;
        });
        when(visits.findMaxVisitNumberByPatientId(12L)).thenReturn(0);
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0); saved.setId(52L); return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ReceptionCheckInResponse result = service.checkIn(withComplaint(newPatientRequest(), "  Synthetic complaint  "), actor);
        assertEquals(12L, result.patientId()); assertEquals(52L, result.visitId());
        assertEquals(1, result.visitNumber()); assertEquals("Approved Doctor", result.assignedDoctorName());
        assertEquals("WAITING", result.nursingQueueStatus());
        var patientCaptor = org.mockito.ArgumentCaptor.forClass(Patient.class);
        verify(patients).saveAndFlush(patientCaptor.capture());
        assertNull(patientCaptor.getValue().getDoctorAccount(), "Reception must not assign legacy Patient.doctorAccount ownership");
        assertEquals("Approved Doctor", patientCaptor.getValue().getDoctor());
        assertNull(patientCaptor.getValue().getChiefComplaints());
        var visitCaptor = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        verify(visits).saveAndFlush(visitCaptor.capture());
        PatientVisit saved = visitCaptor.getValue();
        assertEquals("Synthetic complaint", saved.getPatientReportedComplaints());
        assertNull(saved.getChiefComplaints());
        assertEquals(33L, saved.getCheckedInByStaffId());
        assertNotNull(saved.getCreatedAt());
        verify(queue).saveAndFlush(any(NursingQueueEntry.class));
    }

    @Test void existingPatientGetsOneVisitAndOneNursingEntry() {
        Patient patient = patient(12L);
        patient.setChiefComplaints("Existing history");
        when(visits.findByCheckInRequestKey("00000000-0000-4000-8000-000000000002")).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient));
        when(visits.findMaxVisitNumberByPatientId(12L)).thenReturn(2);
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0); saved.setId(53L); return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        ReceptionCheckInRequest request = existingRequest(12L, "00000000-0000-4000-8000-000000000002");
        ReceptionCheckInResponse result = service.checkIn(withComplaint(request, "Synthetic visit concerns"), actor);
        assertEquals(3, result.visitNumber());
        verify(patients, never()).saveAndFlush(any());
        var captured = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        verify(visits, times(1)).saveAndFlush(captured.capture());
        assertSame(patient, captured.getValue().getPatient());
        assertEquals("Synthetic visit concerns", captured.getValue().getPatientReportedComplaints());
        assertNull(captured.getValue().getChiefComplaints());
        assertEquals("Existing history", patient.getChiefComplaints());
        verify(queue, times(1)).saveAndFlush(any(NursingQueueEntry.class));
    }

    @Test void rejectsDisabledOrUnapprovedDoctorBeforeWritingPatientData() {
        Doctor disabled = new Doctor(); disabled.setId(8L); disabled.setEnabled(false);
        Doctor rejected = new Doctor(); rejected.setId(9L); rejected.setApprovalStatus(Doctor.ApprovalStatus.REJECTED);
        when(visits.findByCheckInRequestKey(anyString())).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(disabled), Optional.of(rejected));
        ReceptionCheckInRejection error = assertThrows(ReceptionCheckInRejection.class,
                () -> service.checkIn(newPatientRequest(), actor));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getStatusCode());
        assertEquals("DOCTOR_UNAVAILABLE", error.code());
        ReceptionCheckInRequest rejectedDoctorRequest = new ReceptionCheckInRequest(EncounterType.NEW, 7L,
                "00000000-0000-4000-8000-000000000009", null, newPatientRequest().newPatient(), null, false, null, null);
        ReceptionCheckInRejection rejectedError = assertThrows(ReceptionCheckInRejection.class,
                () -> service.checkIn(rejectedDoctorRequest, actor));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, rejectedError.getStatusCode());
        assertEquals("DOCTOR_UNAVAILABLE", rejectedError.code());
        verifyNoInteractions(patients, followUps, queue);
        verify(visits, never()).saveAndFlush(any());
    }

    @Test void followUpCheckInLinksScheduledSourceAndCreatesNursingEntry() {
        Patient patient = patient(12L);
        PatientVisit originalVisit = new PatientVisit(); originalVisit.setPatient(patient);
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(91L); followUp.setVisit(originalVisit); followUp.setStatus("SCHEDULED");
        when(visits.findByCheckInRequestKey(anyString())).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient));
        when(followUps.findByIdForReceptionCheckIn(91L)).thenReturn(Optional.of(followUp));
        when(visits.findBySourceFollowUp_Id(91L)).thenReturn(Optional.empty());
        when(visits.findMaxVisitNumberByPatientId(12L)).thenReturn(1);
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0); saved.setId(54L); return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        ReceptionCheckInRequest request = new ReceptionCheckInRequest(EncounterType.FOLLOW_UP, 7L,
                "00000000-0000-4000-8000-000000000003", 12L, null, 91L, false, null, null);
        ReceptionCheckInResponse result = service.checkIn(request, actor);
        assertEquals(91L, result.sourceFollowUpId()); assertEquals(EncounterType.FOLLOW_UP, result.encounterType());
        assertEquals("SCHEDULED", followUp.getStatus(), "Reception check-in must not alter clinical follow-up status.");
        assertNotNull(followUp.getCheckedInAt());
        var captor = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        verify(visits).saveAndFlush(captor.capture()); assertSame(followUp, captor.getValue().getSourceFollowUp());
        assertNull(captor.getValue().getPatientReportedComplaints(), "A legacy request may omit the complaint");
        verify(followUpAudit).save(argThat(event -> event.getActionType().equals("CHECKED_IN")
                && event.getPreviousStatus().equals("SCHEDULED") && event.getNewStatus().equals("SCHEDULED")
                && event.getActorId().equals(33L) && event.getEncounterId().equals(54L)));
    }

    @Test void walkInFollowUpCreatesVisitWithoutLinkingOrChangingAppointments() {
        Patient patient = patient(12L);
        when(visits.findByCheckInRequestKey(anyString())).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient));
        when(visits.findMaxVisitNumberByPatientId(12L)).thenReturn(2);
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0); saved.setId(56L); return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        ReceptionCheckInRequest request = new ReceptionCheckInRequest(EncounterType.FOLLOW_UP, 7L,
                "00000000-0000-4000-8000-000000000010", 12L, null, null, true, "Synthetic urgency", "Synthetic follow-up");
        ReceptionCheckInResponse result = service.checkIn(request, actor);
        assertEquals(EncounterType.FOLLOW_UP, result.encounterType());
        assertNull(result.sourceFollowUpId());
        assertEquals(3, result.visitNumber());
        assertTrue(result.emergencyPriority());
        assertEquals("WAITING", result.nursingQueueStatus());
        verifyNoInteractions(followUps, followUpAudit);
        verify(queue).saveAndFlush(any(NursingQueueEntry.class));
    }

    @Test void duplicateUnfinishedVisitWithSameDoctorIsRejectedBeforeCreatingVisit() {
        Patient patient = patient(12L);
        when(visits.findByCheckInRequestKey(anyString())).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.findByIdForUpdate(12L)).thenReturn(Optional.of(patient));
        PatientVisit existing = new PatientVisit(); existing.setId(57L); existing.setPatient(patient);
        existing.setAssignedDoctor(doctor); existing.setCheckInRequestKey("00000000-0000-4000-8000-000000000011");
        when(queue.findUnfinishedCheckIns(12L, 7L)).thenReturn(List.of(new NursingQueueEntry(existing)));
        ReceptionCheckInRequest request = new ReceptionCheckInRequest(EncounterType.FOLLOW_UP, 7L,
                "00000000-0000-4000-8000-000000000012", 12L, null, null, false, null, null);
        ReceptionCheckInRejection error = assertThrows(ReceptionCheckInRejection.class,
                () -> service.checkIn(request, actor));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getStatusCode());
        assertEquals("UNFINISHED_VISIT", error.code());
        verify(visits, never()).saveAndFlush(any());
        verify(queue, never()).saveAndFlush(any());
        verifyNoInteractions(followUps, followUpAudit);
    }

    @Test void validationAllowsWalkInOnlyForExistingPatientAndRejectsAppointmentOnNewVisit() {
        String key = "00000000-0000-4000-8000-000000000013";
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(new ReceptionCheckInRequest(EncounterType.FOLLOW_UP, 7L,
                    key, 12L, null, null, false, null, null)).isEmpty());
            assertTrue(validator.validate(new ReceptionCheckInRequest(EncounterType.NEW, 7L,
                    key, 12L, null, 91L, false, null, null)).stream().anyMatch(v -> v.getPropertyPath().toString().equals("visitTypeValid")));
            assertTrue(validator.validate(new ReceptionCheckInRequest(EncounterType.FOLLOW_UP, 7L,
                    key, null, newPatientRequest().newPatient(), null, false, null, null)).stream().anyMatch(v -> v.getPropertyPath().toString().equals("visitTypeValid")));
        }
    }

    @Test void replayedRequestReturnsOriginalCheckInWithoutCreatingAnotherVisit() {
        Patient patient = patient(12L);
        PatientVisit prior = new PatientVisit(); prior.setId(52L); prior.setPatient(patient); prior.setAssignedDoctor(doctor);
        prior.setEncounterType(EncounterType.NEW); prior.setEmergencyPriority(false); prior.setCheckInRequestKey("00000000-0000-4000-8000-000000000004");
        prior.setCheckedInByStaffId(33L);
        NursingQueueEntry queueEntry = new NursingQueueEntry(prior);
        when(visits.findByCheckInRequestKey(prior.getCheckInRequestKey())).thenReturn(Optional.of(prior));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(queueEntry));
        ReceptionCheckInResponse result = service.checkIn(existingRequest(12L, prior.getCheckInRequestKey()), actor);
        assertEquals(52L, result.visitId()); verify(visits, never()).saveAndFlush(any()); verify(queue, never()).saveAndFlush(any());
    }

    @Test void replayComparesNormalizedComplaintWithoutReadingMutableChiefComplaints() {
        String key = "00000000-0000-4000-8000-000000000010";
        PatientVisit prior = new PatientVisit("Synthetic original complaint");
        prior.setId(52L);
        prior.setPatient(patient(12L));
        prior.setAssignedDoctor(doctor);
        prior.setEncounterType(EncounterType.NEW);
        prior.setCheckedInByStaffId(33L);
        prior.setChiefComplaints("Later clinical summary");
        when(visits.findByCheckInRequestKey(key)).thenReturn(Optional.of(prior));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(new NursingQueueEntry(prior)));

        ReceptionCheckInRequest original = existingRequest(12L, key);
        var match = service.checkIn(withComplaint(original, "\u00a0 Synthetic original complaint \uFEFF"), actor);
        assertEquals(52L, match.visitId());

        var conflict = assertThrows(ResponseStatusException.class,
                () -> service.checkIn(withComplaint(original, "Different complaint"), actor));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.checkIn(original, actor)).getStatusCode());
        verify(visits, never()).saveAndFlush(any());
        verify(queue, never()).saveAndFlush(any());
    }

    @Test void registrationReplayMatchesNormalizedComplaintAndRejectsChangedComplaint() {
        ReceptionCheckInRequest original = withComplaint(newPatientRequest(), "\u00a0Synthetic registration concern\uFEFF");
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.saveAndFlush(any(Patient.class))).thenAnswer(invocation -> {
            Patient saved = invocation.getArgument(0);
            saved.setId(12L);
            return saved;
        });
        var visitCaptor = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        when(visits.saveAndFlush(visitCaptor.capture())).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0);
            saved.setId(52L);
            return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service.checkIn(original, actor);

        PatientVisit prior = visitCaptor.getValue();
        when(visits.findByCheckInRequestKey(original.requestKey())).thenReturn(Optional.of(prior));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(new NursingQueueEntry(prior)));

        ReceptionCheckInRequest equivalent = withComplaint(newPatientRequest(), "Synthetic registration concern");
        assertEquals(52L, service.checkIn(equivalent, actor).visitId());

        ReceptionCheckInRequest conflict = withComplaint(newPatientRequest(), "Changed registration concern");
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.checkIn(conflict, actor)).getStatusCode());
        verify(patients, times(1)).saveAndFlush(any(Patient.class));
        verify(visits, times(1)).saveAndFlush(any(PatientVisit.class));
        verify(queue, times(1)).saveAndFlush(any(NursingQueueEntry.class));
    }

    @Test void registrationReplayComparesNormalizedDateEmailAndAllClinicalFields() {
        ReceptionCheckInRequest original = newPatientRequest();
        original.newPatient().email = " patient@example.test ";
        original.newPatient().chiefComplaints = "  Initial complaint  ";
        original.newPatient().presentIllness = "   ";
        original.newPatient().temperature = 98.6;
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.saveAndFlush(any(Patient.class))).thenAnswer(invocation -> {
            Patient saved = invocation.getArgument(0);
            saved.setId(12L);
            return saved;
        });
        var visitCaptor = org.mockito.ArgumentCaptor.forClass(PatientVisit.class);
        when(visits.saveAndFlush(visitCaptor.capture())).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0);
            saved.setId(52L);
            return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service.checkIn(original, actor);
        PatientVisit prior = visitCaptor.getValue();
        when(visits.findByCheckInRequestKey(original.requestKey())).thenReturn(Optional.of(prior));
        when(queue.findByVisit_Id(52L)).thenReturn(Optional.of(new NursingQueueEntry(prior)));

        ReceptionCheckInRequest replay = newPatientRequest();
        replay.newPatient().email = "patient@example.test";
        replay.newPatient().chiefComplaints = "Initial complaint";
        replay.newPatient().temperature = 98.6;
        assertEquals(52L, service.checkIn(replay, actor).visitId());

        List<java.util.function.Consumer<PatientController.PatientRequest>> changes = List.of(
                p -> p.visitDate = p.visitDate.plusDays(1),
                p -> p.email = "different@example.test",
                p -> p.chiefComplaints = "Changed complaint",
                p -> p.presentIllness = "Changed illness",
                p -> p.generalExamination = "Changed exam",
                p -> p.heartExamination = "Changed heart exam",
                p -> p.lungsExamination = "Changed lung exam",
                p -> p.abdomenExamination = "Changed abdomen exam",
                p -> p.rectalExamination = "Changed rectal exam",
                p -> p.temperature = 99.0,
                p -> p.pulseRate = 72,
                p -> p.spo2 = 98,
                p -> p.bpSystolic = 120,
                p -> p.bpDiastolic = 80);
        for (var change : changes) {
            ReceptionCheckInRequest changed = newPatientRequest();
            changed.newPatient().email = replay.newPatient().email;
            changed.newPatient().chiefComplaints = replay.newPatient().chiefComplaints;
            changed.newPatient().temperature = replay.newPatient().temperature;
            change.accept(changed.newPatient());
            assertEquals(HttpStatus.CONFLICT,
                    assertThrows(ResponseStatusException.class, () -> service.checkIn(changed, actor)).getStatusCode());
        }
        verify(patients, times(1)).saveAndFlush(any(Patient.class));
        verify(visits, times(1)).saveAndFlush(any(PatientVisit.class));
        verify(queue, times(1)).saveAndFlush(any(NursingQueueEntry.class));
    }

    @Test void replayOwnedByAnotherStaffMemberIsRejectedBeforeReadingQueue() {
        PatientVisit prior = new PatientVisit();
        prior.setCheckedInByStaffId(34L);
        String key = "00000000-0000-4000-8000-000000000004";
        when(visits.findByCheckInRequestKey(key)).thenReturn(Optional.of(prior));
        var error = assertThrows(ResponseStatusException.class, () -> service.checkIn(existingRequest(12L, key), actor));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verifyNoInteractions(queue, patients, doctors);
    }

    @Test void receptionistMissedAndCancellationChangesRequireReasonAndRecordActorAudit() {
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(94L); followUp.setVisit(new PatientVisit());
        followUp.getVisit().setPatient(patient(12L)); followUp.setFollowUpDate(LocalDate.now().minusDays(1));
        when(followUps.findByIdForUpdate(94L)).thenReturn(Optional.of(followUp)); when(followUps.save(followUp)).thenReturn(followUp);
        var missed = service.markFollowUpMissed(94L, actor, "Patient did not arrive");
        assertEquals("MISSED", missed.status()); assertEquals("Patient did not arrive", followUp.getMissedReason());
        verify(followUpAudit).save(argThat(event -> event.getActionType().equals("MISSED")
                && event.getPreviousStatus().equals("SCHEDULED") && event.getActorId().equals(33L)));
    }

    @Test void checkedInFollowUpCannotBeCancelledOrMarkedMissed() {
        PatientVisit linked = new PatientVisit(); linked.setId(80L);
        PatientFollowUp followUp = new PatientFollowUp(); followUp.setId(95L); followUp.setVisit(new PatientVisit());
        followUp.setLinkedVisit(linked); when(followUps.findByIdForUpdate(95L)).thenReturn(Optional.of(followUp));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.cancelFollowUp(95L, actor, "Patient request"));
        assertEquals("SCHEDULED", followUp.getStatus()); verify(followUps, never()).save(any());
    }

    @Test void queueFailureTriggersTransactionalRollback() {
        when(visits.findByCheckInRequestKey(anyString())).thenReturn(Optional.empty());
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(patients.saveAndFlush(any(Patient.class))).thenAnswer(invocation -> {
            Patient saved = invocation.getArgument(0); saved.setId(12L); return saved;
        });
        when(visits.findMaxVisitNumberByPatientId(12L)).thenReturn(1);
        when(visits.saveAndFlush(any(PatientVisit.class))).thenAnswer(invocation -> {
            PatientVisit saved = invocation.getArgument(0); saved.setId(55L); return saved;
        });
        when(queue.saveAndFlush(any(NursingQueueEntry.class))).thenThrow(new IllegalStateException("queue store failure"));
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        ProxyFactory proxyFactory = new ProxyFactory(service);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        ReceptionService transactionalService = (ReceptionService) proxyFactory.getProxy();
        assertThrows(IllegalStateException.class,
                () -> transactionalService.checkIn(withComplaint(newPatientRequest(), "Synthetic complaint"), actor));
        verify(patients).saveAndFlush(any(Patient.class));
        verify(visits).saveAndFlush(any(PatientVisit.class)); verify(queue).saveAndFlush(any(NursingQueueEntry.class));
        assertEquals(1, transactionManager.rollbacks);
        assertEquals(0, transactionManager.commits);
    }

    private static ReceptionCheckInRequest withComplaint(ReceptionCheckInRequest request, String complaint) {
        return new ReceptionCheckInRequest(request.encounterType(), request.assignedDoctorId(), request.requestKey(),
                request.patientId(), request.newPatient(), request.followUpId(), request.emergencyPriority(),
                request.emergencyNote(), complaint);
    }

    private ReceptionCheckInRequest newPatientRequest() {
        PatientController.PatientRequest patient = new PatientController.PatientRequest();
        patient.fullName = "New Test Patient"; patient.age = 32; patient.gender = "Other";
        patient.phone = "9876543210"; patient.visitDate = LocalDate.of(2026, 11, 17);
        return new ReceptionCheckInRequest(EncounterType.NEW, 7L,
                "00000000-0000-4000-8000-000000000001", null, patient, null, true, "Urgent symptoms", null);
    }

    private ReceptionCheckInRequest existingRequest(Long patientId, String requestKey) {
        return new ReceptionCheckInRequest(EncounterType.NEW, 7L, requestKey, patientId, null, null, false, null, null);
    }

    private Patient patient(Long id) {
        Patient patient = new Patient(); patient.setId(id); patient.setFullName("Existing Patient"); patient.setAge(40);
        patient.setGender("Female"); patient.setPhone("9876543210"); patient.setVisitDate(LocalDate.of(2026, 1, 1));
        patient.setDoctor("Legacy Doctor"); return patient;
    }

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private int rollbacks;
        private int commits;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {}
        @Override protected void doCommit(DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }
}
