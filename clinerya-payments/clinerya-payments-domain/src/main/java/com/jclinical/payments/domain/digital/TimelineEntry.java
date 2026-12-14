package com.jclinical.payments.domain.digital;

import java.time.Instant;

/**
 * Entrada de la línea de tiempo de un pago. {@code source}: STATUS, JOB, PEY_CALL, RECEIPT, EVENT, MESSAGE, WEBHOOK, FRAUD,
 * CASE, ACTION o LEDGER. {@code severity}: INFO, WARN o ERROR. {@code code} es estable (para el frontend);
 * {@code title} y {@code detail} son texto en español SIN datos sensibles (jamás clave, QR, chargeId completo ni teléfono).
 */
public record TimelineEntry(Instant at, String source, String code, String severity, String title, String detail) {
}
