package com.gbkhealthcare.patient;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.DoctorRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
public class DoctorClinicalOrderService {
    private static final ZoneId CLINIC_ZONE=ZoneId.of("Asia/Kolkata");
    private final DoctorRepository doctors; private final DoctorQueueEntryRepository queue;
    private final PrescriptionRepository prescriptions; private final InvestigationOrderRepository investigations;
    private final ReferralOrderRepository referrals; private final ClinicalOrderAuditEventRepository audit;
    public DoctorClinicalOrderService(DoctorRepository doctors,DoctorQueueEntryRepository queue,PrescriptionRepository prescriptions,InvestigationOrderRepository investigations,ReferralOrderRepository referrals,ClinicalOrderAuditEventRepository audit){this.doctors=doctors;this.queue=queue;this.prescriptions=prescriptions;this.investigations=investigations;this.referrals=referrals;this.audit=audit;}
    @Transactional(readOnly = true)
    public List<PrescriptionResponse> prescriptions(Jwt jwt, Long queueId, boolean includeDiscarded) {
        Doctor d = doctor(jwt);
        DoctorQueueEntry q = assigned(queueId, d.getId());
        return prescriptions.findAllByPatientVisit_IdOrderByRevisionDesc(q.getPatientVisit().getId()).stream()
                // Older clients must never interpret a discarded draft as a signed prescription.
                .filter(p -> includeDiscarded || p.getStatus() != Prescription.State.DISCARDED)
                .map(p -> PrescriptionResponse.from(p, includeDiscarded && p.getDoctor().getId().equals(d.getId()))).toList();
    }
    @Transactional
    public PrescriptionResponse createPrescription(Jwt jwt, Long queueId, PrescriptionRequest r) {
        Doctor d = doctor(jwt);
        DoctorQueueEntry q = editable(queueId, d.getId());
        // The encounter lock serializes creates. Use a locking read so a concurrent
        // committed draft is visible even under repeatable-read isolation.
        List<Prescription> history = prescriptions.findAllForUpdateByVisitId(q.getPatientVisit().getId());
        if (history.stream().anyMatch(p -> p.getStatus() == Prescription.State.DRAFT)) {
            throw conflict("A prescription draft already exists for this visit. Reopen and edit the saved draft.");
        }
        int revision = history.stream().mapToInt(Prescription::getRevision).max().orElse(0) + 1;
        Prescription supersedes = validateReplacement(history, r.supersedesPrescriptionId(), d.getId());
        if (supersedes != null && revision <= supersedes.getRevision()) {
            throw conflict("Prescription revision is invalid.");
        }
        LocalDateTime at = now();
        Prescription p = new Prescription(q.getPatientVisit(), d, revision, supersedes, r.notes(), at);
        p.replaceItems(r.items().stream().map(PrescriptionItem::new).toList());
        p = prescriptions.save(p);
        event(d, q, "PRESCRIPTION", p.getId(),
                supersedes == null ? "PRESCRIPTION_DRAFT_CREATED" : "PRESCRIPTION_REPLACEMENT_CREATED", at);
        return PrescriptionResponse.from(p, true);
    }
    @Transactional public PrescriptionResponse updatePrescription(Jwt jwt,Long queueId,Long id,PrescriptionRequest r){Doctor d=doctor(jwt);DoctorQueueEntry q=editable(queueId,d.getId());Prescription p=prescriptions.findAllForUpdateByVisitId(q.getPatientVisit().getId()).stream().filter(x->id.equals(x.getId())&&x.getDoctor().getId().equals(d.getId())).findFirst().orElseThrow(()->notFound("Prescription not found."));if(p.getStatus()!=Prescription.State.DRAFT)throw conflict("Signed or discarded prescriptions are immutable.");verifyDraftToken(p, r.expectedToken());p.updateNotes(r.notes());p.replaceItems(List.of());prescriptions.flush();p.replaceItems(r.items().stream().map(PrescriptionItem::new).toList());p=prescriptions.save(p);event(d,q,"PRESCRIPTION",p.getId(),"PRESCRIPTION_DRAFT_UPDATED",now());return PrescriptionResponse.from(p, true);}
    @Transactional
    public PrescriptionResponse signPrescription(Jwt jwt, Long queueId, Long id, String expectedToken) {
        Doctor d = doctor(jwt);
        DoctorQueueEntry q = editable(queueId, d.getId());
        List<Prescription> history = prescriptions.findAllForUpdateByVisitId(q.getPatientVisit().getId());
        Prescription p = history.stream()
                .filter(x -> id.equals(x.getId()) && x.getDoctor().getId().equals(d.getId()))
                .findFirst().orElseThrow(() -> notFound("Prescription not found."));
        if (p.getStatus() != Prescription.State.DRAFT) throw conflict("Only draft prescriptions can be signed.");
        if (history.stream().filter(x -> x.getStatus() == Prescription.State.DRAFT).count() > 1) {
            throw conflict("Resolve multiple prescription drafts before signing.");
        }
        verifyDraftToken(p, expectedToken);
        Prescription previous = validateReplacement(history,
                p.getSupersedes() == null ? null : p.getSupersedes().getId(), d.getId());
        if (previous != null && p.getRevision() <= previous.getRevision()) {
            throw conflict("Replacement draft has an invalid revision.");
        }
        LocalDateTime at = now();
        try { p.sign(at); } catch (IllegalStateException ex) { throw conflict(ex.getMessage()); }
        p = prescriptions.save(p);
        event(d, q, "PRESCRIPTION", p.getId(), "PRESCRIPTION_SIGNED", at);
        if (previous != null) {
            event(d, q, "PRESCRIPTION", previous.getId(), "PRESCRIPTION_SUPERSEDED", at);
        }
        return PrescriptionResponse.from(p);
    }
    /** Separate signing is only for an already completed consultation's explicit replacement. */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public PrescriptionResponse signReplacement(Jwt jwt, Long queueId, Long id, String expectedToken) {
        Doctor doctor = doctor(jwt);
        DoctorQueueEntry entry = editable(queueId, doctor.getId());
        if (!"CONSULTATION_SIGNED".equals(entry.getStatus())
                || !"SIGNED".equals(entry.getPatientVisit().getConsultationStatus())) {
            throw conflict("Sign the prescription together with the consultation using Review & complete.");
        }
        return signPrescription(jwt, queueId, id, expectedToken);
    }

