package com.jclinical.payments.domain.ledger;

import java.time.Instant;
import java.util.UUID;

/**
 * Una fila de la bandeja M3 vista para reprocesar. Los campos que la bandeja no guarda como columna
 * ({@code currency}, {@code paidAt}) los extrae el adaptador del cuerpo; si no se pueden determinar
 * llegan nulos y la fila se reporta, nunca se inventa un valor. {@code status} es el de la bandeja
 * ({@code RECEIVED}, {@code PROCESSED}, {@code FAILED}, {@code DUPLICATE}).
 */
public record InboxTransaction(
        String webhookId,
        String status,
        String transactionId,
        UUID intentId,
        String chargeId,
        Long amountCents,
        String currency,
        Instant paidAt) {

    /** Notificación repetida de una transacción ya guardada con otro webhook-id (F-09). */
    public boolean isRenotification() {
        return "DUPLICATE".equals(status);
    }
}
