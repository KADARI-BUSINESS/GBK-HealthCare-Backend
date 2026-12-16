package com.gbkhealthcare.medicine;

import com.gbkhealthcare.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = MedicineCatalogueController.class, properties = "gbk.medicine.catalogue.enabled=true")
@Import(SecurityConfig.class)
class MedicineCatalogueControllerSecurityTest {
    @Autowired private MockMvc mvc;
    @MockBean private MedicineCatalogueService service;
    @MockBean private JwtDecoder decoder;

    @Test void doctorScopeCanSearchAndIdsAreStrings() throws Exception {
        when(decoder.decode("doctor-token")).thenReturn(jwt("doctor-token", "DOCTOR"));
        var row = new MedicineCatalogueEntry("123456789012345678", "Synthetic medicine", "Test",
                "Supplier", "11", "Generic", "Substance", "Tablet", "Oral route",
                "UNKNOWN", LocalDate.of(2026, 12, 15));
        when(service.search(any(), eq("Do"), eq(20))).thenReturn(List.of(row));
        mvc.perform(get("/api/medicines/search").param("q", "Do")
                        .header("Authorization", "Bearer doctor-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].medicineCode").isString())
                .andExpect(jsonPath("$[0].medicineCode").value("123456789012345678"))
                .andExpect(jsonPath("$[0].sourceLicenceStatus").value("UNKNOWN"));
    }

    @Test void anonymousStaffAndAdminCannotSearchOrReadDetails() throws Exception {
        mvc.perform(get("/api/medicines/search").param("q","Dolo")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/medicines/123")).andExpect(status().isUnauthorized());
        for (String scope : List.of("STAFF", "ADMIN")) {
            String token = scope.toLowerCase() + "-token";
            when(decoder.decode(token)).thenReturn(jwt(token, scope));
            mvc.perform(get("/api/medicines/search").param("q","Dolo").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/medicines/123").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    private static Jwt jwt(String token, String scope) {
        return Jwt.withTokenValue(token).header("alg", "HS256").subject("doctor@example.test")
                .claim("scope", scope).claim("doctorId", 7L).build();
    }
}
