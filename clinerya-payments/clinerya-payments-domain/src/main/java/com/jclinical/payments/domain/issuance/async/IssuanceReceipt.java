package com.jclinical.payments.domain.issuance.async;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * <b>Recibo durable</b> de una respuesta 201 de Pey: la ultima copia recuperable del QR (el GET de Pey exige el IDC
 * y no devuelve el texto del QR). Se guarda <em>antes</em> de decidir cualquier estado, unico por intent.
 *
 * @param qrPayload texto del QR (sensible; el adaptador lo protege igual que {@code payment_intents.qr_payload}; jamas a logs)
 * @param qrImagePng PNG opcional
 * @param conservativeExpiresAt {@code call_started_at + expirationSeconds} (o la expiracion absoluta de Pey si la
 *        documentan): nunca se calcula desde la hora de recepcion tardia
 * @param responseHash hash (p. ej. SHA-256 hex) del cuerpo de la respuesta, para deduplicar y detectar conflictos
 */
public record IssuanceReceipt(UUID intentId, String chargeId, String qrPayload, byte[] qrImagePng,
                              Instant conservativeExpiresAt, Instant receivedAt, String responseHash) {
    public IssuanceReceipt {
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(qrPayload, "qrPayload");
        Objects.requireNonNull(conservativeExpiresAt, "conservativeExpiresAt");
        Objects.requireNonNull(receivedAt, "receivedAt");
        Objects.requireNonNull(responseHash, "responseHash");
    }
}
