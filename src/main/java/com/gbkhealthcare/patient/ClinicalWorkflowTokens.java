package com.gbkhealthcare.patient;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Content comparison token, not authentication or a digital signature. */
final class ClinicalWorkflowTokens {
    private ClinicalWorkflowTokens() {}

    static String notes(DoctorQueueEntry entry) {
        PatientVisit v = entry.getPatientVisit();
        MessageDigest digest = sha256();
        // A token for one encounter and its persisted clinical fields. No profile
        // metadata or clock time: a read of unchanged notes has the same token.
        field(digest, entry.getId());
        field(digest, v.getId());
        field(digest, v.getConsultationStatus());
        field(digest, v.getPatientReportedComplaints());
        field(digest, v.getChiefComplaints());
        field(digest, v.getPresentIllness());
        field(digest, v.getGeneralExamination());
        field(digest, v.getHeartExamination());
        field(digest, v.getLungsExamination());
        field(digest, v.getAbdomenExamination());
        field(digest, v.getRectalExamination());
        field(digest, v.getDiagnosis());
        field(digest, v.getAssessment());
        field(digest, v.getTreatmentPlan());
        field(digest, v.getDoctorNotes());
        return HexFormat.of().formatHex(digest.digest());
    }

    static String hash(byte[] document) {
        return HexFormat.of().formatHex(sha256().digest(document));
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }

    private static void field(MessageDigest digest, Object value) {
        if (value == null) { digest.update(ByteBuffer.allocate(4).putInt(-1).array()); return; }
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }
}
