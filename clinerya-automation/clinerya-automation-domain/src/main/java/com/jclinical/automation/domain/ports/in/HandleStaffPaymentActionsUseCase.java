package com.jclinical.automation.domain.ports.in;

import com.jclinical.core.events.PaymentQrResendRequestedEvent;

/** Procesa acciones de pago solicitadas por personal; cada evento se aplica de forma idempotente por {@code eventId}. */
public interface HandleStaffPaymentActionsUseCase {

    /** Reenvía el QR aún vigente de un intent adoptado, sin crear un cargo nuevo. */
    void handle(PaymentQrResendRequestedEvent event);
}
