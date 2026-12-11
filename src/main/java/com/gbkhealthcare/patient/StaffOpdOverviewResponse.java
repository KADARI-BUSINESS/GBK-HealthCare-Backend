package com.gbkhealthcare.patient;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record StaffOpdOverviewResponse(
        Snapshot snapshot,
        Summary summary,
        Flow flow,
        int reconciliationRequiredCount) {

    public record Snapshot(
            LocalDate clinicDate,
            String timezone,
            LocalDateTime snapshotTimestamp,
            String authorizedScope,
            Pagination pagination) {}

    public record Pagination(
            int page,
            int size,
            int returnedElements,
            boolean hasMore,
            boolean truncated) {}

    public record Summary(
            long todaysVisits,
            long waitingForDoctor,
            long withDoctor,
            long completedCheckout) {}

    public record Flow(
            List<Item> intake,
            List<Item> waiting,
            List<Item> consultation,
            List<Item> checkout) {}

    public record Item(
            Long visitId,
            Long patientId,
            String patientName,
            LocalDate visitDate,
            String assignedDoctorName,
            String stage,
            String status,
            boolean emergencyPriority,
            LocalDateTime checkInTimestamp,
            LocalDateTime waitingSourceTimestamp,
            String action) {}
}
