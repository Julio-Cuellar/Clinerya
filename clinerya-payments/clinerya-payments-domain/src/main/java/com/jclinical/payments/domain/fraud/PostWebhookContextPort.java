package com.jclinical.payments.domain.fraud;

import java.time.Instant;
import java.util.UUID;

/** Lectura (sin efectos) del contexto POST_WEBHOOK de un intent. Corre en la transacción de B8. */
public interface PostWebhookContextPort {

    /**
     * @param intentId intent ya vinculado al webhook
     * @param webhookId webhook que se está procesando ({@code previousWebhooksForIntent} cuenta solo las otras
     *        transacciones recibidas <i>antes</i> que este webhook)
     * @param now instante de referencia de las ventanas de 24 h
     * @throws IllegalStateException si el intent no existe
     */
    PostWebhookContext load(UUID intentId, String webhookId, Instant now);
}
