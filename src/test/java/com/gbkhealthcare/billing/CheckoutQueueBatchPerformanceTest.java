package com.gbkhealthcare.billing;

import com.gbkhealthcare.auth.Doctor;
import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import com.gbkhealthcare.patient.Patient;
import com.gbkhealthcare.patient.PatientVisit;
import com.gbkhealthcare.patient.PatientVisitRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Isolated synthetic H2 data. Query counts, not machine-dependent latency thresholds. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:checkout-batch-performance;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(BillingService.class)
class CheckoutQueueBatchPerformanceTest {
    @Autowired BillingService billing;
    @Autowired EntityManager em;
    @Autowired PatientVisitRepository visits;
    @Autowired BillingInvoiceRepository invoices;
    @Autowired BillingPaymentRepository payments;
    @Autowired BillingRefundRepository refunds;
    @Autowired BillingAdjustmentRepository adjustments;
    @MockBean StaffAccessService staffAccess;

    private final Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("checkout@example.test").build();
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 18, 9, 0);

    @BeforeEach
    void authorizeCheckout() {
        StaffAccount actor = mock(StaffAccount.class);
        when(actor.getId()).thenReturn(12L);
        when(staffAccess.requireRole(any(), eq(StaffRole.CHECKOUT))).thenReturn(actor);
    }

    @Test
    void emptyQueueUsesOnlyVisitQuery() {
        Statistics stats = beginMeasurement();
        assertTrue(billing.checkoutQueue(jwt).isEmpty());
        assertEquals(1, stats.getPrepareStatementCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 100, 500})
    void returnsAllPendingVisitsWithExactFinancialTotalsAndBoundedQueries(int size) {
        Doctor doctor = new Doctor();
        doctor.setFullName("Synthetic Queue Doctor");
        doctor.setEmail("batch-" + size + "@example.test");
        doctor.setPasswordHash("test-only");
        doctor.setEnabled(true);
        doctor.setApprovalStatus(Doctor.ApprovalStatus.APPROVED);
        em.persist(doctor);

        List<Expected> expected = new ArrayList<>();
        for (int n = 0; n < size; n++) {
            PatientVisit visit = visit(n, doctor, "SIGNED", "PENDING");
            int kind = n % 5;
            BillingInvoice active = null;
            if (kind == 0 || kind == 3) {
                BillingInvoice voided = invoice(visit, n, "VOID");
                voided.voidDraft();
                em.persist(voided);
            }
            if (kind != 0) {
                active = invoice(visit, n, "ACTIVE");
                if (kind != 1) active.issue();
                em.persist(active);
                if (kind == 2) {
                    BillingPayment first = payment(active, n, "A", "30.00");
                    BillingPayment second = payment(active, n, "B", "20.00");
                    refund(first, "5.00");
                    refund(second, "2.00");
                    adjustment(active, "10.00");
                    adjustment(active, "-3.00");
                    active.updateBalances(money("43.00"), money("7.00"), AT);
                } else if (kind == 3) {
                    payment(active, n, "A", "60.00");
                    payment(active, n, "B", "40.00");
                    active.updateBalances(money("100.00"), BigDecimal.ZERO, AT);
                } else if (kind == 4) {
                    adjustment(active, "-10.00");
                    active.updateBalances(BigDecimal.ZERO, money("-10.00"), AT);
                }
            }
            expected.add(new Expected(visit.getId(), visit.getPatient().getId(), visit.getPatient().getFullName(),
                    visit.getPatient().getPhone(), n % 2 == 0 ? doctor.getFullName() : "Synthetic legacy Doctor",
                    active == null ? null : active.getId(), active == null ? null : active.getInvoiceNumber(), kind));
        }

        // Do not return completed checkout, nor an unfinished consultation.
        visit(size, doctor, "SIGNED", "COMPLETE");
        visit(size + 1, doctor, "DRAFT", "PENDING");

        Statistics stats = beginMeasurement();
        long start = System.nanoTime();
        List<CheckoutQueueItemResponse> actual = billing.checkoutQueue(jwt);
        long statements = stats.getPrepareStatementCount();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        int batches = (size + BillingService.CHECKOUT_READ_BATCH_SIZE - 1) / BillingService.CHECKOUT_READ_BATCH_SIZE;
        long maximum = 1L + 3L * batches;
        System.out.printf("Checkout queue: %d visits; batched %d SQL statements (budget %d); %d ms in local H2%n",
                size, statements, maximum, elapsedMs);

        assertEquals(size, actual.size(), "No pending encounter may be hidden by batching.");
        assertTrue(statements <= maximum,
                "Queue reads exceeded one visit query plus three per batch: " + statements);
        for (int i = 0; i < size; i++) {
            Expected e = expected.get(i);
            CheckoutQueueItemResponse row = actual.get(i);
            assertEquals(e.visitId(), row.patientVisitId(), "Preserve visit creation order.");
            assertEquals(e.patientId(), row.patientId());
            assertEquals(e.name(), row.patientName());
            assertEquals(e.mobile(), row.patientMobile());
            assertEquals(e.doctor(), row.assignedDoctorName());
            assertEquals(AT.toLocalDate(), row.visitDate());
            assertNotNull(row.consultationSignedAt());
            assertEquals("SIGNED", row.consultationStatus());
            assertEquals("PENDING", row.checkoutStatus());
            assertEquals(e.invoiceId(), row.invoiceId());
            assertEquals(e.invoiceNumber(), row.invoiceNumber());
            switch (e.kind()) {
                case 0 -> {
                    assertNull(row.invoiceStatus());
                    assertMoney("0", row.invoiceTotal());
                    assertMoney("0", row.amountPaid());
                    assertMoney("0", row.refundedAmount());
                    assertMoney("0", row.adjustmentAmount());
                    assertMoney("0", row.outstandingBalance());
                    assertEquals(List.of("An invoice must be created and issued."), row.checkoutBlockers());
                }
                case 1 -> {
                    assertEquals("DRAFT", row.invoiceStatus());
                    assertMoney("100", row.invoiceTotal());
                    assertMoney("0", row.amountPaid());
                    assertMoney("0", row.refundedAmount());
                    assertMoney("0", row.adjustmentAmount());
                    assertMoney("100", row.outstandingBalance());
                    assertEquals(List.of("Invoice must be issued.", "Outstanding balance must be zero."), row.checkoutBlockers());
                }
                case 2 -> {
                    assertEquals("PARTIALLY_PAID", row.invoiceStatus());
                    assertMoney("107", row.invoiceTotal());
                    assertMoney("43", row.amountPaid());
                    assertMoney("7", row.refundedAmount());
                    assertMoney("7", row.adjustmentAmount());
                    assertMoney("64", row.outstandingBalance());
                    assertEquals(List.of("Outstanding balance must be zero."), row.checkoutBlockers());
                }
                case 3 -> {
                    assertEquals("PAID", row.invoiceStatus());
                    assertMoney("100", row.invoiceTotal());
                    assertMoney("100", row.amountPaid());
                    assertMoney("0", row.refundedAmount());
                    assertMoney("0", row.adjustmentAmount());
                    assertMoney("0", row.outstandingBalance());
                    assertTrue(row.checkoutBlockers().isEmpty());
                }
                case 4 -> {
                    assertEquals("ISSUED", row.invoiceStatus());
                    assertMoney("90", row.invoiceTotal());
                    assertMoney("0", row.amountPaid());
                    assertMoney("0", row.refundedAmount());
                    assertMoney("-10", row.adjustmentAmount());
                    assertMoney("90", row.outstandingBalance());
                    assertEquals(List.of("Outstanding balance must be zero."), row.checkoutBlockers());
                }
                default -> fail("Unexpected fixture type");
            }
            assertEquals(e.kind() == 3, row.checkoutReady());
        }

        // Run the original per-visit enrichment pattern against identical data, with an empty persistence
        // context again. Compare real SQL statement counts rather than guessing from elapsed time.
        beginMeasurement();
        long legacyStart = System.nanoTime();
        var legacyVisits = visits.findAllByConsultationStatusAndCheckoutStatusOrderByCreatedAtAsc("SIGNED", "PENDING");
        for (int i = 0; i < legacyVisits.size(); i++) {
            var v = legacyVisits.get(i);
            var invoice = invoices.findFirstByPatientVisit_IdAndStatusNot(v.getId(), BillingInvoice.Status.VOID).orElse(null);
            BigDecimal refunded = BigDecimal.ZERO, adjusted = BigDecimal.ZERO;
            if (invoice != null) {
                for (var payment : payments.findAllByInvoice_IdOrderByPaidAtAsc(invoice.getId())) {
                    refunded = refunded.add(refunds.findAllByPayment_IdOrderByRefundedAtAsc(payment.getId())
                            .stream().map(BillingRefund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
                }
                adjusted = adjustments.findAllByInvoice_IdOrderByCreatedAtAsc(invoice.getId()).stream()
                        .map(BillingAdjustment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            var row = actual.get(i);
            assertEquals(v.getId(), row.patientVisitId());
            assertEquals(invoice == null ? null : invoice.getId(), row.invoiceId());
            assertMoney(refunded.toPlainString(), row.refundedAmount());
            assertMoney(adjusted.toPlainString(), row.adjustmentAmount());
        }
        long legacyStatements = stats.getPrepareStatementCount();
        long legacyMs = (System.nanoTime() - legacyStart) / 1_000_000;
        System.out.printf("Checkout queue: %d visits; legacy %d SQL statements, %d ms; batched %d statements, %d ms%n",
                size, legacyStatements, legacyMs, statements, elapsedMs);
        assertEquals(size, legacyVisits.size());
        assertTrue(statements < legacyStatements, "Batch query count must improve on legacy reads.");
    }

    private record Expected(Long visitId, Long patientId, String name, String mobile, String doctor,
                            Long invoiceId, String invoiceNumber, int kind) {}

    private Statistics beginMeasurement() {
        em.flush();
        em.clear();
        Statistics stats = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        assertTrue(stats.isStatisticsEnabled());
        stats.clear();
        return stats;
    }

    private PatientVisit visit(int n, Doctor doctor, String sign, String checkout) {
        Patient patient = new Patient();
        patient.setFullName("Synthetic queue patient " + n);
        patient.setAge(40);
        patient.setGender("Other");
        patient.setVisitDate(AT.toLocalDate());
        patient.setPhone(String.format(Locale.ROOT, "90000%05d", n));
        patient.setDoctor("Synthetic legacy Doctor");
        patient.setDoctorAccount(doctor);
        em.persist(patient);
        PatientVisit visit = new PatientVisit();
        visit.setPatient(patient);
        visit.setVisitDate(AT.toLocalDate());
        visit.setCreatedAt(AT.plusSeconds(n));
        visit.setVisitNumber(1);
        visit.setDoctor("Synthetic legacy Doctor");
        if (n % 2 == 0) visit.setAssignedDoctor(doctor);
        visit.setConsultationStatus(sign);
        visit.setConsultationSignedAt("SIGNED".equals(sign) ? AT.plusSeconds(n) : null);
        visit.setEncounterStatus("SIGNED".equals(sign) ? "CONSULTATION_SIGNED" : "IN_CONSULTATION");
        visit.setCheckoutStatus(checkout);
        em.persist(visit);
        return visit;
    }

    private BillingInvoice invoice(PatientVisit visit, int n, String type) {
        return new BillingInvoice(visit, "PERF-" + n + "-" + type, money("100.00"), BigDecimal.ZERO,
                BigDecimal.ZERO, 12L, AT.plusSeconds(n));
    }

    private BillingPayment payment(BillingInvoice invoice, int n, String suffix, String amount) {
        BillingPayment payment = new BillingPayment(invoice, "PERF-REC-" + n + "-" + suffix,
                money(amount), BillingPayment.Method.CASH, null, 12L, AT);
        em.persist(payment);
        return payment;
    }

    private void refund(BillingPayment payment, String amount) {
        em.persist(new BillingRefund(payment, money(amount), "Synthetic refund", null, 12L, AT));
    }
    private void adjustment(BillingInvoice invoice, String amount) {
        em.persist(new BillingAdjustment(invoice, money(amount), "Synthetic adjustment", 12L, AT));
    }
    private static BigDecimal money(String value) { return new BigDecimal(value); }
    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, money(expected).compareTo(actual), "Unexpected financial aggregate: " + actual);
    }
}
