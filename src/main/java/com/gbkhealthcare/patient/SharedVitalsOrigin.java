package com.gbkhealthcare.patient;

import java.time.LocalDateTime;

/** Original signed snapshot metadata; handoff time is not a new measurement time. */
public record SharedVitalsOrigin(Long recordId, Long visitId, Long nurseStaffId, LocalDateTime signedAt) {
    static SharedVitalsOrigin from(NursingIntakeRecord source) {
        return new SharedVitalsOrigin(source.getId(), source.getQueueEntry().getVisit().getId(),
                source.getNurseStaffId(), source.getSignedAt());
    }
}
