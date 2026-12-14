package com.jclinical.payments.domain.review;

import java.time.Instant;
import java.util.UUID;

/**
 * Datos del evento {@code payment.codi.confirmed} que B11 pide encolar al aplicar el override D5.
 * Sin {@code patientId} ni datos personales (I9). El contrato definitivo del evento lo congela B9; el
 * adaptador del outbox (B8) traduce este registro a ese contrato. Montos en centavos, instantes UTC.
 */
public record ConfirmedPayment(
        UUID intentId,
        UUID clinicId,
        UUID requestId,
        UUID holdId,
        int attemptNumber,
        long amountCents,
        String currency,
        Instant paidAt,
        String transactionId,
        boolean overridden) {
}
