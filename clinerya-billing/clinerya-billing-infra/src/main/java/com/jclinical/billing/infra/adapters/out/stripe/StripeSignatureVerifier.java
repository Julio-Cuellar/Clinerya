package com.jclinical.billing.infra.adapters.out.stripe;

import com.stripe.net.Webhook;

/**
 * Verifica la firma {@code Stripe-Signature} sobre el cuerpo crudo de la petición. La
 * tolerancia de 5 minutos descarta repeticiones de capturas antiguas.
 */
public class StripeSignatureVerifier {

    private static final long TOLERANCE_SECONDS = 300L;

    private final String webhookSecret;

    public StripeSignatureVerifier(String webhookSecret) {
        this.webhookSecret = webhookSecret;
    }

    /**
     * Comprueba la cabecera {@code Stripe-Signature} contra el cuerpo exacto recibido, con tolerancia de
     * cinco minutos.
     *
     * @return {@code false} si falta, está mal formada, no coincide o está fuera de tolerancia
     * @throws IllegalStateException si el secreto del webhook no está configurado
     */
    public boolean verify(String rawPayload, String signatureHeader) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalStateException("STRIPE_WEBHOOK_SECRET no esta configurado.");
        }
        if (rawPayload == null || signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }
        try {
            return Webhook.Signature.verifyHeader(rawPayload, signatureHeader, webhookSecret, TOLERANCE_SECONDS);
        } catch (Exception ex) {
            // Cabecera mal formada, firma distinta o fuera de tolerancia: nunca se procesa.
            return false;
        }
    }
}
