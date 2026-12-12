package com.gbkhealthcare.patient;

import org.springframework.data.repository.Repository;
import java.util.List;
import java.util.Optional;

/** Prescription history can be appended and queried; no delete operation is exposed. */
public interface PrescriptionRepository extends Repository<Prescription, Long> {
    Prescription save(Prescription prescription);
    Optional<Prescription> findById(Long id);
    List<Prescription> findAllByPatientVisit_IdOrderByRevisionDesc(Long visitId);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "items")
    @org.springframework.data.jpa.repository.Query("""
            select distinct p from Prescription p
            where p.patientVisit.id in :visitIds and p.doctor.id = :doctorId and p.signedAt is not null
            order by p.revision desc
            """)
    List<Prescription> findSignedHistory(
            @org.springframework.data.repository.query.Param("visitIds") List<Long> visitIds,
            @org.springframework.data.repository.query.Param("doctorId") Long doctorId);

    int countByPatientVisit_Id(Long visitId);
}