    /** Called only inside the atomic consultation transaction, with the encounter locked. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void signReviewedDraftForCompletion(Jwt jwt, Long queueId) {
        Doctor doctor = doctor(jwt);
        DoctorQueueEntry entry = editable(queueId, doctor.getId());
        if (!"IN_CONSULTATION".equals(entry.getStatus())) throw conflict("Only an active consultation can be completed.");
        List<Prescription> history = prescriptions.findAllForUpdateByVisitId(entry.getPatientVisit().getId());
        PrescriptionVersions.Result versions = PrescriptionVersions.resolve(history);
        if (versions.ambiguous()) throw conflict("Resolve ambiguous signed prescription history before completing.");
        if (versions.current() != null && !doctor.getId().equals(versions.current().getDoctor().getId()))
            throw conflict("The current signed prescription belongs to another doctor.");
        List<Prescription> drafts = history.stream().filter(p -> p.getStatus() == Prescription.State.DRAFT).toList();
        if (drafts.size() > 1) throw conflict("Resolve multiple prescription drafts before completing.");
        if (drafts.size() == 1) {
            Prescription draft = drafts.get(0);
            if (!doctor.getId().equals(draft.getDoctor().getId())) throw conflict("Prescription draft belongs to another doctor.");
            if (draft.getItems().isEmpty()) throw conflict("A prescription draft must contain at least one medicine.");
            signPrescription(jwt, queueId, draft.getId(), PrescriptionResponse.draftToken(draft));
        }
    }

    @Transactional
    public PrescriptionResponse discardPrescription(Jwt jwt, Long queueId, Long id, String expectedToken) {
        Doctor d = doctor(jwt);
        DoctorQueueEntry q = editable(queueId, d.getId());
        Prescription p = prescriptions.findAllForUpdateByVisitId(q.getPatientVisit().getId()).stream()
                .filter(x -> id.equals(x.getId()) && x.getDoctor().getId().equals(d.getId()))
                .findFirst().orElseThrow(() -> notFound("Prescription not found."));
        if (expectedToken == null || !expectedToken.matches("[0-9a-f]{64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A saved draft verification token is required.");
        }
        // Safe retry after a lost response: do not write another audit event.
        if (p.getStatus() == Prescription.State.DISCARDED) return PrescriptionResponse.from(p);
        if (p.getStatus() != Prescription.State.DRAFT) throw conflict("Only unsigned prescription drafts can be discarded.");
        if (!PrescriptionResponse.draftToken(p).equals(expectedToken)) {
            throw conflict("This draft changed. Reopen the visit and review its saved medicines before discarding.");
        }
        p.discard();
        p = prescriptions.save(p);
        event(d, q, "PRESCRIPTION", p.getId(), "PRESCRIPTION_DRAFT_DISCARDED", now());
        return PrescriptionResponse.from(p);
    }

    private Prescription validateReplacement(List<Prescription> history, Long expectedCurrentId, Long doctorId) {
        PrescriptionVersions.Result versions = PrescriptionVersions.resolve(history);
        if (versions.ambiguous()) {
            throw conflict("Signed prescription history is ambiguous. Review the records before creating or signing a prescription.");
        }
        Prescription current = versions.current();
        if (current == null && expectedCurrentId == null) return null;
        if (current == null || !current.getId().equals(expectedCurrentId)) {
            throw conflict("The current signed prescription changed or was not selected. Reopen this visit and create a replacement from the current version.");
        }
        if (!current.getDoctor().getId().equals(doctorId)) {
            throw conflict("The current signed prescription belongs to another doctor.");
        }
        return current;
    }

    private static void verifyDraftToken(Prescription draft, String expectedToken) {
        if (expectedToken == null || !expectedToken.matches("[0-9a-f]{64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A saved draft verification token is required. Reopen the visit.");
        }
        if (!PrescriptionResponse.draftToken(draft).equals(expectedToken)) {
            throw conflict("The saved draft changed. Reopen the visit and review the saved medicines before continuing.");
        }
    }

    @Transactional(readOnly=true) public List<InvestigationOrderResponse> investigations(Jwt jwt,Long queueId){Doctor d=doctor(jwt);DoctorQueueEntry q=assigned(queueId,d.getId());return investigations.findAllByPatientVisit_IdOrderByOrderedAtDesc(q.getPatientVisit().getId()).stream().map(InvestigationOrderResponse::from).toList();}
    @Transactional public InvestigationOrderResponse createInvestigation(Jwt jwt,Long queueId,InvestigationOrderRequest r){Doctor d=doctor(jwt);DoctorQueueEntry q=editable(queueId,d.getId());LocalDateTime at=now();InvestigationOrder o=investigations.save(new InvestigationOrder(q.getPatientVisit(),d,r.type(),r.name(),r.indication(),r.priority(),at));event(d,q,"INVESTIGATION",o.getId(),"INVESTIGATION_ORDERED",at);return InvestigationOrderResponse.from(o);}
    @Transactional public InvestigationOrderResponse investigationStatus(Jwt jwt,Long queueId,Long id,InvestigationStatusRequest r){Doctor d=doctor(jwt);DoctorQueueEntry q=editable(queueId,d.getId());InvestigationOrder o=investigations.findById(id).filter(x->x.getPatientVisit().getId().equals(q.getPatientVisit().getId())&&x.getDoctor().getId().equals(d.getId())).orElseThrow(()->notFound("Investigation order not found."));LocalDateTime at=now();try{o.changeStatus(r.status(),at);}catch(IllegalStateException ex){throw conflict(ex.getMessage());}o=investigations.save(o);event(d,q,"INVESTIGATION",o.getId(),"INVESTIGATION_STATUS_"+o.getStatus(),at);return InvestigationOrderResponse.from(o);}
    @Transactional(readOnly=true) public List<ReferralOrderResponse> referrals(Jwt jwt,Long queueId){Doctor d=doctor(jwt);DoctorQueueEntry q=assigned(queueId,d.getId());return referrals.findAllByPatientVisit_IdOrderByCreatedAtDesc(q.getPatientVisit().getId()).stream().map(ReferralOrderResponse::from).toList();}
    @Transactional public ReferralOrderResponse createReferral(Jwt jwt,Long queueId,ReferralOrderRequest r){Doctor d=doctor(jwt);DoctorQueueEntry q=editable(queueId,d.getId());LocalDateTime at=now();ReferralOrder o=referrals.save(new ReferralOrder(q.getPatientVisit(),d,r.specialty(),r.providerOrFacility(),r.clinicalReason(),r.priority(),r.instructions(),at));event(d,q,"REFERRAL",o.getId(),"REFERRAL_CREATED",at);return ReferralOrderResponse.from(o);}
    @Transactional public ReferralOrderResponse referralStatus(Jwt jwt,Long queueId,Long id,ReferralStatusRequest r){Doctor d=doctor(jwt);DoctorQueueEntry q=editable(queueId,d.getId());ReferralOrder o=referrals.findById(id).filter(x->x.getPatientVisit().getId().equals(q.getPatientVisit().getId())&&x.getDoctor().getId().equals(d.getId())).orElseThrow(()->notFound("Referral not found."));LocalDateTime at=now();try{o.changeStatus(r.status(),at);}catch(IllegalStateException ex){throw conflict(ex.getMessage());}o=referrals.save(o);event(d,q,"REFERRAL",o.getId(),"REFERRAL_STATUS_"+o.getStatus(),at);return ReferralOrderResponse.from(o);}
    private Doctor doctor(Jwt jwt){if(jwt==null||jwt.getSubject()==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Doctor authentication is required.");Long id=null;try{Object c=jwt.getClaims().get("doctorId");if(c instanceof Number n)id=new BigDecimal(n.toString()).longValueExact();}catch(RuntimeException ignored){}if(id==null||id<1)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"A valid Doctor identity is required.");return doctors.findById(id).filter(Doctor::isEnabled).filter(d->d.getApprovalStatus()==Doctor.ApprovalStatus.APPROVED).filter(d->d.getEmail().equalsIgnoreCase(jwt.getSubject())).orElseThrow(()->new ResponseStatusException(HttpStatus.FORBIDDEN,"Active approved Doctor account not found."));}
    private DoctorQueueEntry assigned(Long id,Long doctorId){return queue.findAssigned(id,doctorId).orElseThrow(()->notFound("Assigned Doctor encounter not found."));}
    private DoctorQueueEntry editable(Long id,Long doctorId){DoctorQueueEntry q=queue.findAssignedForUpdate(id,doctorId).orElseThrow(()->notFound("Assigned Doctor encounter not found."));if(!List.of("IN_CONSULTATION","ON_HOLD","CONSULTATION_SIGNED").contains(q.getStatus()))throw conflict("Orders are available after consultation starts.");return q;}
    private void event(Doctor d,DoctorQueueEntry q,String type,Long resource,String action,LocalDateTime at){audit.save(new ClinicalOrderAuditEvent(d.getId(),q.getPatientVisit().getId(),type,resource,action,at));}
    private static LocalDateTime now(){return LocalDateTime.now(CLINIC_ZONE);} private static ResponseStatusException conflict(String m){return new ResponseStatusException(HttpStatus.CONFLICT,m);} private static ResponseStatusException notFound(String m){return new ResponseStatusException(HttpStatus.NOT_FOUND,m);}
}
