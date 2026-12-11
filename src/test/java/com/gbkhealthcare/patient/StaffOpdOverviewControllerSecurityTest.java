package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccountRepository;
import com.gbkhealthcare.auth.StaffRoleAssignmentRepository;
import com.gbkhealthcare.config.SecurityConfig;
import com.gbkhealthcare.auth.StaffAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(StaffOpdOverviewController.class)
@Import({SecurityConfig.class, StaffAccessService.class})
class StaffOpdOverviewControllerSecurityTest {
    @Autowired private MockMvc mvc;
    @MockBean private StaffAccountRepository accounts;
    @MockBean private StaffRoleAssignmentRepository roles;
    @MockBean private StaffOpdOverviewService service;
    @MockBean private JwtDecoder decoder;

    @BeforeEach
    void authenticate() {
        Jwt jwt = Jwt.withTokenValue("st06-token").header("alg", "HS256")
                .subject("staff@example.test").claim("scope", "STAFF").build();
        when(decoder.decode("st06-token")).thenReturn(jwt);
    }

    @Test
    void overviewEndpointRequiresStaffScopeAndIsNoStore() throws Exception {
        mvc.perform(get("/api/staff/opd/overview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer st06-token"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }
}
