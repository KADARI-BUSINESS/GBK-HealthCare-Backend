package com.gbkhealthcare.patient;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record ReceptionCheckInRequest(
        @NotNull EncounterType encounterType,
        @NotNull @Positive Long assignedDoctorId,
        @NotBlank @Pattern(regexp = "[0-9a-fA-F-]{36}", message = "A UUID request key is required.") String requestKey,
        @Positive Long patientId,
        @Valid PatientController.PatientRequest newPatient,
        @Positive Long followUpId,
        boolean emergencyPriority,
        @Size(max = 1500) String emergencyNote,
        String patientReportedComplaints,
        @Positive Long attendanceRootVisitId) {

    // Retain source compatibility for existing callers and tests.
    public ReceptionCheckInRequest(EncounterType encounterType, Long assignedDoctorId, String requestKey,
            Long patientId, PatientController.PatientRequest newPatient, Long followUpId,
            boolean emergencyPriority, String emergencyNote, String patientReportedComplaints) {
        this(encounterType, assignedDoctorId, requestKey, patientId, newPatient, followUpId,
                emergencyPriority, emergencyNote, patientReportedComplaints, null);
    }

    @AssertTrue(message = "Only an existing patient starting an additional new consultation can join an attendance.")
    public boolean isAttendanceSelectionValid() {
        return attendanceRootVisitId == null || (patientId != null && newPatient == null
                && encounterType == EncounterType.NEW && followUpId == null);
    }

    // Match the edge whitespace removed by String.trim() in the Reception browser client.
    private static final java.util.regex.Pattern COMPLAINT_EDGE_WHITESPACE =
            java.util.regex.Pattern.compile("\\A[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+|[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+\\z");

    // Validate through a boolean so rejected-value diagnostics do not include the complaint text.
    @AssertTrue(message = "Patient-reported complaints must be at most 1,000 characters.")
    public boolean isPatientReportedComplaintLengthValid() {
        return patientReportedComplaints == null || patientReportedComplaints.length() <= 1000;
    }

    String normalizedPatientReportedComplaints() {
        if (patientReportedComplaints == null) return null;
        String trimmed = COMPLAINT_EDGE_WHITESPACE.matcher(patientReportedComplaints).replaceAll("");
        return trimmed.isEmpty() ? null : trimmed;
    }

    @AssertTrue(message = "Provide exactly one of patientId or newPatient.")
    public boolean isPatientSourceValid() {
        return (patientId != null) != (newPatient != null);
    }

    @AssertTrue(message = "New patients must start a New Visit; only Follow-up Visits can link a scheduled follow-up.")
    public boolean isVisitTypeValid() {
        if (newPatient != null) return encounterType == EncounterType.NEW && followUpId == null;
        return encounterType == EncounterType.FOLLOW_UP || followUpId == null;
    }

    @AssertTrue(message = "An emergency note can only be supplied for emergency-priority visits.")
    public boolean isEmergencyNoteValid() {
        return emergencyPriority || emergencyNote == null || emergencyNote.isBlank();
    }
}
