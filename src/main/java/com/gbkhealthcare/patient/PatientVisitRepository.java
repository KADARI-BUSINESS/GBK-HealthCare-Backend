
package com.gbkhealthcare.patient;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PatientVisitRepository
        extends JpaRepository<PatientVisit, Long> {

    // Only today's explicitly checked-in, unfinished OPD visits can keep an attendance open.
    // Read-only preview; writer separately locks and revalidates the selected attendance.
    @Query("""
            select v from PatientVisit v where v.patient.id = :patientId
              and v.assignedDoctor is not null and v.checkedInByStaffId is not null
              and v.visitDate = :day and v.createdAt >= :start and v.createdAt < :end
              and (v.checkoutStatus is null or v.checkoutStatus <> 'COMPLETE')
            order by v.id desc
            """)
    List<PatientVisit> findOpenAttendanceVisits(@Param("patientId") Long patientId,
            @Param("day") LocalDate day, @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end);

    // Lock actual visit rows, not a join/fetch graph, to serialize with checkout.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select v from PatientVisit v where v.patient.id = :patientId
              and (v.id = :rootId or v.attendanceRootVisitId = :rootId)
              and v.assignedDoctor is not null and v.checkedInByStaffId is not null
              and v.visitDate = :day and v.createdAt >= :start and v.createdAt < :end
              and (v.checkoutStatus is null or v.checkoutStatus <> 'COMPLETE')
            order by v.id
            """)
    List<PatientVisit> lockOpenAttendanceVisits(@Param("patientId") Long patientId,
            @Param("rootId") Long rootId, @Param("day") LocalDate day,
            @Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    long countByVisitDate(LocalDate visitDate);

    long countByVisitDateAndCheckoutStatus(LocalDate visitDate, String checkoutStatus);

    @Query("""
            select v from PatientVisit v
            join fetch v.patient p
            left join fetch v.assignedDoctor d
            where v.consultationStatus = 'SIGNED'
              and v.checkoutStatus = 'PENDING'
            order by v.emergencyPriority desc, v.createdAt asc, v.id asc
            """)
    org.springframework.data.domain.Page<PatientVisit> findStaffOpdPendingCheckout(
            org.springframework.data.domain.Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PatientVisit v where v.id = :visitId")
    Optional<PatientVisit> findByIdForBillingUpdate(@Param("visitId") Long visitId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PatientVisit v where v.id = :visitId")
    Optional<PatientVisit> lockForFollowUpScheduling(@Param("visitId") Long visitId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"patient", "assignedDoctor"})
    List<PatientVisit> findAllByConsultationStatusAndCheckoutStatusOrderByCreatedAtAsc(String consultationStatus, String checkoutStatus);

    @Query(value = """
            SELECT
              (SELECT COUNT(*) FROM patients p
               WHERE p.doctor_account_id = :doctorId
                  OR EXISTS (
                      SELECT 1 FROM patient_visits assigned
                      WHERE assigned.patient_id = p.id
                        AND assigned.assigned_doctor_id = :doctorId
                  )) AS total_patients,
              (SELECT COUNT(*) FROM patient_visits v
               WHERE v.assigned_doctor_id = :doctorId
                 AND v.visit_date = :today) AS todays_visits,
              (SELECT COUNT(*) FROM doctors d WHERE d.enabled = TRUE) AS available_doctors,
              (SELECT COUNT(*) FROM patient_follow_ups f
               JOIN patient_visits v ON v.id = f.visit_id
               JOIN patients p ON p.id = v.patient_id
               WHERE (p.doctor_account_id = :doctorId OR v.assigned_doctor_id = :doctorId)
                 AND f.status = 'SCHEDULED' AND f.follow_up_date >= :today) AS pending_follow_ups,
              (SELECT COUNT(*) FROM patients p
               WHERE p.doctor_account_id = :doctorId
                  OR EXISTS (
                      SELECT 1 FROM patient_visits assigned
                      WHERE assigned.patient_id = p.id
                        AND assigned.assigned_doctor_id = :doctorId
                  )) AS registered_records,
              (SELECT COUNT(*) FROM patient_visits v JOIN patients p ON p.id = v.patient_id
               WHERE (p.doctor_account_id = :doctorId OR v.assigned_doctor_id = :doctorId) AND (
                 (v.chief_complaints IS NOT NULL AND TRIM(v.chief_complaints) <> '') OR
                 (v.present_illness IS NOT NULL AND TRIM(v.present_illness) <> '') OR
                 (v.general_examination IS NOT NULL AND TRIM(v.general_examination) <> '') OR
                 (v.heart_examination IS NOT NULL AND TRIM(v.heart_examination) <> '') OR
                 (v.lungs_examination IS NOT NULL AND TRIM(v.lungs_examination) <> '') OR
                 (v.abdomen_examination IS NOT NULL AND TRIM(v.abdomen_examination) <> '') OR
                 (v.rectal_examination IS NOT NULL AND TRIM(v.rectal_examination) <> '') OR
                 v.temperature IS NOT NULL OR v.pulse_rate IS NOT NULL OR
                 v.spo2 IS NOT NULL OR v.bp_systolic IS NOT NULL OR v.bp_diastolic IS NOT NULL OR
                 (v.diagnosis IS NOT NULL AND TRIM(v.diagnosis) <> '') OR
                 (v.treatment_plan IS NOT NULL AND TRIM(v.treatment_plan) <> '') OR
                 (v.follow_up_notes IS NOT NULL AND TRIM(v.follow_up_notes) <> '')
               )) AS clinical_notes
            """, nativeQuery = true)
    List<Object[]> findDashboardStats(
            @Param("doctorId") Long doctorId,
            @Param("today") LocalDate today);

    @Query("""
            SELECT v.id, p.id, p.fullName, v.visitDate, v.doctor, v.chiefComplaints
            FROM PatientVisit v
            JOIN v.patient p
            WHERE v.assignedDoctor.id = :doctorAccountId
              AND v.visitDate = :visitDate
            ORDER BY v.createdAt DESC, v.id DESC
            """)
    List<Object[]> findVisitSummariesForDoctorOnDate(
            @Param("doctorAccountId") Long doctorAccountId,
            @Param("visitDate") LocalDate visitDate);
    long countByPatient_DoctorAccount_IdAndVisitDate(Long doctorAccountId, LocalDate visitDate);

    @Query("""
            SELECT COUNT(v)
            FROM PatientVisit v
            WHERE v.patient.doctorAccount.id = :doctorAccountId
              AND (
                (v.chiefComplaints IS NOT NULL AND TRIM(v.chiefComplaints) <> '') OR
                (v.presentIllness IS NOT NULL AND TRIM(v.presentIllness) <> '') OR
                (v.generalExamination IS NOT NULL AND TRIM(v.generalExamination) <> '') OR
                (v.heartExamination IS NOT NULL AND TRIM(v.heartExamination) <> '') OR
                (v.lungsExamination IS NOT NULL AND TRIM(v.lungsExamination) <> '') OR
                (v.abdomenExamination IS NOT NULL AND TRIM(v.abdomenExamination) <> '') OR
                (v.rectalExamination IS NOT NULL AND TRIM(v.rectalExamination) <> '') OR
                v.temperature IS NOT NULL OR v.pulseRate IS NOT NULL OR
                v.spo2 IS NOT NULL OR v.bpSystolic IS NOT NULL OR v.bpDiastolic IS NOT NULL OR
                (v.diagnosis IS NOT NULL AND TRIM(v.diagnosis) <> '') OR
                (v.treatmentPlan IS NOT NULL AND TRIM(v.treatmentPlan) <> '') OR
                (v.followUpNotes IS NOT NULL AND TRIM(v.followUpNotes) <> '')
              )
            """)
    long countWithClinicalDocumentationForDoctor(@Param("doctorAccountId") Long doctorAccountId);

    List<PatientVisit> findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
            Long patientId,
            Long doctorAccountId);

    List<PatientVisit> findByPatient_IdAndAssignedDoctor_IdOrderByVisitDateDesc(
            Long patientId,
            Long doctorAccountId);

    Optional<PatientVisit> findByIdAndPatient_DoctorAccount_Id(
            Long visitId,
            Long doctorAccountId);

    @Query("SELECT v FROM PatientVisit v LEFT JOIN v.patient p LEFT JOIN p.doctorAccount owner LEFT JOIN v.assignedDoctor assigned WHERE v.id = :visitId AND (owner.id = :doctorId OR assigned.id = :doctorId)")
    Optional<PatientVisit> findForDoctorFollowUp(@Param("visitId") Long visitId, @Param("doctorId") Long doctorId);

    @Query("SELECT COUNT(v) > 0 FROM PatientVisit v JOIN v.patient p LEFT JOIN p.doctorAccount owner LEFT JOIN v.assignedDoctor assigned WHERE p.id = :patientId AND (owner.id = :doctorId OR assigned.id = :doctorId)")
    boolean existsPatientVisitForDoctor(@Param("patientId") Long patientId, @Param("doctorId") Long doctorId);

    @Query("""
            SELECT COALESCE(MAX(v.visitNumber), 0)
            FROM PatientVisit v
            WHERE v.patient.id = :patientId
            """)
    Integer findMaxVisitNumberByPatientId(
            @Param("patientId") Long patientId);

    @Query("SELECT MAX(v.visitDate) FROM PatientVisit v WHERE v.patient.id = :patientId")
    LocalDate findLatestReceptionVisitDate(@Param("patientId") Long patientId);

    Optional<PatientVisit> findByCheckInRequestKey(String checkInRequestKey);

    Optional<PatientVisit> findBySourceFollowUp_Id(Long followUpId);

    @Query("""
            select distinct v from PatientVisit v
            where v.patient.id = :patientId and v.id <> :encounterVisitId and v.createdAt < :before
              and v.consultationStatus = 'SIGNED' and v.consultationSignedAt is not null
              and (v.patient.doctorAccount.id = :doctorAccountId or v.assignedDoctor.id = :doctorAccountId)
              and (v.chiefComplaints is not null or v.presentIllness is not null or v.generalExamination is not null
                or v.heartExamination is not null or v.lungsExamination is not null or v.abdomenExamination is not null
                or v.rectalExamination is not null or v.temperature is not null or v.pulseRate is not null
                or v.spo2 is not null or v.bpSystolic is not null or v.bpDiastolic is not null
                or v.diagnosis is not null or v.treatmentPlan is not null)
            order by v.visitDate desc, v.id desc
            """)
    List<PatientVisit> findRelevantClinicalHistory(@Param("patientId") Long patientId,
            @Param("encounterVisitId") Long encounterVisitId, @Param("before") java.time.LocalDateTime before,
            @Param("doctorAccountId") Long doctorAccountId, Pageable pageable);
}

