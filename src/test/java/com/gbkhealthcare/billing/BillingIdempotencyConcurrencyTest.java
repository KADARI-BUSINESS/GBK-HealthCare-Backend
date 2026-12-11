package com.gbkhealthcare.billing;

import com.gbkhealthcare.auth.StaffAccessService;
import com.gbkhealthcare.auth.StaffAccount;
import com.gbkhealthcare.auth.StaffRole;
import com.gbkhealthcare.patient.Patient;
import com.gbkhealthcare.patient.PatientVisit;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:billing-idempotency;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(BillingService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BillingIdempotencyConcurrencyTest {
    private static final String PAYMENT_KEY = "b3f7c182-a421-4aa3-8394-b1c622a10001";
    private static final String REFUND_KEY = "b3f7c182-a421-4aa3-8394-b1c622a10002";

    @Autowired private BillingService billing;
    @Autowired private BillingPaymentRepository payments;
    @Autowired private BillingRefundRepository refunds;
    @Autowired private BillingAuditEventRepository audit;
    @Autowired private BillingInvoiceRepository invoices;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockBean private StaffAccessService staffAccess;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        StaffAccount actor = mock(StaffAccount.class);
        when(actor.getId()).thenReturn(12L);
        when(actor.getEmail()).thenReturn("checkout@example.test");
        when(staffAccess.requireRole(any(), eq(StaffRole.CHECKOUT))).thenReturn(actor);
        jwt = Jwt.withTokenValue("test").header("alg", "none").subject("checkout@example.test").build();
    }

    @Test
    @Timeout(25)
    void concurrentSameKeyPaymentsPersistOnePaymentAndOneAuditEvent() throws Exception {
        Long invoiceId = createIssuedInvoice();
        PaymentRequest request = new PaymentRequest(new BigDecimal("25.00"), BillingPayment.Method.CASH, null, null);
        List<InvoiceResponse> responses = concurrently(
                () -> billing.recordPayment(jwt, invoiceId, request, PAYMENT_KEY),
                () -> billing.recordPayment(jwt, invoiceId, request, PAYMENT_KEY));

        assertEquals(1, payments.findAllByInvoice_IdOrderByPaidAtAsc(invoiceId).size());
        assertEquals(List.of(1, 1), responses.stream().map(r -> r.payments().size()).sorted().toList());
        assertEquals(1, audit.findAllByInvoiceIdOrderByOccurredAtAscIdAsc(invoiceId).stream()
                .filter(e -> e.getActionType().equals("PAYMENT_RECORDED")).count());
    }

    @Test
    @Timeout(25)
    void concurrentSameKeyRefundsPersistOneRefundAndOneAuditEvent() throws Exception {
        Long invoiceId = createIssuedInvoice();
        billing.recordPayment(jwt, invoiceId,
                new PaymentRequest(new BigDecimal("25.00"), BillingPayment.Method.CASH, null, null),
                PAYMENT_KEY);
        BillingPayment payment = payments.findAllByInvoice_IdOrderByPaidAtAsc(invoiceId).get(0);
        RefundRequest request = new RefundRequest(new BigDecimal("5.00"), "Customer request", null);

        concurrently(
                () -> billing.refund(jwt, invoiceId, payment.getId(), request, REFUND_KEY),
                () -> billing.refund(jwt, invoiceId, payment.getId(), request, REFUND_KEY));

        assertEquals(1, refunds.findAllByPayment_IdOrderByRefundedAtAsc(payment.getId()).size());
        assertEquals(1, audit.findAllByInvoiceIdOrderByOccurredAtAscIdAsc(invoiceId).stream()
                .filter(e -> e.getActionType().equals("PAYMENT_REFUNDED")).count());
    }

    private Long createIssuedInvoice() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction.execute(status -> {
            Patient patient = new Patient();
            patient.setFullName("Idempotency Test Patient");
            patient.setAge(40);
            patient.setGender("Other");
            patient.setVisitDate(LocalDate.now());
            patient.setPhone("9000000000");
            patient.setDoctor("Dr. Test");
            entityManager.persist(patient);

            PatientVisit visit = new PatientVisit();
            visit.setPatient(patient);
            visit.setVisitDate(LocalDate.now());
            entityManager.persist(visit);

            BillingInvoice invoice = new BillingInvoice(visit, "IDEMP-" + System.nanoTime(),
                    new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, 12L, LocalDateTime.now());
            invoice.issue();
            entityManager.persist(invoice);
            entityManager.flush();
            return invoice.getId();
        });
    }

    @SafeVarargs
    private final <T> List<T> concurrently(Callable<T>... actions) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(actions.length);
        CountDownLatch ready = new CountDownLatch(actions.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = java.util.Arrays.stream(actions)
                    .map(action -> executor.submit(() -> {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new TimeoutException("Concurrent test did not start in time.");
                        }
                        return action.call();
                    })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Concurrent requests did not become ready.");
            start.countDown();
            return futures.stream().map(future -> {
                try {
                    return future.get(15, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new CompletionException(ex);
                }
            }).toList();
        } finally {
            executor.shutdownNow();
        }
    }
}
