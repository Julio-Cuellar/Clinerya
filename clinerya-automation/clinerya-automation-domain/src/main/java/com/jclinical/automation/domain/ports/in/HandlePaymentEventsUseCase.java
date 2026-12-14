package com.jclinical.automation.domain.ports.in;

import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;

/**
 * Consumo de los eventos de Payments (A4/A5). Cada metodo se ejecuta dentro de UNA transaccion local (inbox, solicitud,
 * agenda, outbox y cola al paciente comparten commit; el ACK de Rabbit ocurre despues), es idempotente por
 * {@code eventId} (I6) y no supone orden. Lanza solo por errores tecnicos (reintento) o eventos malformados.
 */
public interface HandlePaymentEventsUseCase {

    /** Aceptación de emisión: informa progreso hasta {@code acceptanceDeadline} si sigue siendo el intento activo. */
    void onQueued(PaymentCodiQueuedEvent event);

    /** El intento quedo emitido: adopta el intento y marca el evento como aplicado. */
    void onIssued(PaymentCodiIssuedEvent event);

    /** El intento esta en verificacion: adopta, no libera el hold y avisa al paciente. */
    void onSuspended(PaymentCodiSuspendedEvent event);

    /** Cobro fallido sin cargo: {@code AWAITING_PAYMENT -> PAYMENT_FAILED}, libera el hold y avisa. */
    void onFailed(PaymentCodiFailedEvent event);

    /** Payments rechazo el comando de reintento: CAS correlacionado de vuelta a {@code PAYMENT_FAILED}. */
    void onRetryRejected(PaymentRetryRejectedEvent event);

    /**
     * Pago confirmado (A5): bloqueo del medico, apartado y solicitud en una sola TX; reserva la cita y aplica el CAS a
     * {@code BOOKED}. Todo {@code confirmed} que no pueda convertirse en cita publica
     * {@code appointment.booking.failed} en la misma TX del inbox (F-01): nunca se descarta en silencio.
     */
    void onConfirmed(PaymentCodiConfirmedEvent event);
}
