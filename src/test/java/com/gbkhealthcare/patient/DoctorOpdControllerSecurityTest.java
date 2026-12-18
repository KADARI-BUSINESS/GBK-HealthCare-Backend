package com.gbkhealthcare.patient;

import com.gbkhealthcare.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DoctorOpdController.class)
@Import(SecurityConfig.class)
class DoctorOpdControllerSecurityTest {
    @Autowired private MockMvc mvc;
    @MockBean private DoctorOpdService opd;
    @MockBean private DoctorClinicalOrderService orders;
    @MockBean private DoctorConsultationWorkflowService workflow;
    @MockBean private JwtDecoder decoder;

    @Test void doctorScopeCanReachDoctorQueue() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        when(opd.queue(any())).thenReturn(java.util.List.of());
        mvc.perform(get("/api/doctor-opd/queue").header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isOk());
        verify(opd).queue(any());
    }

    @Test void doctorScopeCanReadQueueSummary() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        when(opd.queueSummary(any())).thenReturn(new DoctorOpdService.QueueSummary(java.time.LocalDate.of(2026, 12, 18), 4, 3));
        mvc.perform(get("/api/doctor-opd/queue/summary").header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signedToday").value(4))
                .andExpect(jsonPath("$.checkoutCompletedToday").value(3));
        verify(opd).queueSummary(any());
    }

    @Test void staffAndAdminTokensCannotReachDoctorQueue() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        when(decoder.decode("admin-token")).thenReturn(jwt("admin-token", "ADMIN"));
        mvc.perform(get("/api/doctor-opd/queue").header("Authorization", "Bearer staff-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/doctor-opd/queue").header("Authorization", "Bearer admin-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/doctor-opd/queue/7/consultation").header("Authorization", "Bearer staff-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/doctor-opd/queue/7/consultation").header("Authorization", "Bearer admin-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/doctor-opd/queue/summary").header("Authorization", "Bearer staff-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/doctor-opd/queue/summary").header("Authorization", "Bearer admin-token")).andExpect(status().isForbidden());
        verifyNoInteractions(opd);
    }

    @Test void doctorConsultationResponseIncludesOriginalComplaint() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        DoctorQueueEntry entry = mock(DoctorQueueEntry.class);
        PatientVisit visit = mock(PatientVisit.class);
        when(entry.getId()).thenReturn(7L);
        com.gbkhealthcare.auth.Doctor doctor = new com.gbkhealthcare.auth.Doctor();
        doctor.setId(41L);
        doctor.setFullName("Synthetic Doctor");
        doctor.setMedicalRegistrationNumber("DEMO-001");
        when(entry.getAssignedDoctor()).thenReturn(doctor);

        when(entry.getPatientVisit()).thenReturn(visit);
        when(visit.getId()).thenReturn(70L);
        when(visit.getPatientReportedComplaints()).thenReturn("Synthetic original complaint");
        DoctorConsultationResponse response = DoctorConsultationResponse.from(entry);
        when(opd.consultation(any(), eq(7L))).thenReturn(response);

        mvc.perform(get("/api/doctor-opd/queue/7/consultation").header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queueEntryId").value(7))
                .andExpect(jsonPath("$.patientVisitId").value(70))
                .andExpect(jsonPath("$.patientReportedComplaints").value("Synthetic original complaint"))
                .andExpect(jsonPath("$.doctorId").value(41))
                .andExpect(jsonPath("$.doctorFullName").value("Synthetic Doctor"))
                .andExpect(jsonPath("$.doctorMedicalRegistrationNumber").value("DEMO-001"));
        verify(opd).consultation(any(), eq(7L));
    }

    @Test void oldUnverifiedConsultationRequestsAreRejected() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        mvc.perform(put("/api/doctor-opd/queue/7/consultation").header("Authorization", "Bearer doctor-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"diagnosis\":\"Synthetic note\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/doctor-opd/queue/7/sign").header("Authorization", "Bearer doctor-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(workflow);
    }

    @Test void reviewIsNotAccessibleToStaff() throws Exception {
        when(decoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        mvc.perform(get("/api/doctor-opd/queue/7/completion-review").header("Authorization", "Bearer staff-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(workflow);
    }

    @Test void anonymousRequestIsRejected() throws Exception {
        mvc.perform(get("/api/doctor-opd/queue")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/doctor-opd/queue/summary")).andExpect(status().isUnauthorized());
        verifyNoInteractions(opd);
    }

    private static Jwt jwt(String value, String scope) {
        return Jwt.withTokenValue(value).header("alg", "HS256").subject("doctor@example.test").claim("scope", scope).build();
    }
}
