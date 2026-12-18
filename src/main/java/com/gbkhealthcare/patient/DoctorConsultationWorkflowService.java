package com.gbkhealthcare.patient;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gbkhealthcare.auth.Doctor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;

/**
 * All client-facing clinical note writes and encounter completion go through
 * one assigned-encounter lock. READ_COMMITTED avoids stale consistent reads
 * after waiting for that lock. Existing order writes use the same queue lock.
 */
@Service
public class DoctorConsultationWorkflowService {
    private final DoctorOpdService opd;
    private final DoctorClinicalOrderService orders;
    private final PatientVisitRepository visits;
    private final ObjectMapper mapper;

    public DoctorConsultationWorkflowService(DoctorOpdService opd, DoctorClinicalOrderService orders,
            PatientVisitRepository visits, ObjectMapper mapper) {
        this.opd = opd; this.orders = orders; this.visits = visits; this.mapper = mapper;
    }

    public record SaveRequest(
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String expectedNotesToken,
            @NotNull @Valid ConsultationDraftRequest draft) {}

    public record CompleteRequest(
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String expectedNotesToken,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String reviewToken,
            @NotNull @Valid ConsultationDraftRequest draft) {}

    public record Review(Long queueEntryId, Long patientVisitId, String notesToken, String reviewToken,
            List<PrescriptionResponse> prescriptions, List<InvestigationOrderResponse> investigations,
            List<ReferralOrderResponse> referrals) {}

    /** A short serialized read: token and displayed orders describe the same locked encounter. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Review review(Jwt jwt, Long queueId) {
        DoctorQueueEntry entry = lock(jwt, queueId);
        requireActive(entry);
        return reviewLocked(jwt, entry);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DoctorConsultationResponse save(Jwt jwt, Long queueId, SaveRequest request) {
        DoctorQueueEntry entry = lock(jwt, queueId);
        if (!List.of("IN_CONSULTATION", "ON_HOLD").contains(entry.getStatus()))
            throw conflict("Start the consultation before saving notes.");
        if ("SIGNED".equals(entry.getPatientVisit().getConsultationStatus()))
            throw conflict("Signed clinical records cannot be edited.");
        verifyNotes(entry, request.expectedNotesToken());
        return opd.saveDraft(jwt, queueId, request.draft());
    }

    /**
     * REQUIRED transaction propagation on the existing services is deliberate:
     * saving notes, signing the reviewed prescription, signing the encounter and
     * completing its already-linked follow-up commit together. Uncaught failures
     * roll back all writes, including audit events.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DoctorConsultationResponse complete(Jwt jwt, Long queueId, CompleteRequest request) {
        DoctorQueueEntry entry = lock(jwt, queueId);
        requireActive(entry);
        verifyNotes(entry, request.expectedNotesToken());
        Review current = reviewLocked(jwt, entry);
        if (request.reviewToken() == null || !current.reviewToken().equals(request.reviewToken()))
            throw conflict("Prescriptions, tests or referrals changed. Review the latest orders before completing.");
        if (request.draft() == null || request.draft().diagnosis() == null || request.draft().diagnosis().isBlank())
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "A diagnosis is required before signing.");
        opd.saveDraft(jwt, queueId, request.draft());
        orders.signReviewedDraftForCompletion(jwt, queueId);
        // Do not catch sign failures: they must roll back notes and prescription.
        return opd.sign(jwt, queueId);
    }

    private DoctorQueueEntry lock(Jwt jwt, Long queueId) {
        Doctor doctor = opd.requireDoctor(jwt);
        DoctorQueueEntry entry = opd.lock(queueId, doctor.getId());
        // Lock the underlying visit too before mutating notes/checkout or its source follow-up.
        visits.lockForFollowUpScheduling(entry.getPatientVisit().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Assigned visit not found."));
        return entry;
    }

    private static void requireActive(DoctorQueueEntry entry) {
        if ("SIGNED".equals(entry.getPatientVisit().getConsultationStatus()) || "CONSULTATION_SIGNED".equals(entry.getStatus()))
            throw conflict("This consultation is already signed. Reopen its read-only record; do not sign again.");
        if (!"IN_CONSULTATION".equals(entry.getStatus()))
            throw conflict("Only an active consultation can be completed.");
    }

    private static void verifyNotes(DoctorQueueEntry entry, String token) {
        if (token == null || !ClinicalWorkflowTokens.notes(entry).equals(token))
            throw conflict("Saved clinical notes changed in another tab. Reopen the encounter and reconcile your edits before saving or signing.");
    }

    private Review reviewLocked(Jwt jwt, DoctorQueueEntry entry) {
        Long queueId = entry.getId();
        Long visitId = entry.getPatientVisit().getId();
        List<PrescriptionResponse> rx = orders.prescriptions(jwt, queueId, true);
        List<InvestigationOrderResponse> tests = orders.investigations(jwt, queueId);
        List<ReferralOrderResponse> referrals = orders.referrals(jwt, queueId);
        try {
            // Sort only the digest input by stable IDs, so equal timestamps or DB
            // ordering do not make an unchanged review appear stale.
            byte[] canonical = mapper.writeValueAsBytes(List.of(queueId, visitId,
                    rx.stream().sorted(Comparator.comparing(PrescriptionResponse::id)).toList(),
                    tests.stream().sorted(Comparator.comparing(InvestigationOrderResponse::id)).toList(),
                    referrals.stream().sorted(Comparator.comparing(ReferralOrderResponse::id)).toList()));
            return new Review(queueId, visitId, ClinicalWorkflowTokens.notes(entry),
                    ClinicalWorkflowTokens.hash(canonical), rx, tests, referrals);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not verify the clinical review.", exception);
        }
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
