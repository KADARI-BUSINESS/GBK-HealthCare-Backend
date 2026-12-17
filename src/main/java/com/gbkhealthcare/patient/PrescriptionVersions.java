package com.gbkhealthcare.patient;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Derives the active signed version without mutating any signed clinical record. */
final class PrescriptionVersions {
    private PrescriptionVersions() {}

    record Result(Prescription current, boolean ambiguous) {}

    static Result resolve(List<Prescription> history) {
        List<Prescription> signed = history.stream()
                .filter(p -> p.getStatus() == Prescription.State.SIGNED)
                .sorted(Comparator.comparingInt(Prescription::getRevision)).toList();
        Prescription previous = null;
        for (Prescription p : signed) {
            Prescription parent = p.getSupersedes();
            if (p.getId() == null || p.getSignedAt() == null || p.getRevision() < 1
                    || (previous == null ? parent != null :
                        parent == null || !Objects.equals(parent.getId(), previous.getId())
                        || p.getRevision() <= previous.getRevision()
                        || !Objects.equals(p.getDoctor().getId(), previous.getDoctor().getId())
                        || !Objects.equals(p.getPatientVisit().getId(), previous.getPatientVisit().getId()))) {
                return new Result(null, true);
            }
            previous = p;
        }
        return new Result(previous, false);
    }
}
