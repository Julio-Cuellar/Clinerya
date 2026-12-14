package com.jclinical.payments.domain.webhook;

/**
 * Bandeja de entrada idempotente por {@code webhook-id} y por transacción. Guardar es lo único que
 * se hace al recibir: el procesamiento (B8) ocurre después, fuera de la respuesta a Pey.
 */
public interface PeyWebhookInboxPort {
    InboxResult store(InboxEntry entry);
}
