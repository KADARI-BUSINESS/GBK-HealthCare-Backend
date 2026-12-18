package com.gbkhealthcare.billing;
import jakarta.persistence.LockModeType;import org.springframework.data.jpa.repository.Lock;import org.springframework.data.repository.Repository;import org.springframework.data.jpa.repository.Query;import org.springframework.data.repository.query.Param;import java.util.Collection;import java.util.List;import java.util.Optional;
public interface BillingRefundRepository extends Repository<BillingRefund,Long>{BillingRefund save(BillingRefund refund);@Lock(LockModeType.PESSIMISTIC_WRITE) Optional<BillingRefund> findByPayment_IdAndIdempotencyKey(Long paymentId,String idempotencyKey);List<BillingRefund> findAllByPayment_IdOrderByRefundedAtAsc(Long paymentId);
    @Query("select new com.gbkhealthcare.billing.InvoiceAmountTotal(p.invoice.id, sum(r.amount)) from BillingRefund r join r.payment p where p.invoice.id in :invoiceIds group by p.invoice.id")
    List<InvoiceAmountTotal> sumRefundsForInvoices(@Param("invoiceIds") Collection<Long> invoiceIds);
}
