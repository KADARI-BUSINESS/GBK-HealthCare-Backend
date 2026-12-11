package com.gbkhealthcare.patient;

import java.time.LocalDate;
import java.util.List;

public record ReceptionPatientDirectoryPage(List<PatientRow> records, long totalElements,
        int totalPages, int page, long totalRegistered) {
    public record PatientRow(Long patientId, String fullName, Integer age, String gender,
            String mobileNumber, LocalDate registeredVisitDate) {}
}
