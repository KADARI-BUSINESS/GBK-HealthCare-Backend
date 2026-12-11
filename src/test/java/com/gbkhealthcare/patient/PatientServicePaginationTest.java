package com.gbkhealthcare.patient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

class PatientServicePaginationTest {

    private PatientRepository patientRepository;
    private PatientService patientService;

    @BeforeEach
    void setUp() {
        patientRepository = mock(PatientRepository.class);
        patientService = new PatientService(patientRepository, mock(PatientVisitRepository.class),
                mock(DoctorActivityService.class));
    }

    @Test
    void appliesPageSizeAndCombinedFiltersForRepositoryPagination() {
        Patient patient = new Patient();
        patient.setId(25L);
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq("Ravi"), eq("Male"), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(patient),
                        PageRequest.of(1, 20), 45));

        PatientPageResponse result = patientService.findPageByDoctorAccountId(
                7L, 1, 20, " Ravi ", "Male");

        assertEquals(List.of(patient), result.content());
        assertEquals(45, result.totalElements());
        assertEquals(3, result.totalPages());
        assertEquals(20, result.size());
        assertEquals(1, result.number());
        assertFalse(result.first());
        assertFalse(result.last());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(patientRepository).findPageByDoctorAndFilters(
                eq(7L), eq("Ravi"), eq("Male"), eq(null), pageable.capture());
        assertEquals(1, pageable.getValue().getPageNumber());
        assertEquals(20, pageable.getValue().getPageSize());
        assertEquals(Sort.unsorted(), pageable.getValue().getSort());
    }

    @Test
    void firstPageReportsCorrectPageMetadata() {
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new Patient()), PageRequest.of(0, 10), 25));

        PatientPageResponse result = patientService.findPageByDoctorAccountId(
                7L, 0, 10, null, null);

        assertEquals(25, result.totalElements());
        assertEquals(3, result.totalPages());
        assertEquals(0, result.number());
        assertTrue(result.first());
        assertFalse(result.last());
    }

    @Test
    void supportsFiveRowsPerPageWithoutChangingDoctorScope() {
        Patient patient = patient(51L);
        PageRequest pageRequest = PageRequest.of(0, 5);
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), eq(pageRequest)))
                .thenReturn(new PageImpl<>(List.of(patient), pageRequest, 1));

        PatientPageResponse result = patientService.findPageByDoctorAccountId(
                7L, 0, 5, null, null);

        assertEquals(List.of(patient), result.content());
        assertEquals(5, result.size());
        assertEquals(1, result.totalElements());
        verify(patientRepository).findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), eq(pageRequest));
    }

    @Test
    void keepsAllCurrentPageRecordsAndDatabaseTotalIncludingNewRegistration() {
        Patient existingPatient = patient(40L);
        Patient anotherExistingPatient = patient(41L);
        Patient newlyRegisteredPatient = patient(164L);
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(existingPatient, anotherExistingPatient, newlyRegisteredPatient),
                        PageRequest.of(0, 10), 163));

        PatientPageResponse result = patientService.findPageByDoctorAccountId(
                7L, 0, 10, null, null);

        assertEquals(List.of(existingPatient, anotherExistingPatient, newlyRegisteredPatient), result.content());
        assertEquals(163, result.totalElements());
        assertEquals(17, result.totalPages());
        verify(patientRepository).findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), any(Pageable.class));
    }

    @Test
    void convertsBlankSearchAndGenderToNoFilters() {
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        PatientPageResponse result = patientService.findPageByDoctorAccountId(
                7L, 0, 10, "  ", "");

        assertEquals(0, result.totalElements());
        assertEquals(0, result.number());
        assertTrue(result.first());
        assertTrue(result.last());
        verify(patientRepository).findPageByDoctorAndFilters(
                eq(7L), eq(null), eq(null), eq(null), any(Pageable.class));
    }

    @Test
    void allGenderDoesNotRestrictAndNumericSearchIsAlsoAnExactPatientId() {
        when(patientRepository.findPageByDoctorAndFilters(
                eq(7L), eq("90269"), eq(null), eq(90269L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        patientService.findPageByDoctorAccountId(7L, 0, 10, " 90269 ", "All");

        verify(patientRepository).findPageByDoctorAndFilters(
                eq(7L), eq("90269"), eq(null), eq(90269L), any(Pageable.class));
    }

    @Test
    void findsPatientDetailUsingAuthenticatedDoctorsVisibilityScope() {
        Patient patient = patient(72L);
        when(patientRepository.findByIdVisibleToDoctor(72L, 7L))
                .thenReturn(Optional.of(patient));

        assertEquals(patient, patientService.findByIdForDoctor(72L, 7L));
        verify(patientRepository).findByIdVisibleToDoctor(72L, 7L);
    }

    @Test
    void hidesPatientDetailWhenDoctorNeitherOwnsNorHasAnAssignedVisit() {
        when(patientRepository.findByIdVisibleToDoctor(72L, 7L))
                .thenReturn(Optional.empty());

        assertThrows(PatientNotFoundException.class,
                () -> patientService.findByIdForDoctor(72L, 7L));
        verify(patientRepository).findByIdVisibleToDoctor(72L, 7L);
    }

    private static Patient patient(long id) {
        Patient patient = new Patient();
        patient.setId(id);
        return patient;
    }
}
