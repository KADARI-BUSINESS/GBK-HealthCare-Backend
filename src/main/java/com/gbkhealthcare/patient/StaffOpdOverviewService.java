package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
public class StaffOpdOverviewService {
    private static final ZoneId CLINIC_ZONE = ZoneId.of("Asia/Kolkata");
    private static final int PAGE_SIZE = 200;

    private final StaffAccessService access;
    private final PatientVisitRepository visits;
    private final NursingQueueEntryRepository nursingQueue;
    private final DoctorQueueEntryRepository doctorQueue;

    public StaffOpdOverviewService(StaffAccessService access, PatientVisitRepository visits,
            NursingQueueEntryRepository nursingQueue, DoctorQueueEntryRepository doctorQueue) {
        this.access = access;
        this.visits = visits;
        this.nursingQueue = nursingQueue;
        this.doctorQueue = doctorQueue;
    }

    @Transactional(readOnly = true)
    public StaffOpdOverviewResponse overview(Jwt jwt) {
        StaffAccount actor = access.requireActiveStaff(jwt);
        Set<StaffRole> roles = access.currentRoles(actor.getId());
        if (!roles.containsAll(EnumSet.of(StaffRole.RECEPTION, StaffRole.NURSE, StaffRole.CHECKOUT))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Unified Staff OPD overview requires active Reception, Nurse and Checkout roles.");
        }

        LocalDate today = LocalDate.now(CLINIC_ZONE);
        LocalDateTime snapshotTimestamp = LocalDateTime.now(CLINIC_ZONE);

        Page<NursingQueueEntry> nursing = nursingQueue.findStaffOpdActive(PageRequest.of(0, PAGE_SIZE));
        Page<DoctorQueueEntry> doctor = doctorQueue.findStaffOpdActive(PageRequest.of(0, PAGE_SIZE));
        Page<PatientVisit> checkout = visits.findStaffOpdPendingCheckout(PageRequest.of(0, PAGE_SIZE));

        Map<Long, StaffOpdOverviewResponse.Item> byVisit = new LinkedHashMap<>();
        int reconciliationRequired = 0;

        for (PatientVisit visit : checkout) {
            StaffOpdOverviewResponse.Item item = checkoutItem(visit);
            byVisit.put(visit.getId(), item);
        }

        for (DoctorQueueEntry entry : doctor) {
            PatientVisit visit = entry.getPatientVisit();
            if ("COMPLETE".equals(visit.getCheckoutStatus())) continue;
            String status = entry.getStatus();
            if ("CONSULTATION_SIGNED".equals(status)) {
                byVisit.put(visit.getId(), checkoutItem(visit));
            } else if ("WAITING".equals(status)) {
                byVisit.put(visit.getId(), item(visit, "waiting", "Waiting for doctor",
                        entry.getCreatedAt(), entry.getCreatedAt(), "OPERATIONAL_STATUS"));
            } else if (Set.of("CLAIMED", "IN_CONSULTATION", "ON_HOLD").contains(status)) {
                String label = "ON_HOLD".equals(status) ? "On hold" : "IN_CONSULTATION".equals(status)
                        ? "Active consultation" : "Doctor has claimed encounter";
                byVisit.put(visit.getId(), item(visit, "consultation", label,
                        entry.getConsultationStartedAt() != null ? entry.getConsultationStartedAt() : entry.getClaimedAt(),
                        entry.getCreatedAt(), "OPERATIONAL_STATUS"));
            } else {
                reconciliationRequired++;
            }
        }

        for (NursingQueueEntry entry : nursing) {
            PatientVisit visit = entry.getVisit();
            if (byVisit.containsKey(visit.getId()) || "COMPLETE".equals(visit.getCheckoutStatus())) continue;
            if ("WAITING".equals(entry.getStatus()) || "CLAIMED".equals(entry.getStatus())) {
                String status = "WAITING".equals(entry.getStatus()) ? "Waiting for nursing"
                        : "Nursing intake claimed";
                byVisit.put(visit.getId(), item(visit, "intake", status,
                        entry.getClaimedAt() != null ? entry.getClaimedAt() : entry.getCreatedAt(),
                        entry.getCreatedAt(), "OPEN_OPD_QUEUE"));
            } else if ("HANDED_OFF".equals(entry.getStatus())) {
                reconciliationRequired++;
            }
        }

        List<StaffOpdOverviewResponse.Item> intake = new ArrayList<>();
        List<StaffOpdOverviewResponse.Item> waiting = new ArrayList<>();
        List<StaffOpdOverviewResponse.Item> consultation = new ArrayList<>();
        List<StaffOpdOverviewResponse.Item> checkoutItems = new ArrayList<>();
        for (StaffOpdOverviewResponse.Item item : byVisit.values()) {
            switch (item.stage()) {
                case "intake" -> intake.add(item);
                case "waiting" -> waiting.add(item);
                case "consultation" -> consultation.add(item);
                case "checkout" -> checkoutItems.add(item);
                default -> reconciliationRequired++;
            }
        }

        boolean truncated = nursing.hasNext() || doctor.hasNext() || checkout.hasNext();
        int returned = intake.size() + waiting.size() + consultation.size() + checkoutItems.size();
        StaffOpdOverviewResponse.Pagination pagination =
                new StaffOpdOverviewResponse.Pagination(0, PAGE_SIZE, returned, truncated, truncated);

        StaffOpdOverviewResponse.Summary summary = new StaffOpdOverviewResponse.Summary(
                visits.countByVisitDate(today),
                doctorQueue.countTodayWaiting(today),
                doctorQueue.countTodayWithDoctor(today),
                visits.countByVisitDateAndCheckoutStatus(today, "COMPLETE"));

        StaffOpdOverviewResponse.Flow flow = new StaffOpdOverviewResponse.Flow(
                List.copyOf(intake), List.copyOf(waiting), List.copyOf(consultation), List.copyOf(checkoutItems));
        StaffOpdOverviewResponse.Snapshot snapshot = new StaffOpdOverviewResponse.Snapshot(
                today, "Asia/Kolkata", snapshotTimestamp, "RECEPTION,NURSE,CHECKOUT", pagination);
        return new StaffOpdOverviewResponse(snapshot, summary, flow, reconciliationRequired);
    }

    private StaffOpdOverviewResponse.Item checkoutItem(PatientVisit visit) {
        return item(visit, "checkout", "Pending checkout",
                visit.getConsultationSignedAt(), visit.getCheckoutCompletedAt(), "OPEN_BILLING");
    }

    private StaffOpdOverviewResponse.Item item(PatientVisit visit, String stage, String status,
            LocalDateTime checkInTimestamp, LocalDateTime waitingSourceTimestamp, String action) {
        Patient patient = visit.getPatient();
        return new StaffOpdOverviewResponse.Item(
                visit.getId(), patient.getId(), patient.getFullName(), visit.getVisitDate(),
                visit.getAssignedDoctor() == null ? null : visit.getAssignedDoctor().getFullName(),
                stage, status, visit.isEmergencyPriority(), checkInTimestamp, waitingSourceTimestamp, action);
    }
}
