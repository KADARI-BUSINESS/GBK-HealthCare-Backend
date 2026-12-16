package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccount;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
public class NursingService {
    private static final ZoneId CLINIC_ZONE = ZoneId.of("Asia/Kolkata");
    private final NursingQueueEntryRepository queue;
    private final NursingIntakeRecordRepository intakes;
    private final NursingIntakeAuditEventRepository audit;
    private final DoctorQueueEntryRepository doctorQueue;

    public NursingService(NursingQueueEntryRepository queue, NursingIntakeRecordRepository intakes,
            NursingIntakeAuditEventRepository audit, DoctorQueueEntryRepository doctorQueue) {
        this.queue = queue; this.intakes = intakes; this.audit = audit; this.doctorQueue = doctorQueue;
    }

    @Transactional(readOnly = true)
    public List<NursingQueueItemResponse> activeQueue() {
        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        return queue.findActiveQueue().stream().map(q -> NursingQueueItemResponse.from(q, now)).toList();
    }

    @Transactional(readOnly = true)
    public NursingEncounterContext encounterContext(Long visitId, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = queue.findByVisit_Id(visitId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nursing queue entry not found."));
        PatientVisit visit = entry.getVisit();
        String status = entry.getStatus();
        boolean owned = nurse.getId().equals(entry.getClaimedByStaffId());
        boolean handedOff = "HANDED_OFF".equals(status);
        boolean active = "WAITING".equals(status) || "CLAIMED".equals(status);
        if (!active && !(handedOff && (owned || nurse.getId().equals(visit.getCheckedInByStaffId())))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Nursing queue entry not found.");
        }

        String complaint = owned && "CLAIMED".equals(status) ? visit.getPatientReportedComplaints() : null;
        NursingHandoffResponse handoff = null;
        if (owned && handedOff && entry.getHandedOffAt() != null) {
            handoff = doctorQueue.findByNursingQueueEntry_Id(entry.getId())
                    .filter(target -> visitId.equals(target.getPatientVisit().getId()))
                    .map(target -> new NursingHandoffResponse(target.getId(), visitId,
                            target.getAssignedDoctor().getId(), "WAITING", entry.getHandedOffAt()))
                    .orElse(null);
        }
        return new NursingEncounterContext(visitId, entry.getId(), status, owned, complaint, handoff);
    }

    @Transactional
    public NursingQueueItemResponse claim(Long queueId, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = lock(queueId);
        if (!"WAITING".equals(entry.getStatus())) throw conflict("This encounter has already been claimed or handed off.");
        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        entry.claim(nurse.getId(), now);
        queue.save(entry);
        audit.save(new NursingIntakeAuditEvent(entry.getId(), null, nurse.getId(), "CLAIMED",
                intakes.findMaxRevision(queueId), now));
        return NursingQueueItemResponse.from(entry, now);
    }

    @Transactional
    public NursingQueueItemResponse releaseClaim(Long queueId, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = lock(queueId);
        String encounterStatus = entry.getVisit().getEncounterStatus();
        if (!"CLAIMED".equals(entry.getStatus()) || entry.getHandedOffAt() != null
                || doctorConsultationStarted(encounterStatus)) {
            throw conflict("Only an active nursing claim before doctor handoff can be released.");
        }
        if (!nurse.getId().equals(entry.getClaimedByStaffId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the nurse who claimed this encounter can release it.");
        }

        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        entry.releaseClaim();
        queue.save(entry);
        audit.save(new NursingIntakeAuditEvent(entry.getId(), null, nurse.getId(), "CLAIM_RELEASED",
                intakes.findMaxRevision(queueId), now));
        return NursingQueueItemResponse.from(entry, now);
    }

    @Transactional(readOnly = true)
    public List<NursingIntakeResponse> intakeHistory(Long queueId, StaffAccount nurse) {
        requireClaimedBy(queueId, nurse);
        return intakes.findAllByQueueEntry_IdOrderByRevisionAsc(queueId).stream().map(NursingIntakeResponse::from).toList();
    }

    @Transactional
    public NursingIntakeResponse saveIntake(Long queueId, StaffAccount nurse, NursingIntakeRequest request) {
        requireActor(nurse);
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nursing intake details are required.");
        NursingQueueEntry entry = lock(queueId);
        requireClaimOwner(entry, nurse);
        int revision = intakes.findMaxRevision(queueId) + 1;
        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        NursingIntakeRecord record = intakes.save(new NursingIntakeRecord(entry, nurse.getId(), revision, request, calculateBmi(request), "DRAFT", now));
        audit.save(new NursingIntakeAuditEvent(entry.getId(), record.getId(), nurse.getId(), "INTAKE_SAVED", revision, now));
        return NursingIntakeResponse.from(record);
    }

    @Transactional(readOnly = true)
    public List<NursingAuditEventResponse> auditHistory(Long queueId, StaffAccount nurse) {
        requireClaimedBy(queueId, nurse);
        return audit.findAllByQueueEntryIdOrderByOccurredAtAscIdAsc(queueId).stream().map(NursingAuditEventResponse::from).toList();
    }

    @Transactional
    public NursingHandoffResponse handoff(Long queueId, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = lock(queueId);
        requireClaimOwner(entry, nurse);
        NursingIntakeRecord latest = intakes.findTopByQueueEntry_IdOrderByRevisionDesc(queueId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Save nursing intake before handing off."));
        if (entry.getVisit().getAssignedDoctor() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This encounter has no assigned Doctor and cannot be handed off.");
        }
        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        NursingIntakeRequest snapshot = new NursingIntakeRequest(latest.getBpSystolic(), latest.getBpDiastolic(), latest.getPulseRate(),
                latest.getTemperatureC(), latest.getRespiratoryRate(), latest.getOxygenSaturation(), latest.getHeightCm(), latest.getWeightKg(),
                latest.getAllergies(), latest.getMedicationReconciliation(), latest.getNursingNotes());
        NursingIntakeRecord signed = intakes.save(new NursingIntakeRecord(entry, nurse.getId(), intakes.findMaxRevision(queueId) + 1,
                snapshot, latest.getBmi(), "HANDED_OFF", now));
        return completeHandoff(entry, nurse, signed, now, "HANDED_OFF");
    }

    @Transactional(readOnly = true)
    public SharedNursingVitals sharedVitals(Long queueId, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = queue.findById(queueId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nursing queue entry not found."));
        requireClaimOwner(entry, nurse);
        return sharedSource(entry).map(SharedNursingVitals::from).orElse(null);
    }

    @Transactional
    public NursingHandoffResponse handoffSharedVitals(Long queueId, StaffAccount nurse, SharedVitalsRequest request) {
        requireActor(nurse);
        NursingQueueEntry entry = lock(queueId);
        requireClaimOwner(entry, nurse);
        if (entry.getVisit().getAssignedDoctor() == null) throw conflict("No assigned Doctor.");
        if (request == null || request.sourceRecordId() == null || !request.confirmed()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review and confirm the shared vitals.");
        }
        NursingIntakeRecord source = sharedSource(entry)
                .filter(r -> request.sourceRecordId().equals(r.getId()))
                .orElseThrow(() -> conflict("Shared vitals are no longer available or have changed. Refresh intake or record fresh vitals."));
        LocalDateTime now = LocalDateTime.now(CLINIC_ZONE);
        // Preserve prior allergy/medication statements unless the nurse supplies reviewed updates.
        // Never copy visit-specific nursing notes.
        NursingIntakeRequest snapshot = new NursingIntakeRequest(source.getBpSystolic(), source.getBpDiastolic(),
                source.getPulseRate(), source.getTemperatureC(), source.getRespiratoryRate(), source.getOxygenSaturation(),
                source.getHeightCm(), source.getWeightKg(), reviewedText(request.allergies(), source.getAllergies()),
                reviewedText(request.medicationReconciliation(), source.getMedicationReconciliation()),
                request.nursingNotes());
        NursingIntakeRecord signed = new NursingIntakeRecord(entry, nurse.getId(), 1,
                snapshot, source.getBmi(), "HANDED_OFF", now);
        signed.markSharedFrom(source);
        signed = intakes.save(signed);
        return completeHandoff(entry, nurse, signed, now, "SHARED_VITALS_HANDOFF");
    }

    private static String reviewedText(String updated, String previous) {
        return updated == null || updated.isBlank() ? previous : updated;
    }

    private java.util.Optional<NursingIntakeRecord> sharedSource(NursingQueueEntry entry) {
        PatientVisit visit = entry.getVisit();
        java.time.LocalDate today = java.time.LocalDate.now(CLINIC_ZONE);
        // Conservative initial policy: new/routine intake only, no overwriting any
        // saved draft, no previous-day reuse. No global same-patient lookup.
        if (visit.isEmergencyPriority() || !today.equals(visit.getVisitDate())
                || visit.getCreatedAt() == null || !today.equals(visit.getCreatedAt().toLocalDate())
                || visit.getEffectiveAttendanceId() == null || visit.getPatient() == null
                || "COMPLETE".equals(visit.getCheckoutStatus())
                || intakes.findMaxRevision(entry.getId()) != 0) return java.util.Optional.empty();
        return intakes.findSharedVitalsSources(visit.getPatient().getId(), visit.getEffectiveAttendanceId(),
                        visit.getId(), today, today.atStartOfDay(), today.plusDays(1).atStartOfDay(),
                        org.springframework.data.domain.PageRequest.of(0, 1)).stream()
                .filter(r -> r.getSignedAt() != null && r.hasMeasurements() && r.getSharedFrom() == null)
                .findFirst();
    }

    private NursingHandoffResponse completeHandoff(NursingQueueEntry entry, StaffAccount nurse,
            NursingIntakeRecord signed, LocalDateTime now, String auditAction) {
        entry.handoff(now);
        entry.getVisit().setEncounterStatus("DOCTOR_WAITING");
        queue.save(entry);
        DoctorQueueEntry target = doctorQueue.save(new DoctorQueueEntry(entry, entry.getVisit(), entry.getVisit().getAssignedDoctor(), now));
        audit.save(new NursingIntakeAuditEvent(entry.getId(), signed.getId(), nurse.getId(), auditAction, signed.getRevision(), now));
        return new NursingHandoffResponse(target.getId(), entry.getVisit().getId(), entry.getVisit().getAssignedDoctor().getId(), "WAITING", now);
    }

    static BigDecimal calculateBmi(NursingIntakeRequest request) {
        if (request.heightCm() == null || request.weightKg() == null) return null;
        BigDecimal metres = request.heightCm().movePointLeft(2);
        return request.weightKg().divide(metres.multiply(metres), 2, RoundingMode.HALF_UP);
    }

    private NursingQueueEntry lock(Long id) {
        return queue.findByIdForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nursing queue entry not found."));
    }
    private void requireClaimedBy(Long id, StaffAccount nurse) {
        requireActor(nurse);
        NursingQueueEntry entry = queue.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nursing queue entry not found."));
        requireClaimOwner(entry, nurse);
    }
    private static void requireClaimOwner(NursingQueueEntry entry, StaffAccount nurse) {
        if (!"CLAIMED".equals(entry.getStatus()) || !nurse.getId().equals(entry.getClaimedByStaffId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the nurse who claimed this encounter can manage its intake.");
    }
    private static void requireActor(StaffAccount actor) {
        if (actor == null || actor.getId() == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Active Nurse identity is required.");
    }
    private static boolean doctorConsultationStarted(String encounterStatus) {
        return "DOCTOR_WAITING".equals(encounterStatus)
                || "DOCTOR_CLAIMED".equals(encounterStatus)
                || "IN_CONSULTATION".equals(encounterStatus)
                || "ON_HOLD".equals(encounterStatus)
                || "CONSULTATION_SIGNED".equals(encounterStatus);
    }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
