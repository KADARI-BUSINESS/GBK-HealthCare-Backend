package com.gbkhealthcare.billing;
import jakarta.persistence.LockModeType;import org.springframework.data.jpa.repository.Lock;import org.springframework.data.repository.Repository;import java.util.List;import java.util.Optional;
public interface BillingRefundRepository extends Repository<BillingRefund,Long>{BillingRefund save(BillingRefund refund);@Lock(LockModeType.PESSIMISTIC_WRITE) Optional<BillingRefund> findByPayment_IdAndIdempotencyKey(Long paymentId,String idempotencyKey);List<BillingRefund> findAllByPayment_IdOrderByRefundedAtAsc(Long paymentId);}
