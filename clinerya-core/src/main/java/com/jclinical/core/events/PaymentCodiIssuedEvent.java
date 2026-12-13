package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.issued}: Payments dejo el intento en {@code ISSUED} (cobro creado en Pey). Productor: B6.
 * Consumidor: Automation (A4), que adopta el intento ({@code attemptNumber} mayor, o vinculo si aun no hay intent).
 * <p>
 * Sin PII (I9): solo ids. Entrega al-menos-una-vez y sin supuesto de orden (I6): el consumidor deduplica por
 * {@code eventId}. Fechas en UTC.
 *
 * @param eventId id unico del evento (llave del inbox del consumidor)
 * @param requestId solicitud de cita de Automation a la que pertenece el cobro
 * @param intentId intent de Payments (id correlativo, sin FK)
 * @param attemptNumber numero monotonico del intento (&gt;= 1)
 * @param expiresAt vigencia real del cobro en Pey (UTC); opcional
 */
public record PaymentCodiIssuedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        Instant expiresAt,
        Instant occurredAt
) {}
