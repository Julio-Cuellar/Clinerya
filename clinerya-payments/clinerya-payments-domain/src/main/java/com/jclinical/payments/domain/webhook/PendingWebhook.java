package com.jclinical.payments.domain.webhook;

import java.time.Instant;
import java.util.UUID;

/**
 * Una fila {@code RECEIVED} de la bandeja que B8 debe vincular. Todo viene de la bandeja ya firmada; los campos
 * desconocidos llegan nulos y B8 nunca los inventa. Monto en centavos, instantes UTC.
 *
 * @param intentRef {@code metadata.externalMetadata.intentId} del cuerpo (el que Payments mandó al emitir)
 * @param clinicId clínica que autenticó el aviso, o {@code null} para filas históricas, globales o de conciliación
 */
public record PendingWebhook(String webhookId, String eventType, String transactionId, String chargeId,
                             UUID intentRef, Long paidAmountCents, Instant paidAt, Instant receivedAt, UUID clinicId) {

    private static final String CODI_EVENT_PREFIX = "codi.";
    private static final String CODI_CURRENCY = "MXN";

    /** Forma histórica sin clínica, con monto en centavos e instantes UTC. */
    public PendingWebhook(String webhookId, String eventType, String transactionId, String chargeId,
                          UUID intentRef, Long paidAmountCents, Instant paidAt, Instant receivedAt) {
        this(webhookId, eventType, transactionId, chargeId, intentRef, paidAmountCents, paidAt, receivedAt, null);
    }

    /**
     * @return {@code MXN} para los eventos {@code codi.*} (Pey solo cobra CoDi y documenta sus montos en pesos
     *         mexicanos; el webhook no trae moneda); {@code null} si no se puede afirmar
     */
    public String currency() {
        return eventType != null && eventType.startsWith(CODI_EVENT_PREFIX) ? CODI_CURRENCY : null;
    }
}
