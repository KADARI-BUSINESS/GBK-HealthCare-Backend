package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffAccountRepository;
import com.gbkhealthcare.auth.StaffRole;
import com.gbkhealthcare.auth.StaffRoleAssignment;
import com.gbkhealthcare.auth.StaffRoleAssignmentRepository;
import com.gbkhealthcare.config.SecurityConfig;
import java.util.List;
import java.util.Optional;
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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NursingController.class)
@Import({SecurityConfig.class, StaffAccessService.class})
class NursingControllerSecurityTest {
    private static final String INTAKE_CONTEXT = "/api/nursing/visits/31/intake-context";
    private static final String STAFF_SUBJECT = "staff@example.test";
    private static final String STAFF_TOKEN = "staff-test-token";

    @Autowired private MockMvc mvc;
    @MockBean private StaffAccountRepository accounts;
    @MockBean private StaffRoleAssignmentRepository roles;
    @MockBean private NursingService nursing;
    @MockBean private JwtDecoder decoder;

    @BeforeEach void authenticateStaffToken() {
        Jwt jwt = Jwt.withTokenValue(STAFF_TOKEN).header("alg", "HS256")
                .subject(STAFF_SUBJECT).claim("scope", "STAFF").build();
        when(decoder.decode(STAFF_TOKEN)).thenReturn(jwt);
    }

    @Test void activeNurseCanReadTheTargetedContextWithoutCaching() throws Exception {
        StaffAccount nurse = enabledStaff();
        var assignment = new StaffRoleAssignment(nurse, StaffRole.NURSE, 1L);
        when(roles.findAllByStaff_IdAndActiveTrueOrderByRoleAsc(12L)).thenReturn(List.of(assignment));
        when(roles.findByStaff_IdAndRole(12L, StaffRole.NURSE)).thenReturn(Optional.of(assignment));
        when(nursing.encounterContext(31L, nurse))
                .thenReturn(new NursingEncounterContext(31L, 9L, "CLAIMED", true, "Synthetic complaint", null));

        mvc.perform(get(INTAKE_CONTEXT).header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.patientVisitId").value(31))
                .andExpect(jsonPath("$.queueEntryId").value(9))
                .andExpect(jsonPath("$.status").value("CLAIMED"))
                .andExpect(jsonPath("$.ownedByCurrentNurse").value(true))
                .andExpect(jsonPath("$.patientReportedComplaints").value("Synthetic complaint"));
        verify(nursing).encounterContext(31L, nurse);
    }

    @Test void receptionOnlyStaffCannotReachNursingService() throws Exception {
        StaffAccount receptionist = enabledStaff();
        var assignment = new StaffRoleAssignment(receptionist, StaffRole.RECEPTION, 1L);
        when(roles.findAllByStaff_IdAndActiveTrueOrderByRoleAsc(12L)).thenReturn(List.of(assignment));
        when(roles.findByStaff_IdAndRole(12L, StaffRole.NURSE)).thenReturn(Optional.empty());

        mvc.perform(get(INTAKE_CONTEXT).header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN))
                .andExpect(status().isForbidden());
        verifyNoInteractions(nursing);
    }

    @Test void disabledStaffCannotReachNursingService() throws Exception {
        StaffAccount disabled = mock(StaffAccount.class);
        when(disabled.isEnabled()).thenReturn(false);
        when(accounts.findByEmailIgnoreCase(STAFF_SUBJECT)).thenReturn(Optional.of(disabled));

        mvc.perform(get(INTAKE_CONTEXT).header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(nursing);
    }

    @Test void receptionRoleCannotReadOrPostSharedVitals() throws Exception {
        StaffAccount receptionist = enabledStaff();
        var assignment = new StaffRoleAssignment(receptionist, StaffRole.RECEPTION, 1L);
        when(roles.findAllByStaff_IdAndActiveTrueOrderByRoleAsc(12L)).thenReturn(List.of(assignment));
        when(roles.findByStaff_IdAndRole(12L, StaffRole.NURSE)).thenReturn(Optional.empty());
        mvc.perform(get("/api/nursing/queue/9/shared-vitals")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN))
                .andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/nursing/queue/9/shared-vitals/handoff")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"sourceRecordId\":91,\"confirmed\":true}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(nursing);
    }

    @Test void nurseWithNoEligibleSharedVitalsReceivesNoContentAndNoStore() throws Exception {
        StaffAccount nurse = enabledStaff();
        var assignment = new StaffRoleAssignment(nurse, StaffRole.NURSE, 1L);
        when(roles.findAllByStaff_IdAndActiveTrueOrderByRoleAsc(12L)).thenReturn(List.of(assignment));
        when(roles.findByStaff_IdAndRole(12L, StaffRole.NURSE)).thenReturn(Optional.of(assignment));
        mvc.perform(get("/api/nursing/queue/9/shared-vitals")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verify(nursing).sharedVitals(9L, nurse);
    }

    private StaffAccount enabledStaff() {
        StaffAccount staff = mock(StaffAccount.class);
        when(staff.getId()).thenReturn(12L);
        when(staff.isEnabled()).thenReturn(true);
        when(accounts.findByEmailIgnoreCase(STAFF_SUBJECT)).thenReturn(Optional.of(staff));
        return staff;
    }
}
