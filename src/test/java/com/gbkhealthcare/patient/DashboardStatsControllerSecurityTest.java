package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import com.gbkhealthcare.config.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@WebMvcTest(DashboardStatsController.class)
@Import(SecurityConfig.class)
class DashboardStatsControllerSecurityTest {
    private static final String TOKEN = "doctor-token";
    private static final String EMAIL = "doctor@example.test";

    @Autowired private MockMvc mockMvc;
    @MockBean private DashboardStatsService dashboardStatsService;
    @MockBean private DoctorRepository doctorRepository;
    @MockBean private JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(
                org.springframework.security.oauth2.jwt.Jwt.withTokenValue(TOKEN)
                        .header("alg", "HS256")
                        .subject(EMAIL)
                        .claim("scope", "DOCTOR")
                        .build());
    }

    @Test
    void rejectsRequestsWithoutDoctorJwt() throws Exception {
        mockMvc.perform(get("/api/dashboard/stats"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void allowsEnabledApprovedDoctor() throws Exception {
        Doctor doctor = doctor(true, Doctor.ApprovalStatus.APPROVED);
        when(doctorRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(doctor));
        when(dashboardStatsService.getStats(doctor.getId()))
                .thenReturn(new DashboardStatsResponse(1, 2, 3, 4, 5, 6));

        mockMvc.perform(get("/api/dashboard/stats")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());

        verify(dashboardStatsService).getStats(doctor.getId());
    }

    @ParameterizedTest
    @EnumSource(value = Doctor.ApprovalStatus.class, names = {"PENDING", "REJECTED"})
    void deniesDoctorsWhoAreNotApproved(Doctor.ApprovalStatus approvalStatus) throws Exception {
        Doctor doctor = doctor(true, approvalStatus);
        when(doctorRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(doctor));

        mockMvc.perform(get("/api/dashboard/stats")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());

        verifyNoInteractions(dashboardStatsService);
    }

    @Test
    void deniesDisabledDoctorEvenWhenApproved() throws Exception {
        Doctor doctor = doctor(false, Doctor.ApprovalStatus.APPROVED);
        when(doctorRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(doctor));

        mockMvc.perform(get("/api/dashboard/stats")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());

        verifyNoInteractions(dashboardStatsService);
    }

    private static Doctor doctor(boolean enabled, Doctor.ApprovalStatus approvalStatus) {
        Doctor doctor = new Doctor();
        doctor.setId(17L);
        doctor.setEmail(EMAIL);
        doctor.setEnabled(enabled);
        doctor.setApprovalStatus(approvalStatus);
        return doctor;
    }
}
