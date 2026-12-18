package com.gbkhealthcare.patient;

import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

/** Prescription history can be appended and queried; no delete operation is exposed. */
public interface PrescriptionRepository extends Repository<Prescription, Long> {
    Prescription save(Prescription prescription);
    Optional<Prescription> findById(Long id);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "doctor")
    List<Prescription> findAllByPatientVisit_IdOrderByRevisionDesc(Long visitId);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"items", "doctor"})
    @org.springframework.data.jpa.repository.Query("""
            select distinct p from Prescription p
            where p.patientVisit.id in :visitIds and p.doctor.id = :doctorId and p.signedAt is not null
            order by p.revision desc
            """)
    List<Prescription> findSignedHistory(
            @org.springframework.data.repository.query.Param("visitIds") List<Long> visitIds,
            @org.springframework.data.repository.query.Param("doctorId") Long doctorId);

    // Read current prescription state after locking the assigned encounter.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Prescription p where p.patientVisit.id = :visitId order by p.revision desc")
    List<Prescription> findAllForUpdateByVisitId(@Param("visitId") Long visitId);

    int countByPatientVisit_Id(Long visitId);
    void flush();
}
