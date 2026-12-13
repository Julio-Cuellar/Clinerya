package com.jclinical.payments.domain.webhook;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Lado de B8 de la bandeja {@code payments.pey_webhook_inbox}. Todo corre en la transacción del llamador (D-5):
 * si esa transacción se revierte, la fila vuelve a {@code RECEIVED} intacta.
 */
public interface WebhookDispatchPort {

    /**
     * Toma la fila {@code RECEIVED} más antigua de un evento de pago liquidado, la bloquea
     * ({@code FOR UPDATE SKIP LOCKED}: dos instancias nunca toman la misma) y la devuelve.
     *
     * @param excludedWebhookIds filas que este ciclo ya intentó y no deben volver a tomarse
     */
    Optional<PendingWebhook> claimNext(Set<String> excludedWebhookIds);

    /**
     * Compare-and-set {@code RECEIVED → PROCESSED} guardando el vínculo con el intent.
     *
     * @throws IllegalStateException si la fila ya no estaba {@code RECEIVED}
     */
    void markProcessed(String webhookId, UUID intentId, Instant at);

    /**
     * Cuenta un intento fallido y guarda un código sin datos personales ({@code last_error}). Pasa la fila a
     * {@code FAILED} si es permanente o si agotó {@code maxAttempts}; si no, sigue {@code RECEIVED}.
     */
    void recordFailure(String webhookId, String code, boolean permanent, int maxAttempts);
}
