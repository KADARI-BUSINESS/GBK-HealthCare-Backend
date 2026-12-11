package com.gbkhealthcare.patient;

public record ReceptionCheckInReceipt(String patientName, Long visitId, Integer visitNumber,
        String assignedDoctorName, String nursingQueueStatus) {}
