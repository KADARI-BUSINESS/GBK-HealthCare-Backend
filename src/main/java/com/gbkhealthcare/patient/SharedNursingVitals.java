package com.gbkhealthcare.patient;

import java.math.BigDecimal;

/** Measurements, provenance and prior allergy/medication statements for review; no other visit notes. */
public record SharedNursingVitals(SharedVitalsOrigin origin, Integer bpSystolic, Integer bpDiastolic,
        Integer pulseRate, BigDecimal temperatureC, Integer respiratoryRate, Integer oxygenSaturation,
        BigDecimal heightCm, BigDecimal weightKg, BigDecimal bmi,
        String allergies, String medicationReconciliation) {
    static SharedNursingVitals from(NursingIntakeRecord r) {
        return new SharedNursingVitals(SharedVitalsOrigin.from(r), r.getBpSystolic(), r.getBpDiastolic(),
                r.getPulseRate(), r.getTemperatureC(), r.getRespiratoryRate(), r.getOxygenSaturation(),
                r.getHeightCm(), r.getWeightKg(), r.getBmi(), r.getAllergies(), r.getMedicationReconciliation());
    }
}
