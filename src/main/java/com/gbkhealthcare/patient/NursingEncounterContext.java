package com.gbkhealthcare.patient;

public record NursingEncounterContext(Long patientVisitId, Long queueEntryId, String status,
        boolean ownedByCurrentNurse, String patientReportedComplaints, NursingHandoffResponse handoff) {}
