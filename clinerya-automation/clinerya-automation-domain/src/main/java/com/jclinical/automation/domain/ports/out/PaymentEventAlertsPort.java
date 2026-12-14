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

    /** Por que el QR de un {@code issued} adoptado no se pudo entregar al paciente (A4b). */
    enum QrFailure {
        /** Payments no devolvio QR para ese intent y clinica (no existe, ya no esta {@code ISSUED} o no tiene texto). */
        NOT_FOUND,
        /** El QR leido es de otro intento que el anunciado por el evento. */
        ATTEMPT_MISMATCH,
        /** La vigencia del QR ya paso: un cobro vencido no se le manda al paciente. */
        EXPIRED,
        /** El mensaje no cabe en un solo texto de WhatsApp: se alerta en vez de truncar un codigo de pago. */
        TOO_LONG
    }

    /**
     * {@code PAYMENT_QR_NOT_DELIVERED} (A4b): {@code payment.codi.issued} se adopto pero el paciente no recibio el
     * cobro. El evento ya quedo consumido (no se reintenta solo): la clinica debe contactar al paciente o reemitir.
     * Solo ids y el motivo: nunca el telefono, el nombre ni el texto del QR (I9).
     */
    void qrNotDelivered(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber, QrFailure reason);

    /** Una entrega de progreso/QR vencida o bloqueada por falta de plantilla; se emite una vez al cerrar la fila. */
    default void paymentMessageNotDelivered(UUID clinicId, UUID intentId, int attemptNumber, String reason) { }
}
