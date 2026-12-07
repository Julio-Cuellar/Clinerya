package com.jclinical.billing.domain.stripe;

import java.time.Instant;

/** Bandeja de entrada de eventos: garantiza que cada evento de Stripe se procese una sola vez. */
public interface StripeEventInboxPort {

    /** @return true si el evento es nuevo y quedó registrado; false si ya se había recibido */
    boolean registerIfNew(String eventId, String eventType, Instant stripeCreatedAt, String payload);
}
