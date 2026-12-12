package com.jclinical.automation.domain.ports.out;

import java.util.UUID;

/** Alertas operativas de los consumidores de pago. Solo ids: nunca PII (I9). */
public interface PaymentEventAlertsPort {

    /**
     * {@code LATE_ISSUED_ON_TERMINAL_REQUEST} (N-26): {@code payment.codi.issued} llego cuando la solicitud ya expiro
     * (DLQ o {@code dead}): hay un QR cobrable sin reserva. Si el paciente paga, {@code confirmed} abrira
     * {@code booking.failed(REQUEST_NOT_BOOKABLE)} y un caso.
     */
    void lateIssuedOnTerminalRequest(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber);
}
