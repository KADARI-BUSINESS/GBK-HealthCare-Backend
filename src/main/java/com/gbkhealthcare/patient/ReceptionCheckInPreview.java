package com.gbkhealthcare.patient;

import java.time.LocalDate;
import java.util.List;

/** Operational data only. Not a clinical-history response or an authorization to check in. */
public record ReceptionCheckInPreview(Long patientId, Long doctorId, boolean doctorAvailable,
        LocalDate latestVisitDate, List<UnfinishedVisit> unfinishedVisits,
        List<AttendanceOption> openAttendances) {

    public ReceptionCheckInPreview(Long patientId, Long doctorId, boolean doctorAvailable,
            LocalDate latestVisitDate, List<UnfinishedVisit> unfinishedVisits) {
        this(patientId, doctorId, doctorAvailable, latestVisitDate, unfinishedVisits, List.of());
    }

    // Reception receives operational data, never nursing measurements or notes.
    public record AttendanceOption(Long attendanceRootVisitId, Long activeVisitId,
            Integer visitNumber, String doctorName) {}

    public record UnfinishedVisit(Long visitId, Integer visitNumber, LocalDate visitDate, Stage stage) {
        static UnfinishedVisit from(NursingQueueEntry queue) {
            PatientVisit visit = queue.getVisit();
            String encounter = visit.getEncounterStatus();
            Stage stage;
            if ("SIGNED".equals(visit.getConsultationStatus()) && "PENDING".equals(visit.getCheckoutStatus())) {
                stage = Stage.CHECKOUT;
            } else if ("DOCTOR_WAITING".equals(encounter)) {
                stage = Stage.DOCTOR_WAITING;
            } else if ("DOCTOR_CLAIMED".equals(encounter) || "IN_CONSULTATION".equals(encounter) || "ON_HOLD".equals(encounter)) {
                stage = Stage.CONSULTATION;
            } else if ("SIGNED".equals(visit.getConsultationStatus()) || "CONSULTATION_SIGNED".equals(encounter)) {
                stage = Stage.REVIEW_REQUIRED;
            } else if ("WAITING".equals(queue.getStatus())) {
                stage = Stage.NURSING_WAITING;
            } else if ("CLAIMED".equals(queue.getStatus())) {
                stage = Stage.NURSING_CLAIMED;
            } else {
                stage = Stage.REVIEW_REQUIRED;
            }
            return new UnfinishedVisit(visit.getId(), visit.getVisitNumber(), visit.getVisitDate(), stage);
        }
    }

    public enum Stage {
        NURSING_WAITING, NURSING_CLAIMED, DOCTOR_WAITING, CONSULTATION, CHECKOUT, REVIEW_REQUIRED
    }
}
