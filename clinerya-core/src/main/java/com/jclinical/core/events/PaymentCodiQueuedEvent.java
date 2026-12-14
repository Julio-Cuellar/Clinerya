package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.queued} (H3): Payments acepto la orden de emision del anticipo y la dejo en cola; todavia no
 * hay QR. Productor: aceptacion de la emision asincrona (en la misma transaccion que crea el intent). Consumidor:
 * Automation, que avisa al paciente «estamos generando tu QR» si la solicitud sigue en {@code AWAITING_PAYMENT}.
 * <p>
 * Sin PII (I9): solo ids. Entrega al-menos-una-vez y sin supuesto de orden (I6): el consumidor deduplica por
 * {@code eventId} y por {@code (intentId, attemptNumber)}; un {@code queued} que llega despues de {@code issued},
 * {@code failed} o {@code suspended} del mismo intento es un no-op. Fechas en UTC.
 *
 * @param eventId id unico del evento (llave del inbox del consumidor); determinista por intent
 * @param requestId solicitud de cita de Automation
 * @param intentId intent de Payments (id correlativo, sin FK)
 * @param attemptNumber numero monotonico del intento (&gt;= 1)
 * @param acceptanceDeadline ultimo instante en que Payments aun puede empezar la emision; el aviso al paciente
 *        caduca ahi (UTC)
 */
public record PaymentCodiQueuedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        Instant acceptanceDeadline,
        Instant occurredAt
) {}
