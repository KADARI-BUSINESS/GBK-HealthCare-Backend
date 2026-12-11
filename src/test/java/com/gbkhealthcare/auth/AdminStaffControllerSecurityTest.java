package com.gbkhealthcare.auth;

import com.gbkhealthcare.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Set;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({AdminStaffController.class, StaffProfileController.class})
@Import(SecurityConfig.class)
class AdminStaffControllerSecurityTest {
    @Autowired private MockMvc mockMvc;
    @MockBean private AdminStaffManagementService adminStaff;
    @MockBean private StaffAuthService staffAuth;
    @MockBean private StaffAccessService staffAccess;
    @MockBean private JwtDecoder jwtDecoder;

    @Test void staffAndDoctorTokensCannotAccessAdminStaffManagement() throws Exception {
        when(jwtDecoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        when(jwtDecoder.decode("staff-token")).thenReturn(jwt("staff-token", "STAFF"));
        mockMvc.perform(get("/api/admin/staff").header("Authorization", "Bearer doctor-token")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/staff").header("Authorization", "Bearer staff-token")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/staff").header("Authorization", "Bearer doctor-token")
                .contentType("application/json").content("{\"fullName\":\"Test\",\"email\":\"staff@example.test\",\"mobileNumber\":\"9876543210\",\"temporaryPassword\":\"unique-temporary-secret\",\"roles\":[\"RECEPTION\"]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/staff").header("Authorization", "Bearer staff-token")
                .contentType("application/json").content("{\"fullName\":\"Test\",\"email\":\"staff@example.test\",\"mobileNumber\":\"9876543210\",\"temporaryPassword\":\"unique-temporary-secret\",\"roles\":[\"RECEPTION\"]}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(adminStaff);
    }
    @Test void doctorAndAdminTokensCannotAccessStaffProfile() throws Exception {
        when(jwtDecoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        when(jwtDecoder.decode("admin-token")).thenReturn(jwt("admin-token", "ADMIN"));
        mockMvc.perform(get("/api/staff/me").header("Authorization", "Bearer doctor-token")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/staff/me").header("Authorization", "Bearer admin-token")).andExpect(status().isForbidden());
        verifyNoInteractions(staffAccess, staffAuth);
    }
    @Test void adminResponseContainsStaffProfileOnlyAndNoCredentials() throws Exception {
        when(jwtDecoder.decode("admin-token")).thenReturn(jwt("admin-token", "ADMIN"));
        when(adminStaff.list()).thenReturn(java.util.List.of(new StaffAccountResponse(7L, "Staff One", "staff@example.test", null, Set.of(StaffRole.NURSE, StaffRole.RECEPTION), true, java.time.Instant.parse("2026-11-17T00:00:00Z"))));
        mockMvc.perform(get("/api/admin/staff").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].roles.length()").value(2))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist()).andExpect(jsonPath("$[0].accessToken").doesNotExist())
                .andExpect(jsonPath("$[0].refreshToken").doesNotExist());
    }
    @Test void adminCanUseStaffDetailEditStatusAndPasswordResetRoutes() throws Exception {
        when(jwtDecoder.decode("admin-token")).thenReturn(jwt("admin-token", "ADMIN"));
        StaffAccountResponse response = new StaffAccountResponse(7L, "Staff One", "staff@example.test", "9876543210",
                Set.of(StaffRole.RECEPTION), true, java.time.Instant.parse("2026-11-17T00:00:00Z"));
        when(adminStaff.get(7L)).thenReturn(response);
        when(adminStaff.update(eq(7L), any(StaffUpdateRequest.class), eq(88L), eq("user@example.test"))).thenReturn(response);
        when(adminStaff.setEnabled(eq(7L), any(StaffStatusRequest.class), eq(88L), eq("user@example.test"))).thenReturn(response);
        when(adminStaff.resetPassword(eq(7L), any(StaffPasswordResetRequest.class), eq(88L), eq("user@example.test"))).thenReturn(response);
        String adminHeader = "Bearer admin-token";

        mockMvc.perform(get("/api/admin/staff/7").header("Authorization", adminHeader)).andExpect(status().isOk());
        mockMvc.perform(put("/api/admin/staff/7").header("Authorization", adminHeader).contentType("application/json")
                .content("{\"fullName\":\"Staff One\",\"email\":\"staff@example.test\",\"mobileNumber\":\"9876543210\",\"roles\":[\"RECEPTION\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/admin/staff/7/status").header("Authorization", adminHeader).contentType("application/json")
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/staff/7/reset-password").header("Authorization", adminHeader).contentType("application/json")
                .content("{\"newPassword\":\"another-unique-secret\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        verify(adminStaff).get(7L);
        verify(adminStaff).update(eq(7L), any(StaffUpdateRequest.class), eq(88L), eq("user@example.test"));
        verify(adminStaff).setEnabled(eq(7L), any(StaffStatusRequest.class), eq(88L), eq("user@example.test"));
        verify(adminStaff).resetPassword(eq(7L), any(StaffPasswordResetRequest.class), eq(88L), eq("user@example.test"));
    }
    private static Jwt jwt(String value, String scope) {
        Jwt.Builder builder = Jwt.withTokenValue(value).header("alg", "HS256").subject("user@example.test").claim("scope", scope);
        if ("ADMIN".equals(scope)) builder.claim("adminId", 88L);
        if ("STAFF".equals(scope)) builder.claim("staffId", 7L);
        return builder.build();
    }
}
