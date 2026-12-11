-- Additive idempotency keys for retry-safe payment and refund requests.
-- Existing financial rows retain NULL keys; new API requests require a key.
ALTER TABLE billing_payments
  ADD COLUMN idempotency_key VARCHAR(36) NULL,
  ADD CONSTRAINT uk_payment_invoice_idempotency_key
    UNIQUE (invoice_id, idempotency_key);

ALTER TABLE billing_refunds
  ADD COLUMN idempotency_key VARCHAR(36) NULL,
  ADD CONSTRAINT uk_refund_payment_idempotency_key
    UNIQUE (payment_id, idempotency_key);
