package com.gbkhealthcare.medicine;

import java.time.LocalDate;

/** Catalogue metadata only; not prescription instructions or regulatory approval. */
public record MedicineCatalogueEntry(
        String medicineCode,
        String medicineName,
        String productName,
        String manufacturer,
        String genericCode,
        String genericName,
        String substanceNames,
        String dosageForm,
        String administrationRoutes,
        String sourceLicenceStatus,
        LocalDate sourceVersion
) {}
