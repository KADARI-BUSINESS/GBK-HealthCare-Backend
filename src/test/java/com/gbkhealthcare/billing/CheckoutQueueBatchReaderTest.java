package com.gbkhealthcare.billing;

import com.gbkhealthcare.patient.PatientVisit;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CheckoutQueueBatchReaderTest {
    @Test
    void ambiguousLegacyInvoiceUsesExistingRepositorySelectionInsteadOfChangingInvoice() {
        PatientVisit visit = mock(PatientVisit.class);
        when(visit.getId()).thenReturn(8L);
        BillingInvoice first = mock(BillingInvoice.class), second = mock(BillingInvoice.class);
        when(first.getPatientVisit()).thenReturn(visit);
        when(second.getPatientVisit()).thenReturn(visit);
        when(second.getId()).thenReturn(22L);
        BillingInvoiceRepository invoices = mock(BillingInvoiceRepository.class);
        BillingRefundRepository refunds = mock(BillingRefundRepository.class);
        BillingAdjustmentRepository adjustments = mock(BillingAdjustmentRepository.class);
        when(invoices.findActiveForCheckout(List.of(8L), BillingInvoice.Status.VOID)).thenReturn(List.of(first, second));
        when(invoices.findFirstByPatientVisit_IdAndStatusNot(8L, BillingInvoice.Status.VOID)).thenReturn(Optional.of(second));
        when(refunds.sumRefundsForInvoices(List.of(22L))).thenReturn(List.of(new InvoiceAmountTotal(22L, new BigDecimal("5.00"))));
        when(adjustments.sumAdjustmentsForInvoices(List.of(22L))).thenReturn(List.of());

        var result = CheckoutQueueBatchReader.load(List.of(visit), invoices, refunds, adjustments);
        assertSame(second, result.invoiceFor(8L));
        assertEquals(new BigDecimal("5.00"), result.refunded(second));
        assertEquals(BigDecimal.ZERO, result.adjusted(second));
    }

    @Test
    void noActiveInvoiceSkipsFinancialQueriesAndRetainsMissingInvoice() {
        PatientVisit visit = mock(PatientVisit.class);
        when(visit.getId()).thenReturn(8L);
        BillingInvoiceRepository invoices = mock(BillingInvoiceRepository.class);
        BillingRefundRepository refunds = mock(BillingRefundRepository.class);
        BillingAdjustmentRepository adjustments = mock(BillingAdjustmentRepository.class);
        when(invoices.findActiveForCheckout(List.of(8L), BillingInvoice.Status.VOID)).thenReturn(List.of());
        var result = CheckoutQueueBatchReader.load(List.of(visit), invoices, refunds, adjustments);
        assertNull(result.invoiceFor(8L));
        assertEquals(BigDecimal.ZERO, result.refunded(null));
        assertEquals(BigDecimal.ZERO, result.adjusted(null));
        verifyNoInteractions(refunds, adjustments);
    }
}
