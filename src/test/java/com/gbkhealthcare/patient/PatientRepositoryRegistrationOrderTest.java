package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:patient-pagination;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PatientRepositoryRegistrationOrderTest {

    @Autowired
    private PatientRepository patientRepository;

    @Autowired
    private PatientVisitRepository visitRepository;

    @Autowired
    private com.gbkhealthcare.auth.DoctorRepository doctorRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void ordersNewestInitialVisitFirstAndMissingInitialVisitsLast() {
        Doctor doctor = saveDoctor("doctor-a@example.test");
        Patient older = savePatient(doctor, "Older", "Male", "older@example.test");
        Patient newer = savePatient(doctor, "Newer", "Male", "newer@example.test");
        Patient missingInitialVisit = savePatient(doctor, "No Initial", "Male", "none@example.test");
        Patient onlyLaterVisit = savePatient(doctor, "Later Only", "Male", "later@example.test");

        saveVisit(older, 1, LocalDateTime.of(2025, 1, 1, 9, 0));
        saveVisit(newer, 1, LocalDateTime.of(2026, 3, 1, 9, 0));
        saveVisit(onlyLaterVisit, 2, LocalDateTime.of(2026, 4, 1, 9, 0));

        Page<Patient> page = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), null, null, null, PageRequest.of(0, 10));

        assertEquals(List.of(newer.getId(), older.getId(), onlyLaterVisit.getId(),
                        missingInitialVisit.getId()),
                page.getContent().stream().map(Patient::getId).toList());
    }

    @Test
    void breaksEqualInitialVisitTimestampsByPatientIdDescending() {
        Doctor doctor = saveDoctor("doctor-equal@example.test");
        LocalDateTime sameCreatedAt = LocalDateTime.of(2026, 5, 7, 11, 30);
        Patient first = savePatient(doctor, "First", "Female", "first@example.test");
        Patient second = savePatient(doctor, "Second", "Female", "second@example.test");
        saveVisit(first, 1, sameCreatedAt);
        saveVisit(second, 1, sameCreatedAt);

        Page<Patient> page = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), null, null, null, PageRequest.of(0, 10));

        assertEquals(List.of(second.getId(), first.getId()),
                page.getContent().stream().map(Patient::getId).toList());
    }

    @Test
    void combinesSearchAndGenderAndScopesResultsToDoctor() {
        Doctor doctor = saveDoctor("doctor-filter@example.test");
        Doctor otherDoctor = saveDoctor("doctor-other@example.test");
        Patient matching = savePatient(doctor, "Samira", "Female", "samira@example.test");
        savePatient(doctor, "Sam", "Male", "sam@example.test");
        savePatient(doctor, "Alex", "Female", "alex@example.test");
        savePatient(otherDoctor, "Samira", "Female", "other@example.test");

        Page<Patient> page = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "sam", "Female", null, PageRequest.of(0, 10));

        assertEquals(List.of(matching.getId()),
                page.getContent().stream().map(Patient::getId).toList());
        assertEquals(1, page.getTotalElements());
    }

    @Test
    void csvProjectionUsesSameFiltersAndDoesNotReturnAnotherDoctorsRows() {
        Doctor doctor = saveDoctor("doctor-csv@example.test");
        Doctor otherDoctor = saveDoctor("doctor-csv-other@example.test");
        Patient matching = savePatient(doctor, "Samira", "Female", "samira@example.test");
        savePatient(doctor, "Sam", "Male", "sam@example.test");
        savePatient(otherDoctor, "Samira", "Female", "other@example.test");

        List<PatientCsvRow> rows = patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, "sam", "Female", null);

        assertEquals(1, rows.size());
        assertEquals(matching.getId(), rows.get(0).getId());
        assertEquals("Samira", rows.get(0).getFullName());
        assertEquals("Female", rows.get(0).getGender());
    }

    @Test
    void searchesNamePhoneGenderAssignedDoctorAndExactIdWithinDoctorVisibility() {
        Doctor doctor = saveDoctor("doctor-search@example.test", "Dr Arjun Reddy");
        Doctor otherDoctor = saveDoctor("doctor-search-other@example.test", "Dr Other");
        Patient ownerPatient = savePatient(
                doctor, "Alice Example", "Female", "alice-search@search.test", "9988771234");
        Patient assignedPatient = savePatientWithoutOwner(
                "Nora Visitor", "Other", "nora-search@search.test", "9123456780");
        Patient unrelatedPatient = savePatient(
                otherDoctor, "Hidden Patient", "Other", "hidden-search@search.test", "9000000000");
        saveAssignedVisit(assignedPatient, doctor, 1, LocalDateTime.of(2026, 6, 1, 9, 0));
        saveAssignedVisit(assignedPatient, doctor, 2, LocalDateTime.of(2026, 7, 1, 9, 0));

        assertEquals(List.of(ownerPatient.getId()), patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "EXAMPLE", null, null, PageRequest.of(0, 10))
                .getContent().stream().map(Patient::getId).toList());
        assertEquals(List.of(ownerPatient.getId()), patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "9988", null, null, PageRequest.of(0, 10))
                .getContent().stream().map(Patient::getId).toList());

        Page<Patient> assignedDoctorSearch = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "arjun", null, null, PageRequest.of(0, 10));
        assertEquals(List.of(assignedPatient.getId()),
                assignedDoctorSearch.getContent().stream().map(Patient::getId).toList());
        assertEquals(1, assignedDoctorSearch.getTotalElements());

        assertEquals(List.of(assignedPatient.getId()), patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "oth", null, null, PageRequest.of(0, 10))
                .getContent().stream().map(Patient::getId).toList());
        assertEquals(List.of(assignedPatient.getId()), patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), null, "Other", null, PageRequest.of(0, 10))
                .getContent().stream().map(Patient::getId).toList());
        assertEquals(List.of(assignedPatient.getId()), patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), assignedPatient.getId().toString(), null,
                assignedPatient.getId(), PageRequest.of(0, 10))
                .getContent().stream().map(Patient::getId).toList());
        assertEquals(List.of(assignedPatient.getId()), patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, assignedPatient.getId().toString(), null,
                assignedPatient.getId()).stream().map(PatientCsvRow::getId).toList());

        assertEquals(0, patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), unrelatedPatient.getId().toString(), null,
                unrelatedPatient.getId(), PageRequest.of(0, 10)).getTotalElements());
        assertEquals(0, patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "hidden", null, null, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(0, patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, unrelatedPatient.getId().toString(), null,
                unrelatedPatient.getId()).size());
        assertEquals(List.of(assignedPatient.getId()), patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, "arjun", "Other", null).stream()
                .map(PatientCsvRow::getId).toList());
    }

    @Test
    void csvMatchesAllFilteredPagesAndRepeatedMatchingVisitsDoNotDuplicatePatients() {
        Doctor doctor = saveDoctor("doctor-search-export@example.test", "Dr Export");
        Doctor otherDoctor = saveDoctor("doctor-search-export-other@example.test", "Dr Other Export");
        Patient first = savePatient(
                doctor, "Match Alpha", "Other", "match-alpha@example.test");
        Patient second = savePatient(
                doctor, "Match Beta", "Other", "match-beta@example.test");
        Patient unrelated = savePatient(
                otherDoctor, "Match Hidden", "Other", "match-hidden@example.test");
        saveAssignedVisit(first, doctor, 2, LocalDateTime.of(2026, 8, 1, 9, 0));
        saveAssignedVisit(first, doctor, 3, LocalDateTime.of(2026, 9, 1, 9, 0));
        saveAssignedVisit(unrelated, otherDoctor, 2, LocalDateTime.of(2026, 10, 1, 9, 0));

        Page<Patient> firstPage = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "match", "Other", null, PageRequest.of(0, 1));
        Page<Patient> secondPage = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), "match", "Other", null, PageRequest.of(1, 1));
        List<PatientCsvRow> csvRows = patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, "match", "Other", null);

        Set<Long> pagePatientIds = Set.of(
                firstPage.getContent().get(0).getId(),
                secondPage.getContent().get(0).getId());
        assertEquals(2, firstPage.getTotalElements());
        assertEquals(firstPage.getTotalElements(), secondPage.getTotalElements());
        assertEquals(Set.of(first.getId(), second.getId()), pagePatientIds);
        assertEquals(pagePatientIds, csvRows.stream().map(PatientCsvRow::getId)
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals(2, csvRows.size());
    }

    @Test
    void csvAndPaginationApplyMaleFemaleAndOtherFiltersConsistently() {
        Doctor doctor = saveDoctor("doctor-gender-filters@example.test");
        Doctor otherDoctor = saveDoctor("doctor-gender-filters-other@example.test");
        Patient male = savePatient(doctor, "Male Patient", "Male", "male-filter@example.test");
        Patient female = savePatient(doctor, "Female Patient", "Female", "female-filter@example.test");
        Patient other = savePatient(doctor, "Other Patient", "Other", "other-filter@example.test");
        savePatient(otherDoctor, "Hidden Female", "Female", "hidden-female-filter@example.test");

        for (Patient expectedPatient : List.of(male, female, other)) {
            Page<Patient> page = patientRepository.findPageByDoctorAndFilters(
                    doctor.getId(), null, expectedPatient.getGender(), null, PageRequest.of(0, 10));
            List<PatientCsvRow> rows = patientRepository.findCsvExportBatch(
                    doctor.getId(), 0L, null, expectedPatient.getGender(), null);

            assertEquals(1, page.getTotalElements());
            assertEquals(1, rows.size());
            assertEquals(expectedPatient.getId(), page.getContent().get(0).getId());
            assertEquals(expectedPatient.getId(), rows.get(0).getId());
        }
    }

    @Test
    void ownershipOrAssignedVisitScopesPageDetailAndCsvWithoutDuplicates() {
        Doctor doctor = saveDoctor("doctor-visible@example.test");
        Doctor otherDoctor = saveDoctor("doctor-visible-other@example.test");
        Patient ownedPatient = savePatient(doctor, "Owned", "Female", "owned-visible@example.test");
        Patient assignedPatient = savePatientWithoutOwner("Assigned", "Male", "assigned-visible@example.test");
        Patient otherDoctorsPatient = savePatientWithoutOwner("Other Doctor", "Other", "other-visible@example.test");

        saveAssignedVisit(assignedPatient, doctor, 1, LocalDateTime.of(2026, 6, 1, 9, 0));
        saveAssignedVisit(assignedPatient, doctor, 2, LocalDateTime.of(2026, 7, 1, 9, 0));
        saveAssignedVisit(otherDoctorsPatient, otherDoctor, 1, LocalDateTime.of(2026, 8, 1, 9, 0));

        Page<Patient> page = patientRepository.findPageByDoctorAndFilters(
                doctor.getId(), null, null, null, PageRequest.of(0, 10));

        assertEquals(2, page.getTotalElements());
        assertEquals(Set.of(ownedPatient.getId(), assignedPatient.getId()),
                page.getContent().stream().map(Patient::getId).collect(java.util.stream.Collectors.toSet()));
        assertEquals(1, page.getContent().stream()
                .filter(patient -> patient.getId().equals(assignedPatient.getId())).count());
        assertEquals(1, patientRepository.findByIdVisibleToDoctor(
                ownedPatient.getId(), doctor.getId()).stream().count());
        assertEquals(1, patientRepository.findByIdVisibleToDoctor(
                assignedPatient.getId(), doctor.getId()).stream().count());
        assertEquals(0, patientRepository.findByIdVisibleToDoctor(
                otherDoctorsPatient.getId(), doctor.getId()).stream().count());

        List<PatientCsvRow> rows = patientRepository.findCsvExportBatch(
                doctor.getId(), 0L, null, null, null);
        assertEquals(Set.of(ownedPatient.getId(), assignedPatient.getId()),
                rows.stream().map(PatientCsvRow::getId).collect(java.util.stream.Collectors.toSet()));
        assertEquals(1, rows.stream()
                .filter(row -> row.getId().equals(assignedPatient.getId())).count());
    }

    @Test
    void assignedDoctorHistoryContainsOnlyTheirDistinctVisits() {
        Doctor doctor = saveDoctor("doctor-history@example.test");
        Doctor otherDoctor = saveDoctor("doctor-history-other@example.test");
        Patient patient = savePatientWithoutOwner("Shared Patient", "Female", "shared-history@example.test");

        PatientVisit firstAssignedVisit = saveAssignedVisit(
                patient, doctor, 1, LocalDateTime.of(2026, 9, 1, 9, 0));
        PatientVisit secondAssignedVisit = saveAssignedVisit(
                patient, doctor, 2, LocalDateTime.of(2026, 10, 1, 9, 0));
        saveAssignedVisit(patient, otherDoctor, 3, LocalDateTime.of(2026, 11, 1, 9, 0));

        List<PatientVisit> visits = visitRepository
                .findByPatient_IdAndAssignedDoctor_IdOrderByVisitDateDesc(
                        patient.getId(), doctor.getId());

        assertEquals(List.of(secondAssignedVisit.getId(), firstAssignedVisit.getId()),
                visits.stream().map(PatientVisit::getId).toList());
    }

    @Test
    void relevantClinicalHistoryAllowsPatientOwnerToSeeSignedVisitsAssignedToOtherDoctors() {
        Doctor owner = saveDoctor("history-owner@example.test");
        Doctor assignedDoctor = saveDoctor("history-assigned@example.test");
        Patient patient = savePatient(owner, "History Patient", "Female", "history-owner-patient@example.test");
        LocalDateTime before = LocalDateTime.of(2026, 12, 1, 9, 0);

        PatientVisit assignedToOtherDoctor = saveClinicalHistory(
                patient, assignedDoctor, 1, before.minusDays(2), "SIGNED", before.minusDays(1));

        List<PatientVisit> history = visitRepository.findRelevantClinicalHistory(
                patient.getId(), 999L, before, owner.getId(), PageRequest.of(0, 20));

        assertEquals(List.of(assignedToOtherDoctor.getId()),
                history.stream().map(PatientVisit::getId).toList());
    }

    @Test
    void relevantClinicalHistoryForAssignedDoctorExcludesOtherDoctorsAndUnsignedRecordsWithoutDuplicates() {
        Doctor owner = saveDoctor("history-scope-owner@example.test");
        Doctor assignedDoctor = saveDoctor("history-scope-assigned@example.test");
        Doctor otherDoctor = saveDoctor("history-scope-other@example.test");
        Patient patient = savePatient(owner, "Shared History Patient", "Male", "history-scope-patient@example.test");
        LocalDateTime before = LocalDateTime.of(2026, 12, 2, 9, 0);

        PatientVisit firstAssigned = saveClinicalHistory(
                patient, assignedDoctor, 1, before.minusDays(5), "SIGNED", before.minusDays(4));
        PatientVisit secondAssigned = saveClinicalHistory(
                patient, assignedDoctor, 2, before.minusDays(3), "SIGNED", before.minusDays(2));
        saveClinicalHistory(patient, otherDoctor, 3, before.minusDays(4), "SIGNED", before.minusDays(3));
        saveClinicalHistory(patient, assignedDoctor, 4, before.minusDays(1), "DRAFT", null);
        saveClinicalHistory(patient, assignedDoctor, 5, before.minusDays(1), "SIGNED", null);

        List<PatientVisit> history = visitRepository.findRelevantClinicalHistory(
                patient.getId(), 999L, before, assignedDoctor.getId(), PageRequest.of(0, 20));

        assertEquals(List.of(secondAssigned.getId(), firstAssigned.getId()),
                history.stream().map(PatientVisit::getId).toList());
    }

    @Test
    void dashboardAggregatesPreserveDefinitionsAndDoctorScopeInOneQuery() {
        LocalDate today = LocalDate.now();
        Doctor doctor = saveDoctor("dashboard-doctor@example.test");
        Doctor otherDoctor = saveDoctor("dashboard-other@example.test");
        Doctor disabledDoctor = saveDoctor("dashboard-disabled@example.test");
        disabledDoctor.setEnabled(false);
        entityManager.flush();

        Patient patient = savePatient(doctor, "Dashboard Patient", "Female", "dash@example.test");
        Patient secondPatient = savePatient(doctor, "Second Patient", "Male", "second-dash@example.test");
        Patient otherPatient = savePatient(otherDoctor, "Other Patient", "Female", "other-dash@example.test");
        Patient assignedOnlyPatient = savePatientWithoutOwner(
                "Assigned Dashboard Patient", "Other", "assigned-dash@example.test");
        PatientVisit documentedVisit = saveDashboardVisit(
                patient, doctor, today, "Consultation", LocalDateTime.now().minusMinutes(1));
        saveDashboardVisit(secondPatient, null, today.minusDays(1), null, LocalDateTime.now().minusDays(1));
        PatientVisit assignedDocumentedVisit = saveDashboardVisit(
                assignedOnlyPatient, doctor, today, "Assigned consultation", LocalDateTime.now());
        saveDashboardVisit(assignedOnlyPatient, doctor, today.minusDays(1), null, LocalDateTime.now().minusDays(1));
        PatientVisit otherDoctorVisit = saveDashboardVisit(
                otherPatient, otherDoctor, today, "Other consultation", LocalDateTime.now().plusMinutes(1));
        saveFollowUp(documentedVisit, today);
        saveFollowUp(assignedDocumentedVisit, today);
        saveFollowUp(otherDoctorVisit, today);

        Object[] counts = visitRepository.findDashboardStats(doctor.getId(), today).get(0);

        assertEquals(3L, ((Number) counts[0]).longValue());
        assertEquals(2L, ((Number) counts[1]).longValue());
        assertEquals(2L, ((Number) counts[2]).longValue());
        assertEquals(2L, ((Number) counts[3]).longValue());
        assertEquals(3L, ((Number) counts[4]).longValue());
        assertEquals(2L, ((Number) counts[5]).longValue());
    }

    @Test
    void todayVisitProjectionUsesDoctorAssignmentsAndExactDateWithoutPatientDuplicates() {
        Doctor doctor = saveDoctor("today-visits@example.test");
        Doctor otherDoctor = saveDoctor("today-visits-other@example.test");
        LocalDate today = LocalDate.of(2026, 11, 13);
        Patient ownedPatient = savePatient(doctor, "Today Patient", "Female", "today@example.test");
        Patient assignedOnlyPatient = savePatientWithoutOwner(
                "Assigned Today Patient", "Male", "assigned-today@example.test");
        Patient otherPatient = savePatient(otherDoctor, "Other Patient", "Male", "other-today@example.test");
        PatientVisit expectedOwned = saveDashboardVisit(
                ownedPatient, doctor, today, "Checkup", LocalDateTime.of(2026, 11, 13, 10, 0));
        PatientVisit expectedAssignedOnly = saveDashboardVisit(
                assignedOnlyPatient, doctor, today, "Assigned checkup", LocalDateTime.of(2026, 11, 13, 11, 0));
        saveDashboardVisit(ownedPatient, null, today.minusDays(1), "Yesterday", LocalDateTime.of(2026, 11, 12, 10, 0));
        saveDashboardVisit(assignedOnlyPatient, otherDoctor, today, "Other doctor's visit",
                LocalDateTime.of(2026, 11, 13, 12, 0));
        saveDashboardVisit(otherPatient, otherDoctor, today, "Unrelated patient visit",
                LocalDateTime.of(2026, 11, 13, 13, 0));

        List<Object[]> rows = visitRepository.findVisitSummariesForDoctorOnDate(doctor.getId(), today);

        assertEquals(2, rows.size());
        assertEquals(expectedAssignedOnly.getId(), rows.get(0)[0]);
        assertEquals(assignedOnlyPatient.getId(), rows.get(0)[1]);
        assertEquals("Assigned Today Patient", rows.get(0)[2]);
        assertEquals(today, rows.get(0)[3]);
        assertEquals(expectedOwned.getId(), rows.get(1)[0]);
        assertEquals(ownedPatient.getId(), rows.get(1)[1]);
        assertEquals("Today Patient", rows.get(1)[2]);
    }
    @Test
    void doctorDirectoryProjectionReturnsPublicFieldsAndAccountStatusOnly() {
        Doctor doctor = saveDoctor("directory@example.test");
        List<com.gbkhealthcare.auth.DoctorDirectoryEntry> entries = doctorRepository.findAllDirectoryEntries();
        var entry = entries.stream().filter(item -> item.id().equals(doctor.getId())).findFirst().orElseThrow();
        assertEquals("Test Doctor", entry.fullName());
        assertEquals("directory@example.test", entry.email());
        assertEquals(true, entry.enabled());
    }
    private PatientVisit saveDashboardVisit(
            Patient patient,
            Doctor assignedDoctor,
            LocalDate date,
            String complaints,
            LocalDateTime createdAt) {
        PatientVisit visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setAssignedDoctor(assignedDoctor);
        visit.setDoctor(assignedDoctor == null ? patient.getDoctor() : assignedDoctor.getFullName());
        visit.setVisitDate(date);
        visit.setChiefComplaints(complaints);
        visit.setCreatedAt(createdAt);
        entityManager.persist(visit);
        entityManager.flush();
        return visit;
    }

    private void saveFollowUp(PatientVisit visit, LocalDate date) {
        PatientFollowUp followUp = new PatientFollowUp();
        followUp.setVisit(visit);
        followUp.setFollowUpDate(date);
        followUp.setStatus("SCHEDULED");
        entityManager.persist(followUp);
        entityManager.flush();
    }

    private Doctor saveDoctor(String email) {
        return saveDoctor(email, "Test Doctor");
    }

    private Doctor saveDoctor(String email, String fullName) {
        Doctor doctor = new Doctor();
        doctor.setFullName(fullName);
        doctor.setEmail(email);
        doctor.setPasswordHash("test-hash");
        doctor.setEnabled(true);
        entityManager.persist(doctor);
        entityManager.flush();
        return doctor;
    }

    private Patient savePatient(Doctor doctor, String name, String gender, String email) {
        return savePatient(doctor, name, gender, email, "9876543210");
    }

    private Patient savePatient(
            Doctor doctor, String name, String gender, String email, String phone) {
        Patient patient = new Patient();
        patient.setFullName(name);
        patient.setAge(40);
        patient.setGender(gender);
        patient.setVisitDate(LocalDate.of(2026, 1, 1));
        patient.setPhone(phone);
        patient.setEmail(email);
        patient.setDoctor(doctor.getFullName());
        patient.setDoctorAccount(doctor);
        entityManager.persist(patient);
        entityManager.flush();
        return patient;
    }

    private Patient savePatientWithoutOwner(String name, String gender, String email) {
        return savePatientWithoutOwner(name, gender, email, "9876543210");
    }

    private Patient savePatientWithoutOwner(
            String name, String gender, String email, String phone) {
        Patient patient = new Patient();
        patient.setFullName(name);
        patient.setAge(40);
        patient.setGender(gender);
        patient.setVisitDate(LocalDate.of(2026, 1, 1));
        patient.setPhone(phone);
        patient.setEmail(email);
        patient.setDoctor("Reception");
        entityManager.persist(patient);
        entityManager.flush();
        return patient;
    }

    private void saveVisit(Patient patient, int visitNumber, LocalDateTime createdAt) {
        PatientVisit visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setVisitNumber(visitNumber);
        visit.setCreatedAt(createdAt);
        entityManager.persist(visit);
        entityManager.flush();
    }

    private PatientVisit saveAssignedVisit(Patient patient, Doctor doctor, int visitNumber, LocalDateTime createdAt) {
        PatientVisit visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setAssignedDoctor(doctor);
        visit.setVisitNumber(visitNumber);
        visit.setVisitDate(createdAt.toLocalDate());
        visit.setCreatedAt(createdAt);
        entityManager.persist(visit);
        entityManager.flush();
        return visit;
    }

    private PatientVisit saveClinicalHistory(
            Patient patient,
            Doctor doctor,
            int visitNumber,
            LocalDateTime createdAt,
            String consultationStatus,
            LocalDateTime consultationSignedAt) {
        PatientVisit visit = saveAssignedVisit(patient, doctor, visitNumber, createdAt);
        visit.setDiagnosis("History diagnosis " + visitNumber);
        visit.setConsultationStatus(consultationStatus);
        visit.setConsultationSignedAt(consultationSignedAt);
        entityManager.flush();
        return visit;
    }
}



