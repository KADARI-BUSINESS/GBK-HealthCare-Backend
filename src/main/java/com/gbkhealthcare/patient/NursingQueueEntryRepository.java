package com.gbkhealthcare.patient;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface NursingQueueEntryRepository extends JpaRepository<NursingQueueEntry, Long> {
    Optional<NursingQueueEntry> findByVisit_Id(Long visitId);

    // Current locking read, after the patient row is locked during Reception check-in.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT q FROM NursingQueueEntry q
            WHERE q.visit.patient.id = :patientId AND q.visit.assignedDoctor.id = :doctorId
              AND (q.visit.checkoutStatus IS NULL OR q.visit.checkoutStatus <> 'COMPLETE')
            """)
    List<NursingQueueEntry> findUnfinishedCheckIns(@Param("patientId") Long patientId, @Param("doctorId") Long doctorId);

    // A non-locking preview, using the same-Doctor unfinished-visit predicate.
    // The write path above remains authoritative and must still lock the patient/queue.
    @Query("""
            SELECT q FROM NursingQueueEntry q
            JOIN FETCH q.visit v
            WHERE v.patient.id = :patientId AND v.assignedDoctor.id = :doctorId
              AND (v.checkoutStatus IS NULL OR v.checkoutStatus <> 'COMPLETE')
            ORDER BY v.visitDate DESC, v.id DESC
            """)
    List<NursingQueueEntry> findReceptionUnfinishedPreview(@Param("patientId") Long patientId,
            @Param("doctorId") Long doctorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM NursingQueueEntry q WHERE q.id = :id")
    Optional<NursingQueueEntry> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            SELECT q FROM NursingQueueEntry q
            JOIN FETCH q.visit v
            JOIN FETCH v.patient p
            LEFT JOIN FETCH v.assignedDoctor d
            WHERE q.status IN ('WAITING', 'CLAIMED')
            ORDER BY v.emergencyPriority DESC, q.createdAt ASC, q.id ASC
            """)
    List<NursingQueueEntry> findActiveQueue();

    @Query("""
            select q from NursingQueueEntry q
            join fetch q.visit v
            join fetch v.patient p
            left join fetch v.assignedDoctor d
            where q.status in ('WAITING', 'CLAIMED', 'HANDED_OFF')
            order by v.emergencyPriority desc, q.createdAt asc, q.id asc
            """)
    Page<NursingQueueEntry> findStaffOpdActive(Pageable pageable);

    @Query("""
            SELECT COUNT(q) FROM NursingQueueEntry q
            WHERE q.status = 'WAITING'
              AND q.createdAt >= :start AND q.createdAt < :end
            """)
    long countTodayWaiting(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("""
            SELECT COUNT(q) FROM NursingQueueEntry q
            WHERE q.status = 'WAITING' AND q.visit.emergencyPriority = true
              AND q.createdAt >= :start AND q.createdAt < :end
            """)
    long countTodayEmergencyWaiting(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
