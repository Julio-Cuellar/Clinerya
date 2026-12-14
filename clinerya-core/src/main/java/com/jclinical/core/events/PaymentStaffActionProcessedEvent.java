package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.staff_action.processed} (Pagos digitales, fase 2): resultado con el que Automation (o Payments en
 * fases posteriores) cierra una accion del personal. Productor: Automation. Consumidor: Payments, que mueve
 * {@code payment_staff_actions} de {@code REQUESTED} a {@code COMPLETED} o {@code REJECTED}.
 * <p>
 * Sin PII (I9). Al-menos-una-vez y sin orden: el consumidor es idempotente y ignora un {@code actionId} que no
 * pertenezca a {@code clinicId}. Fechas en UTC.
 *
 * @param eventId id unico del evento (determinista por accion y resultado)
 * @param actionId accion del personal que se resuelve
 * @param outcome uno de {@link #ENQUEUED}, {@link #REQUEST_NOT_AWAITING}, {@link #NOT_ADOPTED},
 *        {@link #QR_NOT_FOUND}, {@link #QR_EXPIRING}
 */
public record PaymentStaffActionProcessedEvent(
        UUID eventId,
        UUID clinicId,
        UUID intentId,
        UUID actionId,
        String outcome,
        Instant occurredAt
) {
    /** El mensaje de QR quedo en la cola de salida (la entrega real puede fallar despues y se ve en el registro de mensajes). */
    public static final String ENQUEUED = "ENQUEUED";
    /** La solicitud ya no esta en {@code AWAITING_PAYMENT}. */
    public static final String REQUEST_NOT_AWAITING = "REQUEST_NOT_AWAITING";
    /** Automation no adopto el intent (no es el activo de la solicitud o aun no llego su {@code issued}). */
    public static final String NOT_ADOPTED = "NOT_ADOPTED";
    /** No hay QR que reenviar para ese intent. */
    public static final String QR_NOT_FOUND = "QR_NOT_FOUND";
    /** El QR vence en menos del margen minimo (2 min): no se reenvia. */
    public static final String QR_EXPIRING = "QR_EXPIRING";
}
