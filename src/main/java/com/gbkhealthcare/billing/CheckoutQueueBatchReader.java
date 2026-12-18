package com.gbkhealthcare.billing;

import com.gbkhealthcare.patient.PatientVisit;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Read-only checkout queue enrichment. Keep the existing selected invoice,
 * stored balances and separate refund/adjustment totals; never join both
 * financial collections in one aggregate (which could multiply amounts).
 * Called only within BillingService's authorized read transaction.
 */
final class CheckoutQueueBatchReader {
    private final Map<Long, BillingInvoice> invoiceByVisit;
    private final Map<Long, BigDecimal> refundByInvoice;
    private final Map<Long, BigDecimal> adjustmentByInvoice;

    private CheckoutQueueBatchReader(Map<Long, BillingInvoice> invoiceByVisit,
            Map<Long, BigDecimal> refundByInvoice, Map<Long, BigDecimal> adjustmentByInvoice) {
        this.invoiceByVisit = invoiceByVisit;
        this.refundByInvoice = refundByInvoice;
        this.adjustmentByInvoice = adjustmentByInvoice;
    }

    static CheckoutQueueBatchReader load(List<PatientVisit> batch, BillingInvoiceRepository invoices,
            BillingRefundRepository refunds, BillingAdjustmentRepository adjustments) {
        if (batch.isEmpty()) return new CheckoutQueueBatchReader(Map.of(), Map.of(), Map.of());
        List<Long> visitIds = batch.stream().map(PatientVisit::getId).toList();
        var candidates = invoices.findActiveForCheckout(visitIds, BillingInvoice.Status.VOID).stream()
                .collect(Collectors.groupingBy(invoice -> invoice.getPatientVisit().getId()));
        Map<Long, BillingInvoice> selected = new HashMap<>();
        for (var entry : candidates.entrySet()) {
            // Rare pre-existing ambiguous records retain the prior repository selection.
            // Do not silently choose a different invoice just because the read is batched.
            BillingInvoice invoice = entry.getValue().size() == 1 ? entry.getValue().get(0)
                    : invoices.findFirstByPatientVisit_IdAndStatusNot(entry.getKey(), BillingInvoice.Status.VOID)
                        .orElse(null);
            if (invoice != null) selected.put(entry.getKey(), invoice);
        }
        List<Long> invoiceIds = selected.values().stream().map(BillingInvoice::getId).distinct().toList();
        if (invoiceIds.isEmpty()) return new CheckoutQueueBatchReader(selected, Map.of(), Map.of());
        return new CheckoutQueueBatchReader(selected, amounts(refunds.sumRefundsForInvoices(invoiceIds)),
                amounts(adjustments.sumAdjustmentsForInvoices(invoiceIds)));
    }

    private static Map<Long, BigDecimal> amounts(List<InvoiceAmountTotal> rows) {
        return rows.stream().collect(Collectors.toMap(InvoiceAmountTotal::invoiceId, InvoiceAmountTotal::amount));
    }

    BillingInvoice invoiceFor(Long visitId) { return invoiceByVisit.get(visitId); }
    BigDecimal refunded(BillingInvoice invoice) {
        return invoice == null ? BigDecimal.ZERO : refundByInvoice.getOrDefault(invoice.getId(), BigDecimal.ZERO);
    }
    BigDecimal adjusted(BillingInvoice invoice) {
        return invoice == null ? BigDecimal.ZERO : adjustmentByInvoice.getOrDefault(invoice.getId(), BigDecimal.ZERO);
    }
}
