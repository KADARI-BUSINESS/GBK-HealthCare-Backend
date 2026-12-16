package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import com.gbkhealthcare.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ReceptionController.class)
@Import(SecurityConfig.class)
class ReceptionControllerSecurityTest {
    @Autowired private MockMvc mvc;
    @MockBean private StaffAccessService access;
    @MockBean private ReceptionService reception;
    @MockBean private JwtDecoder decoder;

    @Test void checkInRejectsAComplaintOver1000CharactersBeforeCallingTheService() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        mvc.perform(post("/api/reception/check-ins").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content(checkInBody("x".repeat(1001))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(reception);
    }

    @Test void checkInAcceptsAComplaintAtTheLimitAndExcludesItFromTheResponse() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        StaffAccount actor = mock(StaffAccount.class);
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(actor);
        var confirmation = new ReceptionCheckInResponse(7L, "Synthetic Patient", 52L, 1, EncounterType.NEW,
                5L, "Synthetic Doctor", java.time.LocalDate.of(2026, 12, 5), false, null, "WAITING");
        when(reception.checkIn(any(), eq(actor))).thenReturn(confirmation);
        String complaint = "x".repeat(1000);

        mvc.perform(post("/api/reception/check-ins").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content(checkInBody(complaint)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.visitId").value(52))
                .andExpect(jsonPath("$.patientReportedComplaints").doesNotExist());
        verify(reception).checkIn(argThat(request -> complaint.equals(request.patientReportedComplaints())), eq(actor));
    }

    @Test void checkInWithComplaintStillRequiresReceptionPermission() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(post("/api/reception/check-ins").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content(checkInBody("Synthetic complaint")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    @Test void previewRequiresReceptionPermission() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/reception/patients/12/check-in-preview").param("doctorId", "7")
                        .header("Authorization", "Bearer staff-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    @Test void previewIsNoStoreAndReturnsOnlyOperationalFields() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(mock(StaffAccount.class));
        when(reception.checkInPreview(12L, 7L)).thenReturn(new ReceptionCheckInPreview(12L, 7L, true,
                java.time.LocalDate.of(2026, 12, 16), java.util.List.of(
                        new ReceptionCheckInPreview.UnfinishedVisit(52L, 2, java.time.LocalDate.of(2026, 12, 16),
                                ReceptionCheckInPreview.Stage.CHECKOUT))));
        mvc.perform(get("/api/reception/patients/12/check-in-preview").param("doctorId", "7")
                        .header("Authorization", "Bearer staff-token"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.doctorAvailable").value(true))
                .andExpect(jsonPath("$.unfinishedVisits[0].visitId").value(52))
                .andExpect(jsonPath("$.unfinishedVisits[0].stage").value("CHECKOUT"))
                .andExpect(jsonPath("$.patientName").doesNotExist())
                .andExpect(jsonPath("$.unfinishedVisits[0].diagnosis").doesNotExist());
    }

    @Test void unfinishedVisitHasAnActionableSafeResponse() throws Exception {
        assertCheckInRejection(ReceptionCheckInRejection.unfinishedVisit(), "UNFINISHED_VISIT");
    }

    @Test void unavailableDoctorHasAnActionableSafeResponse() throws Exception {
        assertCheckInRejection(ReceptionCheckInRejection.doctorUnavailable(), "DOCTOR_UNAVAILABLE");
    }

    private void assertCheckInRejection(ReceptionCheckInRejection rejection, String code) throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        StaffAccount actor = mock(StaffAccount.class);
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(actor);
        when(reception.checkIn(any(), eq(actor))).thenThrow(rejection);
        mvc.perform(post("/api/reception/check-ins").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content(checkInBody("Synthetic complaint")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(rejection.getReason()))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(jsonPath("$.patientId").doesNotExist())
                .andExpect(jsonPath("$.patientReportedComplaints").doesNotExist());
    }

    private static String checkInBody(String complaint) {
        return """
                {"encounterType":"NEW","assignedDoctorId":5,"requestKey":"00000000-0000-4000-8000-000000000001",
                 "patientId":7,"patientReportedComplaints":"%s"}
                """.formatted(complaint);
    }

    @Test void receiptRequiresReceptionAndReturnsANoStoreConfirmation() throws Exception {
        var key = java.util.UUID.randomUUID();
        String payload = "{\"requestKey\":\"" + key + "\"}";
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        StaffAccount actor = mock(StaffAccount.class);
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(actor);
        when(reception.checkInReceipt(key, actor))
                .thenReturn(new ReceptionCheckInReceipt("Synthetic Patient", 52L, 2, "Synthetic Doctor", "CLAIMED"));

        mvc.perform(post("/api/reception/check-ins/receipt").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content(payload))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.visitId").value(52))
                .andExpect(jsonPath("$.nursingQueueStatus").value("CLAIMED"))
                .andExpect(jsonPath("$.patientId").doesNotExist())
                .andExpect(jsonPath("$.chiefComplaints").doesNotExist());
    }

    @Test void receiptRejectsStaffWithoutReceptionPermission() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(post("/api/reception/check-ins/receipt").header("Authorization", "Bearer staff-token")
                        .contentType("application/json").content("{\"requestKey\":\"00000000-0000-4000-8000-000000000001\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    @Test void receptionStaffRoleCanSearchPatients() throws Exception {
        when(decoder.decode("reception-token")).thenReturn(jwt("reception-token", "STAFF"));
        StaffAccount actor = mock(StaffAccount.class); when(actor.getId()).thenReturn(44L);
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(actor);
        when(reception.searchPatients("Ravi")).thenReturn(java.util.List.of());
        mvc.perform(get("/api/reception/patients?query=Ravi").header("Authorization", "Bearer reception-token"))
                .andExpect(status().isOk());
        verify(reception).searchPatients("Ravi");
    }

    @Test void staffWithoutReceptionRoleIsForbidden() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/reception/patients?query=Ravi").header("Authorization", "Bearer staff-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    @Test void doctorTokenCannotAccessReceptionEndpoint() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        mvc.perform(get("/api/reception/patients?query=Ravi").header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(access, reception);
    }

    @Test void anonymousRequestIsUnauthorized() throws Exception {
        mvc.perform(get("/api/reception/patients?query=Ravi")).andExpect(status().isUnauthorized());
        verifyNoInteractions(access, reception);
    }

    @Test void receptionFollowUpLifecycleRequiresActiveReceptionRole() throws Exception {
        when(decoder.decode("reception-token")).thenReturn(jwt("reception-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(mock(StaffAccount.class));
        when(reception.followUpsForReception("SCHEDULED")).thenReturn(java.util.List.of());
        mvc.perform(get("/api/reception/follow-ups?status=SCHEDULED").header("Authorization", "Bearer reception-token"))
                .andExpect(status().isOk());
        verify(reception).followUpsForReception("SCHEDULED");
    }

    @Test void staffWithoutReceptionRoleCannotReadFollowUpLifecycle() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/reception/follow-ups").header("Authorization", "Bearer staff-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    @Test void authorizedDirectoryUsesDefaultsAndSerializesOnlyDirectoryFields() throws Exception {
        when(decoder.decode("reception-token")).thenReturn(jwt("reception-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION))).thenReturn(mock(StaffAccount.class));
        var row = new ReceptionPatientDirectoryPage.PatientRow(7L, "Test Patient", 22, "Other",
                "9876543210", java.time.LocalDate.of(2026, 12, 5));
        when(reception.patientDirectory("", 0, 20, "registeredVisitDate", "desc"))
                .thenReturn(new ReceptionPatientDirectoryPage(java.util.List.of(row), 41, 3, 0, 41));
        mvc.perform(get("/api/reception/patients/directory").header("Authorization", "Bearer reception-token"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.records[0].patientId").value(7))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.records[0].registeredVisitDate").value("2026-12-05"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.records[0].email").doesNotExist())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.records[0].chiefComplaints").doesNotExist())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalRegistered").value(41));
    }

    @Test void directoryIsProtectedByStaffScopeAndReceptionRole() throws Exception {
        mvc.perform(get("/api/reception/patients/directory")).andExpect(status().isUnauthorized());
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        mvc.perform(get("/api/reception/patients/directory").header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isForbidden());
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(access.requireRole(any(), eq(StaffRole.RECEPTION)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/reception/patients/directory").header("Authorization", "Bearer staff-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reception);
    }

    private static Jwt jwt(String value, String scope) {
        return Jwt.withTokenValue(value).header("alg", "HS256").subject("staff@example.test")
                .claim("scope", scope).build();
    }
}
