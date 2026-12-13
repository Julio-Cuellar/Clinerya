package com.jclinical.payments.domain.webhook;

import java.time.Instant;
import java.util.UUID;

/**
 * Una notificación de Pey ya verificada, lista para la bandeja de entrada. {@code intentRef} es el
 * {@code intentId} que Payments mandó como metadato al emitir; {@code paidAt} el instante UTC del pago.
 * Los montos están en centavos y todos los instantes en UTC. La bandeja deduplica por {@code webhookId}.
 *
 * @param clinicId clínica cuya firma se verificó, o {@code null} para la ruta global
 */
public record InboxEntry(
        String webhookId,
        Instant webhookTimestamp,
        String eventType,
        String transactionId,
        String chargeId,
        Long paidAmountCents,
        String rawBody,
        boolean parsed,
        Instant receivedAt,
        UUID intentRef,
        Instant paidAt,
        UUID clinicId
) {
    /** Forma histórica sin clínica, con monto en centavos e instantes UTC. */
    public InboxEntry(String webhookId, Instant webhookTimestamp, String eventType, String transactionId,
                      String chargeId, Long paidAmountCents, String rawBody, boolean parsed, Instant receivedAt,
                      UUID intentRef, Instant paidAt) {
        this(webhookId, webhookTimestamp, eventType, transactionId, chargeId, paidAmountCents, rawBody, parsed,
                receivedAt, intentRef, paidAt, null);
    }

    /** Forma anterior (B7), sin referencia al intent ni fecha de pago. */
    public InboxEntry(String webhookId, Instant webhookTimestamp, String eventType, String transactionId,
                      String chargeId, Long paidAmountCents, String rawBody, boolean parsed, Instant receivedAt) {
        this(webhookId, webhookTimestamp, eventType, transactionId, chargeId, paidAmountCents, rawBody, parsed,
                receivedAt, null, null);
    }
}
