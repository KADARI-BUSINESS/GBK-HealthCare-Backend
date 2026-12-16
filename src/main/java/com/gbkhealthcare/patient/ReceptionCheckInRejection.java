package com.gbkhealthcare.patient;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Only allow-listed check-in business rejections are serialized to Reception. */
final class ReceptionCheckInRejection extends ResponseStatusException {
    private final String code;

    private ReceptionCheckInRejection(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, message);
        this.code = code;
    }

    static ReceptionCheckInRejection doctorUnavailable() {
        return new ReceptionCheckInRejection("DOCTOR_UNAVAILABLE",
                "The selected Doctor is not available for check-in. Refresh the Doctor list and select an approved, enabled Doctor.");
    }

    static ReceptionCheckInRejection unfinishedVisit() {
        return new ReceptionCheckInRejection("UNFINISHED_VISIT",
                "This patient already has an unfinished visit with this Doctor. Open the existing encounter in the OPD Queue or complete its checkout in Billing & Checkout before creating another visit.");
    }

    String code() {
        return code;
    }
}
