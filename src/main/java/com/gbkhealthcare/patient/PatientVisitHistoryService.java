package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffAccountRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PatientVisitHistoryService {
    private final PatientVisitService visits;
    private final NursingIntakeRecordRepository intakes;
    private final StaffAccountRepository staff;
    private final PrescriptionRepository prescriptions;
    private final InvestigationOrderRepository investigations;

    public PatientVisitHistoryService(PatientVisitService visits, NursingIntakeRecordRepository intakes,
            StaffAccountRepository staff, PrescriptionRepository prescriptions, InvestigationOrderRepository investigations) {
        this.visits = visits;
        this.intakes = intakes;
        this.staff = staff;
        this.prescriptions = prescriptions;
        this.investigations = investigations;
    }

    @Transactional(readOnly = true)
    public List<PatientVisitController.VisitResponse> getVisits(Long patientId, Long doctorId) {
        // Keep the existing ownership and assigned-visit rules as the entry gate.
        List<PatientVisit> authorized = visits.getVisitsByPatientIdForDoctor(patientId, doctorId);
        if (authorized.isEmpty()) return List.of();
        List<Long> ids = authorized.stream().map(PatientVisit::getId).toList();
        Map<Long, NursingIntakeRecord> handoffs = intakes.findHistoryHandoffs(ids).stream()
                .collect(Collectors.toMap(record -> record.getQueueEntry().getVisit().getId(), Function.identity()));
        List<Long> visitsWithoutHandoff = ids.stream().filter(id -> !handoffs.containsKey(id)).toList();
        java.util.Set<Long> pendingIntakes = visitsWithoutHandoff.isEmpty() ? java.util.Set.of()
                : new java.util.HashSet<>(intakes.findHistoryDraftVisitIds(visitsWithoutHandoff));
        List<Long> nurseIds = handoffs.values().stream().map(NursingIntakeRecord::getNurseStaffId).distinct().toList();
        Map<Long, String> nurseNames = nurseIds.isEmpty() ? Map.of() : staff.findAllById(nurseIds).stream()
                .collect(Collectors.toMap(StaffAccount::getId, StaffAccount::getFullName));
        Map<Long, List<PrescriptionResponse>> prescriptionsByVisit = prescriptions.findSignedHistory(ids, doctorId)
                .stream().collect(Collectors.groupingBy(record -> record.getPatientVisit().getId(),
                        Collectors.mapping(PrescriptionResponse::from, Collectors.toList())));
        Map<Long, List<InvestigationOrderResponse>> investigationsByVisit =
                investigations.findAllByPatientVisit_IdInAndDoctor_IdOrderByOrderedAtDesc(ids, doctorId)
                        .stream().collect(Collectors.groupingBy(order -> order.getPatientVisit().getId(),
                                Collectors.mapping(InvestigationOrderResponse::from, Collectors.toList())));
        return authorized.stream().map(visit -> {
            NursingIntakeRecord handoff = handoffs.get(visit.getId());
            boolean consultationVisible = "SIGNED".equals(visit.getConsultationStatus())
                    || visit.getAssignedDoctor() == null || doctorId.equals(visit.getAssignedDoctor().getId());
            return PatientVisitController.VisitResponse.from(visit, new ClinicalHistory(
                    visit.getPatientReportedComplaints(),
                    consultationVisible ? visit.getConsultationStatus() : null,
                    consultationVisible ? visit.getAssessment() : null,
                    consultationVisible ? visit.getDoctorNotes() : null,
                    visit.getCheckoutStatus(),
                    handoff == null ? null : NursingIntakeResponse.from(handoff),
                    handoff == null ? null : nurseNames.get(handoff.getNurseStaffId()),
                    pendingIntakes.contains(visit.getId()),
                    prescriptionsByVisit.getOrDefault(visit.getId(), List.of()),
                    investigationsByVisit.getOrDefault(visit.getId(), List.of())));
        }).toList();
    }

    public record ClinicalHistory(String patientReportedComplaints, String consultationStatus, String assessment,
            String doctorNotes, String checkoutStatus, NursingIntakeResponse nursingIntake, String nurseName, boolean nursingIntakePending,
            List<PrescriptionResponse> prescriptions, List<InvestigationOrderResponse> investigations) {}
}
