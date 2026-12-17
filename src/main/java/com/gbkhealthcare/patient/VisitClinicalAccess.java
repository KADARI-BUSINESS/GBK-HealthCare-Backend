package com.gbkhealthcare.patient;

import java.util.Objects;

/**
 * Clinical-content visibility after the caller has passed the existing patient/visit
 * authorization gate. A legacy patient owner may see attendance metadata, but not
 * another assigned doctor's unfinished consultation. This is not an access grant.
 */
final class VisitClinicalAccess {
    private VisitClinicalAccess() {}

    static boolean consultationVisible(PatientVisit visit, Long doctorId) {
        if (visit == null || doctorId == null) return false;
        return "SIGNED".equals(visit.getConsultationStatus())
                || visit.getAssignedDoctor() == null
                || Objects.equals(doctorId, visit.getAssignedDoctor().getId());
    }

    static void requireConsultationVisible(PatientVisit visit, Long doctorId) {
        if (!consultationVisible(visit, doctorId)) {
            throw new PatientNotFoundException("Visit not found.");
        }
    }
}
