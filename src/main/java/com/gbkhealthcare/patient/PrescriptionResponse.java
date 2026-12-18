package com.gbkhealthcare.patient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

public record PrescriptionResponse(Long id, Long patientVisitId, Long doctorId, int revision,
        Prescription.State status, Long supersedesPrescriptionId, String notes, LocalDateTime createdAt,
        LocalDateTime signedAt, List<PrescriptionItemResponse> items, String discardToken,
        String doctorFullName, String doctorMedicalRegistrationNumber) {
    static PrescriptionResponse from(Prescription p) {
        return from(p, false);
    }

    static PrescriptionResponse from(Prescription p, boolean includeDiscardToken) {
        return new PrescriptionResponse(p.getId(), p.getPatientVisit().getId(), p.getDoctor().getId(),
                p.getRevision(), p.getStatus(), p.getSupersedes() == null ? null : p.getSupersedes().getId(),
                p.getNotes(), p.getCreatedAt(), p.getSignedAt(),
                p.getItems().stream().map(PrescriptionItemResponse::from).toList(),
                includeDiscardToken && p.getStatus() == Prescription.State.DRAFT ? draftToken(p) : null,
                p.getDoctor().getFullName(), p.getDoctor().getMedicalRegistrationNumber());
    }

    // A content fingerprint, not a credential. A stale or changed draft cannot be silently discarded.
    // Length-prefixed values avoid delimiter ambiguity; decimal form is stable across DB round trips.
    static String draftToken(Prescription p) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            field(digest, p.getId());
            field(digest, p.getRevision());
            field(digest, p.getSupersedes() == null ? null : p.getSupersedes().getId());
            field(digest, p.getNotes());
            field(digest, p.getItems().size());
            for (PrescriptionItem i : p.getItems()) {
                field(digest, i.getItemOrder());
                field(digest, i.getMedicineName());
                field(digest, i.getDosage());
                field(digest, i.getRoute());
                field(digest, i.getFrequency());
                field(digest, i.getDuration());
                field(digest, i.getQuantity() == null ? null : i.getQuantity().stripTrailingZeros().toPlainString());
                field(digest, i.getInstructions());
                field(digest, i.getStartDate());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Draft verification unavailable.", impossible);
        }
    }

    private static void field(MessageDigest digest, Object value) {
        byte[] bytes = value == null ? null : value.toString().getBytes(StandardCharsets.UTF_8);
        int n = bytes == null ? -1 : bytes.length;
        digest.update((byte) (n >>> 24));
        digest.update((byte) (n >>> 16));
        digest.update((byte) (n >>> 8));
        digest.update((byte) n);
        if (bytes != null) digest.update(bytes);
    }
}
