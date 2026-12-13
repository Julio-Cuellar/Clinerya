package com.jclinical.cash.domain.ports.in;

import com.jclinical.core.events.PaymentCodiConfirmedEvent;

/** Entrada de sistema para {@code payment.codi.confirmed} (B10): registra el anticipo cobrado en Cash. */
public interface HandleConfirmedPeyPaymentUseCase {
    /** Idempotente por intent: repetir el evento no crea otro ticket ni otro {@code payment.registered}. */
    void onConfirmed(PaymentCodiConfirmedEvent event);
}
