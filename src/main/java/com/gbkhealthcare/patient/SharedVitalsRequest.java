package com.gbkhealthcare.patient;

import jakarta.validation.constraints.*;

public record SharedVitalsRequest(@NotNull @Positive Long sourceRecordId, @AssertTrue boolean confirmed,
        @Size(max = 10000) String allergies, @Size(max = 10000) String medicationReconciliation,
        @Size(max = 10000) String nursingNotes) {}
