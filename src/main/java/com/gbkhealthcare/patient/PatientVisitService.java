
package com.gbkhealthcare.patient;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.time.LocalDate;
import java.util.List;

@Service
public class PatientVisitService {

        private final PatientVisitRepository patientVisitRepository;
        private final PatientRepository patientRepository;
        private final DoctorActivityService activityService;

        public PatientVisitService(
                        PatientVisitRepository patientVisitRepository,
                        PatientRepository patientRepository,
                        DoctorActivityService activityService) {
                this.patientVisitRepository = patientVisitRepository;
                this.patientRepository = patientRepository;
                this.activityService = activityService;
        }

        @Transactional
        public PatientVisit createVisit(Long patientId, PatientVisit visit) {
                // Lock this patient's row while assigning the next visit number.
                Patient patient = patientRepository.findByIdForUpdate(patientId)
                                .orElseThrow(() -> new PatientNotFoundException(
                                                "Patient with ID " + patientId + " was not found."));

                Integer currentMax = patientVisitRepository.findMaxVisitNumberByPatientId(patientId);

                int nextVisitNumber = (currentMax == null ? 0 : currentMax) + 1;

                visit.setId(null);
                visit.setPatient(patient);
                visit.setVisitNumber(nextVisitNumber);

                return patientVisitRepository.save(visit);
        }

        @Transactional(readOnly = true)
        public PatientVisit getVisitById(Long visitId) {
                return patientVisitRepository.findById(visitId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Visit with ID " + visitId + " was not found."));
        }

        @Transactional
        public PatientVisit updateFollowUp(
                        Long visitId,
                        LocalDate followUpDate,
                        String followUpNotes) {

                PatientVisit visit = patientVisitRepository.findById(visitId)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Visit with ID " + visitId + " was not found."));

                visit.setFollowUpDate(followUpDate);
                visit.setFollowUpNotes(
                                followUpNotes == null || followUpNotes.isBlank()
                                                ? null
                                                : followUpNotes.trim());

                return patientVisitRepository.save(visit);
        }

        @Transactional
        public PatientVisit createVisitForDoctor(
                        Long patientId,
                        Long doctorAccountId,
                        PatientVisit visit) {

                Patient patient = patientRepository.findByIdForUpdate(patientId)
                                .orElseThrow(() -> new PatientNotFoundException(patientId));

                if (!isOwnedByDoctor(patient, doctorAccountId)) {
                        throw new PatientNotFoundException(patientId);
                }

                Integer currentMax = patientVisitRepository.findMaxVisitNumberByPatientId(patientId);

                int nextVisitNumber = (currentMax == null ? 0 : currentMax) + 1;

                visit.setId(null);
                visit.setPatient(patient);
                visit.setVisitNumber(nextVisitNumber);

                // Do not trust the doctor name supplied by the request.
                visit.setDoctor(patient.getDoctorAccount().getFullName());

                PatientVisit savedVisit = patientVisitRepository.save(visit);
                activityService.recordActivity(doctorAccountId,
                                DoctorActivity.ActionType.VISIT_RECORDED,
                                DoctorActivity.EntityType.VISIT, savedVisit.getId());
                return savedVisit;
        }

        @Transactional(readOnly = true)
        public List<TodayVisitRow> getVisitSummariesForDoctorOnDate(
                        Long doctorAccountId, LocalDate visitDate) {
                return patientVisitRepository.findVisitSummariesForDoctorOnDate(
                                doctorAccountId, visitDate).stream()
                        .map(row -> new TodayVisitRow(
                                (Long) row[0], (Long) row[1], (String) row[2],
                                (LocalDate) row[3], (String) row[4], (String) row[5]))
                        .toList();
        }

        public record TodayVisitRow(Long id, Long patientId, String patientName,
                        LocalDate visitDate, String doctor, String chiefComplaints) {}
        @Transactional(readOnly = true)
        public List<PatientVisit> getVisitsByPatientIdForDoctor(
                        Long patientId,
                        Long doctorAccountId) {

                Patient patient = patientRepository
                                .findByIdVisibleToDoctor(patientId, doctorAccountId)
                                .orElseThrow(() -> new PatientNotFoundException(patientId));

                if (!isOwnedByDoctor(patient, doctorAccountId)) {
                        return patientVisitRepository
                                        .findByPatient_IdAndAssignedDoctor_IdOrderByVisitDateDesc(
                                                        patient.getId(), doctorAccountId);
                }

                return patientVisitRepository
                                .findByPatient_IdAndPatient_DoctorAccount_IdOrderByVisitDateDesc(
                                                patient.getId(), doctorAccountId);
        }

        @Transactional(readOnly = true)
        public PatientVisit getVisitByIdForDoctor(
                        Long visitId,
                        Long doctorAccountId) {

                PatientVisit visit = patientVisitRepository.findById(visitId)
                                .orElseThrow(() -> new IllegalArgumentException("Visit not found."));

                boolean assignedToDoctor = visit.getAssignedDoctor() != null
                                && doctorAccountId.equals(visit.getAssignedDoctor().getId());
                if (!isOwnedByDoctor(visit.getPatient(), doctorAccountId) && !assignedToDoctor) {
                        throw new IllegalArgumentException("Visit not found.");
                }

                return visit;
        }

        @Transactional
        public PatientVisit updateFollowUpForDoctor(
                        Long visitId,
                        Long doctorAccountId,
                        LocalDate followUpDate,
                        String followUpNotes) {

                PatientVisit visit = patientVisitRepository.lockForFollowUpScheduling(visitId)
                                .orElseThrow(() -> new IllegalArgumentException("Visit not found."));

                if (!isOwnedByDoctor(visit.getPatient(), doctorAccountId)) {
                        throw new IllegalArgumentException("Visit not found.");
                }

                if (!VisitClinicalAccess.consultationVisible(visit, doctorAccountId)) {
                        throw new IllegalArgumentException("Visit not found.");
                }

                // OPD follow-up status lives in the audited follow-up entity.
                // The old singular endpoint must not create a second, unrelated
                // schedule on PatientVisit. Preserve the legacy-only write path.
                if (visit.getCheckedInByStaffId() != null || visit.getEncounterStatus() != null
                                || visit.getConsultationStatus() != null) {
                        throw new org.springframework.web.server.ResponseStatusException(
                                        org.springframework.http.HttpStatus.CONFLICT,
                                        "Use the guided follow-up scheduling or Patient Records for OPD visits.");
                }

                visit.setFollowUpDate(followUpDate);
                visit.setFollowUpNotes(
                                followUpNotes == null || followUpNotes.isBlank()
                                                ? null
                                                : followUpNotes.trim());

                return patientVisitRepository.save(visit);
        }

        private boolean isOwnedByDoctor(
                        Patient patient,
                        Long doctorAccountId) {

                return patient.getDoctorAccount() != null
                                && Objects.equals(
                                                patient.getDoctorAccount().getId(),
                                                doctorAccountId);
        }
}

