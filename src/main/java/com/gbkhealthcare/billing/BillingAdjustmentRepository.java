package com.gbkhealthcare.billing;
import org.springframework.data.repository.Repository;import org.springframework.data.jpa.repository.Query;import org.springframework.data.repository.query.Param;import java.util.Collection;import java.util.List;
public interface BillingAdjustmentRepository extends Repository<BillingAdjustment,Long>{BillingAdjustment save(BillingAdjustment adjustment);List<BillingAdjustment> findAllByInvoice_IdOrderByCreatedAtAsc(Long invoiceId);
    @Query("select new com.gbkhealthcare.billing.InvoiceAmountTotal(a.invoice.id, sum(a.amount)) from BillingAdjustment a where a.invoice.id in :invoiceIds group by a.invoice.id")
    List<InvoiceAmountTotal> sumAdjustmentsForInvoices(@Param("invoiceIds") Collection<Long> invoiceIds);
}
