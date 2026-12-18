package com.gbkhealthcare.patient;

import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface DoctorQueueEntryRepository extends Repository<DoctorQueueEntry, Long> {
    DoctorQueueEntry save(DoctorQueueEntry entry);
    Optional<DoctorQueueEntry> findByNursingQueueEntry_Id(Long queueId);
    Optional<DoctorQueueEntry> findById(Long id);

    @Query("select q from DoctorQueueEntry q join fetch q.patientVisit v join fetch v.patient p where q.id = :id and q.assignedDoctor.id = :doctorId")
    Optional<DoctorQueueEntry> findAssigned(@Param("id") Long id, @Param("doctorId") Long doctorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from DoctorQueueEntry q where q.id = :id and q.assignedDoctor.id = :doctorId")
    Optional<DoctorQueueEntry> findAssignedForUpdate(@Param("id") Long id, @Param("doctorId") Long doctorId);

    @Query("""
            select q from DoctorQueueEntry q
            join fetch q.patientVisit v join fetch v.patient p
            where q.assignedDoctor.id = :doctorId
              and q.status in ('WAITING', 'CLAIMED', 'IN_CONSULTATION', 'ON_HOLD', 'CONSULTATION_SIGNED')
              and (v.checkoutStatus is null or v.checkoutStatus <> 'COMPLETE')
            order by v.emergencyPriority desc, q.createdAt asc, q.id asc
            """)
    List<DoctorQueueEntry> findActiveForDoctor(@Param("doctorId") Long doctorId);

    @Query("""
            select q from DoctorQueueEntry q
            join fetch q.patientVisit v
            join fetch v.patient p
            left join fetch v.assignedDoctor d
            where q.status in ('WAITING', 'CLAIMED', 'IN_CONSULTATION', 'ON_HOLD', 'CONSULTATION_SIGNED')
              and (v.checkoutStatus is null or v.checkoutStatus <> 'COMPLETE')
            order by v.emergencyPriority desc, q.createdAt asc, q.id asc
            """)
    Page<DoctorQueueEntry> findStaffOpdActive(Pageable pageable);

    // Count events on the clinic day, including visits no longer in the active queue.
    @Query("""
            select count(q) from DoctorQueueEntry q join q.patientVisit v
            where q.assignedDoctor.id = :doctorId
              and q.status = 'CONSULTATION_SIGNED' and v.consultationStatus = 'SIGNED'
              and v.consultationSignedAt >= :start and v.consultationSignedAt < :end
            """)
    long countSignedBetween(@Param("doctorId") Long doctorId,
            @Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("""
            select count(q) from DoctorQueueEntry q join q.patientVisit v
            where q.assignedDoctor.id = :doctorId
              and q.status = 'CONSULTATION_SIGNED' and v.consultationStatus = 'SIGNED'
              and v.checkoutStatus = 'COMPLETE'
              and v.checkoutCompletedAt >= :start and v.checkoutCompletedAt < :end
            """)
    long countCheckoutCompletedBetween(@Param("doctorId") Long doctorId,
            @Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    @Query("""
            select count(q) from DoctorQueueEntry q
            where q.status = 'WAITING' and q.patientVisit.visitDate = :today
            """)
    long countTodayWaiting(@Param("today") java.time.LocalDate today);

    @Query("""
            select count(q) from DoctorQueueEntry q
            where q.status in ('CLAIMED', 'IN_CONSULTATION', 'ON_HOLD')
              and q.patientVisit.visitDate = :today
            """)
    long countTodayWithDoctor(@Param("today") java.time.LocalDate today);
}
