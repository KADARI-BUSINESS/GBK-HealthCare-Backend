package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StaffOpdOverviewServiceTest {
    private StaffAccessService access;
    private PatientVisitRepository visits;
    private NursingQueueEntryRepository nursingQueue;
    private DoctorQueueEntryRepository doctorQueue;
    private StaffOpdOverviewService service;
    private StaffAccount actor;

    @BeforeEach
    void setUp() {
        access = mock(StaffAccessService.class);
        visits = mock(PatientVisitRepository.class);
        nursingQueue = mock(NursingQueueEntryRepository.class);
        doctorQueue = mock(DoctorQueueEntryRepository.class);
        service = new StaffOpdOverviewService(access, visits, nursingQueue, doctorQueue);
        actor = mock(StaffAccount.class);
        when(actor.getId()).thenReturn(12L);
        when(access.requireActiveStaff(any())).thenReturn(actor);
    }

    @Test
    void emptyClinicReturnsExactZeroSummaryWithoutClinicalFields() {
        when(access.currentRoles(12L)).thenReturn(EnumSet.allOf(StaffRole.class));
        when(nursingQueue.findStaffOpdActive(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(doctorQueue.findStaffOpdActive(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(visits.findStaffOpdPendingCheckout(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(visits.countByVisitDate(any(LocalDate.class))).thenReturn(0L);
        when(visits.countByVisitDateAndCheckoutStatus(any(LocalDate.class), eq("COMPLETE"))).thenReturn(0L);
        when(doctorQueue.countTodayWaiting(any(LocalDate.class))).thenReturn(0L);
        when(doctorQueue.countTodayWithDoctor(any(LocalDate.class))).thenReturn(0L);

        StaffOpdOverviewResponse result = service.overview(mock(org.springframework.security.oauth2.jwt.Jwt.class));

        assertEquals(0L, result.summary().todaysVisits());
        assertEquals(0L, result.summary().waitingForDoctor());
        assertEquals(0L, result.summary().withDoctor());
        assertEquals(0L, result.summary().completedCheckout());
        assertTrue(result.flow().intake().isEmpty());
        assertTrue(result.flow().waiting().isEmpty());
        assertTrue(result.flow().consultation().isEmpty());
        assertTrue(result.flow().checkout().isEmpty());
        assertEquals("Asia/Kolkata", result.snapshot().timezone());
    }

    @Test
    void partialRoleAccountCannotReadUnifiedProjection() {
        when(access.currentRoles(12L)).thenReturn(EnumSet.of(StaffRole.RECEPTION, StaffRole.NURSE));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.overview(mock(org.springframework.security.oauth2.jwt.Jwt.class)));

        assertEquals(403, error.getStatusCode().value());
        verifyNoInteractions(visits, nursingQueue, doctorQueue);
    }

    @Test
    void pendingCheckoutVisitAppearsOnceInCheckoutLane() {
        when(access.currentRoles(12L)).thenReturn(EnumSet.allOf(StaffRole.class));
        Patient patient = mock(Patient.class);
        when(patient.getId()).thenReturn(42L);
        when(patient.getFullName()).thenReturn("Synthetic Patient");
        PatientVisit visit = mock(PatientVisit.class);
        when(visit.getId()).thenReturn(23L);
        when(visit.getPatient()).thenReturn(patient);
        when(visit.getVisitDate()).thenReturn(LocalDate.of(2026, 12, 7));
        when(visit.getConsultationSignedAt()).thenReturn(LocalDateTime.of(2026, 12, 7, 10, 0));
        when(visit.getCheckoutStatus()).thenReturn("PENDING");

        when(visits.findStaffOpdPendingCheckout(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(visit)));
        when(nursingQueue.findStaffOpdActive(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(doctorQueue.findStaffOpdActive(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(visits.countByVisitDate(any(LocalDate.class))).thenReturn(1L);
        when(visits.countByVisitDateAndCheckoutStatus(any(LocalDate.class), eq("COMPLETE"))).thenReturn(0L);
        when(doctorQueue.countTodayWaiting(any(LocalDate.class))).thenReturn(0L);
        when(doctorQueue.countTodayWithDoctor(any(LocalDate.class))).thenReturn(0L);

        StaffOpdOverviewResponse result = service.overview(mock(org.springframework.security.oauth2.jwt.Jwt.class));

        assertEquals(1, result.flow().checkout().size());
        assertEquals(23L, result.flow().checkout().get(0).visitId());
        assertEquals("checkout", result.flow().checkout().get(0).stage());
        assertEquals("OPEN_BILLING", result.flow().checkout().get(0).action());
        assertEquals(1L, result.summary().todaysVisits());
    }
}
