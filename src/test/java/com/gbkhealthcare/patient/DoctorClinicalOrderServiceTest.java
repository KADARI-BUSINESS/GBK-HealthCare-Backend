package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DoctorClinicalOrderServiceTest {
    DoctorRepository doctors; DoctorQueueEntryRepository queue; PrescriptionRepository prescriptions;
    InvestigationOrderRepository investigations; ReferralOrderRepository referrals; ClinicalOrderAuditEventRepository audit;
    DoctorClinicalOrderService service; Doctor doctor; DoctorQueueEntry assigned; PatientVisit visit; Jwt jwt;
    @BeforeEach void setup(){
        doctors=mock(DoctorRepository.class);queue=mock(DoctorQueueEntryRepository.class);prescriptions=mock(PrescriptionRepository.class);investigations=mock(InvestigationOrderRepository.class);referrals=mock(ReferralOrderRepository.class);audit=mock(ClinicalOrderAuditEventRepository.class);
        service=new DoctorClinicalOrderService(doctors,queue,prescriptions,investigations,referrals,audit);
        doctor=new Doctor();doctor.setId(9L);doctor.setEmail("doc@example.test");doctor.setEnabled(true);doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        visit=mock(PatientVisit.class);when(visit.getId()).thenReturn(44L);assigned=mock(DoctorQueueEntry.class);when(assigned.getPatientVisit()).thenReturn(visit);when(assigned.getStatus()).thenReturn("IN_CONSULTATION");
        when(doctors.findById(9L)).thenReturn(Optional.of(doctor));when(queue.findAssignedForUpdate(3L,9L)).thenReturn(Optional.of(assigned));when(queue.findAssigned(3L,9L)).thenReturn(Optional.of(assigned));
        jwt=Jwt.withTokenValue("opaque").header("alg","none").subject("doc@example.test").claim("doctorId",9L).build();
    }
    private PrescriptionRequest rx(){return new PrescriptionRequest("Take with food",List.of(new PrescriptionItemRequest("Medicine A","500 mg","Oral","Twice daily","5 days",new BigDecimal("10"),"After meals",LocalDate.now()),new PrescriptionItemRequest("Medicine B","10 mg","Oral","Once daily","3 days",new BigDecimal("3"),null,LocalDate.now())),null);}
    @Test void createsMultiItemDraftWithStableZeroBasedOrderAndAudits(){when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of());when(prescriptions.save(any())).thenAnswer(i->i.getArgument(0));PrescriptionResponse result=service.createPrescription(jwt,3L,rx());assertEquals(1,result.revision());assertEquals("DRAFT",result.status().name());assertEquals(2,result.items().size());assertEquals(List.of("Medicine A","Medicine B"),result.items().stream().map(PrescriptionItemResponse::medicineName).toList());ArgumentCaptor<Prescription> saved=ArgumentCaptor.forClass(Prescription.class);verify(prescriptions).save(saved.capture());assertEquals(List.of(0,1),saved.getValue().getItems().stream().map(PrescriptionItem::getItemOrder).toList());verify(audit).save(any(ClinicalOrderAuditEvent.class));}
    @Test void createsSingleItemDraftAtOrderZero(){when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of());when(prescriptions.save(any())).thenAnswer(i->i.getArgument(0));PrescriptionRequest single=new PrescriptionRequest(null,List.of(rx().items().get(0)),null);PrescriptionResponse result=service.createPrescription(jwt,3L,single);assertEquals(1,result.items().size());ArgumentCaptor<Prescription> saved=ArgumentCaptor.forClass(Prescription.class);verify(prescriptions).save(saved.capture());assertEquals(0,saved.getValue().getItems().get(0).getItemOrder());}
    @Test void deniesDoctorWhoseEncounterIsNotAssigned(){when(queue.findAssignedForUpdate(3L,9L)).thenReturn(Optional.empty());assertThrows(ResponseStatusException.class,()->service.createPrescription(jwt,3L,rx()));verifyNoInteractions(prescriptions);}
    @Test void printablePrescriptionIncludesAssociatedDoctorsCurrentProfile() {
        doctor.setFullName("Synthetic doctor");
        doctor.setMedicalRegistrationNumber("DEMO-123");
        Prescription p = new Prescription(visit, doctor, 1, null, "note", LocalDateTime.now());
        p.sign(LocalDateTime.now());
        PrescriptionResponse response = PrescriptionResponse.from(p);
        assertEquals(doctor.getId(), response.doctorId());
        assertEquals("Synthetic doctor", response.doctorFullName());
        assertEquals("DEMO-123", response.doctorMedicalRegistrationNumber());
        assertNull(response.discardToken());
    }

    @Test void signedPrescriptionIsImmutable(){Prescription signed=new Prescription(visit,doctor,1,null,"note",LocalDateTime.now());signed.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());signed.sign(LocalDateTime.now());org.springframework.test.util.ReflectionTestUtils.setField(signed, "id", 8L);when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(signed));assertThrows(ResponseStatusException.class,()->service.updatePrescription(jwt,3L,8L,rx()));verify(prescriptions,never()).save(any());}
    @Test void signingDraftMakesItImmutableAndAudits(){Prescription draft=new Prescription(visit,doctor,1,null,"note",LocalDateTime.now());draft.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());org.springframework.test.util.ReflectionTestUtils.setField(draft, "id", 8L);when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));when(prescriptions.save(any())).thenAnswer(i->i.getArgument(0));PrescriptionResponse result=service.signPrescription(jwt,3L,8L,PrescriptionResponse.draftToken(draft));assertEquals(Prescription.State.SIGNED,result.status());assertNotNull(result.signedAt());verify(audit).save(argThat(e->e.getActionType().equals("PRESCRIPTION_SIGNED")));assertThrows(IllegalStateException.class,()->draft.updateNotes("change"));}
    @Test void refusesSecondDraftBeforeSaveOrAudit() {
        Prescription draft = new Prescription(visit, doctor, 1, null, "original", LocalDateTime.now());
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        var error = assertThrows(ResponseStatusException.class, () -> service.createPrescription(jwt, 3L, rx()));
        assertEquals(409, error.getStatusCode().value());
        assertEquals("original", draft.getNotes());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
        var order = inOrder(queue, prescriptions);
        order.verify(queue).findAssignedForUpdate(3L, 9L);
        order.verify(prescriptions).findAllForUpdateByVisitId(44L);
    }

    @Test void nextRevisionPreservesSignedHistory() {
        Prescription signed = new Prescription(visit, doctor, 4, null, "original", LocalDateTime.now());
        signed.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());
        signed.sign(LocalDateTime.now());
        org.springframework.test.util.ReflectionTestUtils.setField(signed, "id", 8L);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(signed));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        PrescriptionRequest replacement = new PrescriptionRequest("replacement", rx().items(), 8L);
        PrescriptionResponse result = service.createPrescription(jwt, 3L, replacement);
        assertEquals(5, result.revision());
        assertEquals(8L, result.supersedesPrescriptionId());
        assertEquals(Prescription.State.DRAFT, result.status());
        assertEquals(Prescription.State.SIGNED, signed.getStatus());
        assertEquals("original", signed.getNotes());
        assertEquals(2, signed.getItems().size());
    }

    @Test void updatesSameDraftAndFlushesOldItemPositionsBeforeReplacing() {
        Prescription draft = new Prescription(visit, doctor, 1, null, "original", LocalDateTime.now());
        org.springframework.test.util.ReflectionTestUtils.setField(draft, "id", 8L);
        draft.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        doAnswer(i -> { assertTrue(draft.getItems().isEmpty()); return null; }).when(prescriptions).flush();
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        PrescriptionResponse result = service.updatePrescription(jwt, 3L, 8L, updateRequest(draft));
        assertEquals(8L, result.id());
        assertEquals(1, result.revision());
        assertEquals(2, result.items().size());
        verify(prescriptions).flush();
        verify(prescriptions).save(same(draft));
    }

    @Test void refusesSigningWhenLegacyDuplicateDraftsExist() {
        Prescription first = new Prescription(visit, doctor, 1, null, "first", LocalDateTime.now());
        Prescription second = new Prescription(visit, doctor, 2, null, "second", LocalDateTime.now());
        org.springframework.test.util.ReflectionTestUtils.setField(first, "id", 8L);
        org.springframework.test.util.ReflectionTestUtils.setField(second, "id", 9L);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(second, first));
        var error = assertThrows(ResponseStatusException.class, () -> service.signPrescription(jwt, 3L, 8L, null));
        assertEquals(409, error.getStatusCode().value());
        assertEquals(Prescription.State.DRAFT, first.getStatus());
        assertEquals(Prescription.State.DRAFT, second.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void cannotUpdatePrescriptionOutsideAssignedVisit() {
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of());
        var error = assertThrows(ResponseStatusException.class, () -> service.updatePrescription(jwt, 3L, 99L, rx()));
        assertEquals(404, error.getStatusCode().value());
        verify(prescriptions, never()).flush();
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    private Prescription discardFixture(int revision, long id) {
        Prescription draft = new Prescription(visit, doctor, revision, null, "original", LocalDateTime.now());
        draft.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());
        org.springframework.test.util.ReflectionTestUtils.setField(draft, "id", id);
        return draft;
    }

    @Test void discardRetainsMedicinesAndAuditAndIsIdempotent() {
        Prescription draft = discardFixture(1, 8L);
        String token = PrescriptionResponse.draftToken(draft);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        var result = service.discardPrescription(jwt, 3L, 8L, token);
        assertEquals(Prescription.State.DISCARDED, result.status());
        assertNull(result.signedAt());
        assertNull(result.discardToken());
        assertEquals(2, result.items().size());
        assertEquals("original", result.notes());
        assertEquals(Prescription.State.DISCARDED, service.discardPrescription(jwt, 3L, 8L, token).status());
        verify(prescriptions, times(1)).save(same(draft));
        verify(audit, times(1)).save(argThat(e -> e.getActionType().equals("PRESCRIPTION_DRAFT_DISCARDED")
                && e.getDoctorId().equals(9L) && e.getPatientVisitId().equals(44L) && e.getResourceId().equals(8L)));
        assertThrows(IllegalStateException.class, () -> draft.sign(LocalDateTime.now()));
        assertThrows(IllegalStateException.class, () -> draft.updateNotes("modified"));
        assertThrows(ResponseStatusException.class, () -> service.signPrescription(jwt, 3L, 8L, null));
        assertThrows(ResponseStatusException.class, () -> service.updatePrescription(jwt, 3L, 8L, rx()));
        verify(prescriptions, times(1)).save(any());
    }

    @Test void staleSnapshotCannotDiscardNewerDraft() {
        Prescription draft = discardFixture(1, 8L);
        String stale = PrescriptionResponse.draftToken(draft);
        draft.updateNotes("another tab saved a change");
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        var error = assertThrows(ResponseStatusException.class, () -> service.discardPrescription(jwt, 3L, 8L, stale));
        assertEquals(409, error.getStatusCode().value());
        assertEquals(Prescription.State.DRAFT, draft.getStatus());
        assertEquals("another tab saved a change", draft.getNotes());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void cannotDiscardSignedPrescriptionOrOtherEncounter() {
        Prescription signed = discardFixture(1, 8L);
        signed.sign(LocalDateTime.now());
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(signed));
        assertEquals(409, assertThrows(ResponseStatusException.class,
                () -> service.discardPrescription(jwt, 3L, 8L, PrescriptionResponse.draftToken(signed))).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> service.discardPrescription(jwt, 3L, 99L, PrescriptionResponse.draftToken(signed))).getStatusCode().value());
        assertEquals(Prescription.State.SIGNED, signed.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void discardedDraftDoesNotBlockNewRevision() {
        Prescription discarded = discardFixture(2, 8L);
        discarded.discard();
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(discarded));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        var result = service.createPrescription(jwt, 3L, rx());
        assertEquals(3, result.revision());
        assertEquals(Prescription.State.DRAFT, result.status());
        assertNotNull(result.discardToken());
    }

    @Test void discardingOneLegacyDraftLeavesOtherDraftSignable() {
        Prescription keep = discardFixture(1, 7L);
        Prescription drop = discardFixture(2, 8L);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(drop, keep));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        service.discardPrescription(jwt, 3L, 8L, PrescriptionResponse.draftToken(drop));
        assertEquals(Prescription.State.DRAFT, keep.getStatus());
        assertEquals(Prescription.State.SIGNED, service.signPrescription(jwt, 3L, 7L, PrescriptionResponse.draftToken(keep)).status());
        assertEquals(Prescription.State.DISCARDED, drop.getStatus());
    }

    @Test void otherDoctorCannotDiscardDraftInVisit() {
        Doctor other = new Doctor();
        other.setId(10L);
        Prescription draft = new Prescription(visit, other, 1, null, "original", LocalDateTime.now());
        org.springframework.test.util.ReflectionTestUtils.setField(draft, "id", 8L);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> service.discardPrescription(jwt, 3L, 8L, PrescriptionResponse.draftToken(draft))).getStatusCode().value());
        assertEquals(Prescription.State.DRAFT, draft.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void oldClientsDoNotReceiveDiscardedDraftsAndNewClientsCanReviewAuditHistory() {
        Prescription draft = discardFixture(2, 8L);
        Prescription discarded = discardFixture(1, 7L);
        discarded.discard();
        when(prescriptions.findAllByPatientVisit_IdOrderByRevisionDesc(44L)).thenReturn(List.of(draft, discarded));
        var legacy = service.prescriptions(jwt, 3L, false);
        assertEquals(1, legacy.size());
        assertNull(legacy.get(0).discardToken());
        var current = service.prescriptions(jwt, 3L, true);
        assertEquals(2, current.size());
        assertNotNull(current.get(0).discardToken());
        assertEquals(Prescription.State.DISCARDED, current.get(1).status());
        assertNull(current.get(1).discardToken());
    }

    @Test void createsInvestigationWithoutAssumingResultAndAudits(){when(investigations.save(any())).thenAnswer(i->i.getArgument(0));InvestigationOrderResponse result=service.createInvestigation(jwt,3L,new InvestigationOrderRequest(InvestigationOrder.Type.LAB,"CBC","Fever",InvestigationOrder.Priority.URGENT));assertEquals(InvestigationOrder.Status.ORDERED,result.status());verify(audit).save(any(ClinicalOrderAuditEvent.class));}
    @Test void createsReferralAndAudits(){when(referrals.save(any())).thenAnswer(i->i.getArgument(0));ReferralOrderResponse result=service.createReferral(jwt,3L,new ReferralOrderRequest("Cardiology",null,"Chest discomfort",ReferralOrder.Priority.URGENT,"Review within 24 hours"));assertEquals(ReferralOrder.Status.CREATED,result.status());verify(audit).save(any(ClinicalOrderAuditEvent.class));}

    private PrescriptionRequest updateRequest(Prescription draft) {
        return new PrescriptionRequest(rx().notes(), rx().items(), null, PrescriptionResponse.draftToken(draft));
    }

    private Prescription version(int revision, long id, Prescription parent, boolean sign) {
        Prescription p = new Prescription(visit, doctor, revision, parent, "version " + revision, LocalDateTime.now());
        p.replaceItems(rx().items().stream().map(PrescriptionItem::new).toList());
        org.springframework.test.util.ReflectionTestUtils.setField(p, "id", id);
        if (sign) p.sign(LocalDateTime.now());
        return p;
    }

    @Test void replacementOnlyBecomesCurrentWhenSignedAndAuditsSupersession() {
        Prescription original = version(1, 8L, null, true);
        Prescription replacement = version(3, 10L, original, false);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(replacement, original));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        assertSame(original, PrescriptionVersions.resolve(List.of(original, replacement)).current());
        var result = service.signPrescription(jwt, 3L, 10L, PrescriptionResponse.draftToken(replacement));
        assertEquals(Prescription.State.SIGNED, result.status());
        assertSame(replacement, PrescriptionVersions.resolve(List.of(original, replacement)).current());
        assertEquals(Prescription.State.SIGNED, original.getStatus());
        assertEquals("version 1", original.getNotes());
        assertEquals(2, original.getItems().size());
        verify(prescriptions, never()).save(same(original));
        verify(audit).save(argThat(e -> e.getActionType().equals("PRESCRIPTION_SIGNED") && e.getResourceId().equals(10L)));
        verify(audit).save(argThat(e -> e.getActionType().equals("PRESCRIPTION_SUPERSEDED") && e.getResourceId().equals(8L)));
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.signPrescription(jwt, 3L, 10L, null)).getStatusCode().value());
        verify(audit, times(2)).save(any());
    }

    @Test void discardingReplacementDoesNotSupersedeCurrentVersion() {
        Prescription original = version(1, 8L, null, true);
        Prescription replacement = version(2, 9L, original, false);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(replacement, original));
        when(prescriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        service.discardPrescription(jwt, 3L, 9L, PrescriptionResponse.draftToken(replacement));
        assertSame(original, PrescriptionVersions.resolve(List.of(replacement, original)).current());
        assertEquals(Prescription.State.DISCARDED, replacement.getStatus());
        verify(audit, never()).save(argThat(e -> e.getActionType().equals("PRESCRIPTION_SUPERSEDED")));
    }

    @Test void refusesCreatingFromHistoricalOrMissingBase() {
        Prescription first = version(1, 8L, null, true);
        Prescription current = version(2, 9L, first, true);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(current, first));
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.createPrescription(jwt, 3L, new PrescriptionRequest(null, rx().items(), 8L))).getStatusCode().value());
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.createPrescription(jwt, 3L, rx())).getStatusCode().value());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void refusesAmbiguousLegacySignedHistoryAndStaleReplacement() {
        Prescription first = version(1, 8L, null, true);
        Prescription orphan = version(2, 9L, null, true);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(orphan, first));
        assertTrue(PrescriptionVersions.resolve(List.of(first, orphan)).ambiguous());
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.createPrescription(jwt, 3L, new PrescriptionRequest(null, rx().items(), 9L))).getStatusCode().value());
        Prescription current = version(2, 10L, first, true);
        Prescription stale = version(3, 11L, first, false);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(stale, current, first));
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.signPrescription(jwt, 3L, 11L, PrescriptionResponse.draftToken(stale))).getStatusCode().value());
        assertEquals(Prescription.State.DRAFT, stale.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void staleDraftTokenCannotUpdateOrSign() {
        Prescription draft = version(1, 8L, null, false);
        String token = PrescriptionResponse.draftToken(draft);
        draft.updateNotes("newer saved contents");
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.updatePrescription(jwt, 3L, 8L, new PrescriptionRequest(null, rx().items(), null, token))).getStatusCode().value());
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.signPrescription(jwt, 3L, 8L, token)).getStatusCode().value());
        assertEquals("newer saved contents", draft.getNotes());
        assertEquals(Prescription.State.DRAFT, draft.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }
    @Test void ambiguousSignedHistoryBlocksSigningAndLeavesAllRecordsUnchanged() {
        Prescription first = version(1, 8L, null, true);
        Prescription second = version(2, 9L, null, true);
        Prescription draft = version(3, 10L, second, false);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft, second, first));
        assertEquals(409, assertThrows(ResponseStatusException.class, () ->
            service.signPrescription(jwt, 3L, 10L, PrescriptionResponse.draftToken(draft))).getStatusCode().value());
        assertEquals(Prescription.State.DRAFT, draft.getStatus());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test void missingDraftTokenBlocksUpdateAndSign() {
        Prescription draft = version(1, 8L, null, false);
        when(prescriptions.findAllForUpdateByVisitId(44L)).thenReturn(List.of(draft));
        assertEquals(400, assertThrows(ResponseStatusException.class, () ->
            service.updatePrescription(jwt, 3L, 8L, rx())).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class, () ->
            service.signPrescription(jwt, 3L, 8L, null)).getStatusCode().value());
        verify(prescriptions, never()).save(any());
        verifyNoInteractions(audit);
    }
}
