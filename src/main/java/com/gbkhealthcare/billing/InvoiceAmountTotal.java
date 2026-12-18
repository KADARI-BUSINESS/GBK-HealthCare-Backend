package com.gbkhealthcare.billing;

import java.math.BigDecimal;

/** Read-only aggregate projection for checkout queue summaries. */
public record InvoiceAmountTotal(Long invoiceId, BigDecimal amount) {}
