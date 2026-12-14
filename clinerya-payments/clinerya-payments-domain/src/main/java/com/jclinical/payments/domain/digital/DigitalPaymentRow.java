package com.jclinical.payments.domain.digital;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Fila de la lista. {@code patientId} es solo el id (sin nombre ni teléfono). {@code failureReason} es el de
 * {@code payment_intents}; {@code lastCauseCode}/{@code lastHttpStatus} salen de la última evidencia de Pey del intent.
 * {@code jobState} es el estado del job de emisión o {@code null} si no tuvo job.
 */
public record DigitalPaymentRow(UUID intentId, UUID requestId, UUID patientId, PaymentIntentStatus status, int attemptNumber,
                                long amountCents, String channel, String failureReason, String lastCauseCode,
                                Integer lastHttpStatus, String jobState, Instant createdAt, Instant updatedAt, Instant expiresAt) {
}
