package com.jclinical.payments.domain.pey;

import java.time.Instant;

/**
 * Cobro de Pey. El monto está en centavos de MXN y {@code expiresAt} es UTC.
 *
 * @param reference intent (UUID como texto); en una consulta, el {@code intentId} del metadata de Pey o,
 *        si no viene, el propio chargeId (la referencia comercial no es consultable en Pey)
 * @param chargeId QR: id (IDC); push: transactionId
 * @param amountCents centavos; 0 solo en consultas donde el monto no se conoce (QR sin pagos)
 * @param expiresAt emisión: reloj de Payments + expiración; null cuando se reconstruye desde una consulta
 * @param qrPayload {@code qrString} de Pey; null en push y en consultas
 * @param qrImagePng {@code qrImage} de Pey ya decodificada: PNG validado (firma y tamaño); null si no vino o no era
 *        válida (el cobro existe igual y el paciente puede recibir el texto). Es el medio de pago: nunca se loguea.
 */
public record PeyCharge(String reference, String chargeId, long amountCents, Instant expiresAt, String qrPayload,
        byte[] qrImagePng) {

    public PeyCharge(String reference, String chargeId, long amountCents, Instant expiresAt, String qrPayload) {
        this(reference, chargeId, amountCents, expiresAt, qrPayload, null);
    }

    public PeyCharge {
        if (reference == null || reference.isBlank() || chargeId == null || chargeId.isBlank() || amountCents < 0)
            throw new IllegalArgumentException("Datos del cobro incompletos");
    }
}
