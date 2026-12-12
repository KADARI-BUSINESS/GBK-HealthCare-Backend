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

    NursingIntakeRecord save(NursingIntakeRecord record);
    List<NursingIntakeRecord> findAllByQueueEntry_IdOrderByRevisionAsc(Long queueId);
    Optional<NursingIntakeRecord> findTopByQueueEntry_IdOrderByRevisionDesc(Long queueId);
    Optional<NursingIntakeRecord> findTopByQueueEntry_IdAndRecordStateOrderByRevisionDesc(Long queueId, String recordState);
    @Query("select coalesce(max(r.revision), 0) from NursingIntakeRecord r where r.queueEntry.id = :queueId")
    int findMaxRevision(@Param("queueId") Long queueId);
}
