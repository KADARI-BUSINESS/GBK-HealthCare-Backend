package com.gbkhealthcare.patient;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

/** Append-only repository surface; no update or delete operations are exposed. */
public interface NursingIntakeRecordRepository extends Repository<NursingIntakeRecord, Long> {
    @Query("""
            select r from NursingIntakeRecord r join fetch r.queueEntry q
            where q.visit.id in :visitIds and r.recordState = 'HANDED_OFF'
              and not exists (select later.id from NursingIntakeRecord later
                where later.queueEntry = q and later.recordState = 'HANDED_OFF' and later.revision > r.revision)
            """)
    List<NursingIntakeRecord> findHistoryHandoffs(@Param("visitIds") List<Long> visitIds);

    @Query("select distinct r.queueEntry.visit.id from NursingIntakeRecord r where r.queueEntry.visit.id in :visitIds and r.recordState = 'DRAFT'")
    List<Long> findHistoryDraftVisitIds(@Param("visitIds") List<Long> visitIds);

    // Source records are immutable originals only. The caller must own the target
    // claim; patient, explicit attendance, day and target exclusion are mandatory.
    @Query("""
            select r from NursingIntakeRecord r join fetch r.queueEntry q
            join fetch q.visit v
            where v.patient.id = :patientId and (v.id = :rootId or v.attendanceRootVisitId = :rootId)
              and v.id <> :targetId and v.visitDate = :day
              and v.createdAt >= :start and v.createdAt < :end
              and r.signedAt >= :start and r.signedAt < :end
              and q.status = 'HANDED_OFF' and r.recordState = 'HANDED_OFF' and r.sharedFrom is null
              and (r.bpSystolic is not null or r.bpDiastolic is not null or r.pulseRate is not null
                or r.temperatureC is not null or r.respiratoryRate is not null or r.oxygenSaturation is not null
                or r.heightCm is not null or r.weightKg is not null)
            order by r.signedAt desc, r.id desc
            """)
    List<NursingIntakeRecord> findSharedVitalsSources(@Param("patientId") Long patientId,
            @Param("rootId") Long rootId, @Param("targetId") Long targetId,
            @Param("day") java.time.LocalDate day, @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end, org.springframework.data.domain.Pageable pageable);

    NursingIntakeRecord save(NursingIntakeRecord record);
    List<NursingIntakeRecord> findAllByQueueEntry_IdOrderByRevisionAsc(Long queueId);
    Optional<NursingIntakeRecord> findTopByQueueEntry_IdOrderByRevisionDesc(Long queueId);
    Optional<NursingIntakeRecord> findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(Long queueId, String recordState);
    @Query("select coalesce(max(r.revision), 0) from NursingIntakeRecord r where r.queueEntry.id = :queueId")
    int findMaxRevision(@Param("queueId") Long queueId);
}
