package com.jclinical.core.payments;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Cobro CoDi por QR vigente de un intent de Payments, tal como se lo entrega {@link PaymentQrPort} a quien debe
 * mostrarlo al paciente (A4b). Contiene el texto del QR, que es el medio de pago: no debe llegar a logs, eventos ni
 * mensajes de error; por eso {@link #toString()} esta redactado.
 *
 * @param intentId      intent de Payments (id de correlacion, sin FK)
 * @param attemptNumber numero monotonico del intento (&gt;= 1); permite a quien consume comprobar que el QR es del
 *                      intento que el evento anuncio
 * @param qrPayload     texto del QR tal como lo devolvio Pey (1 a 4000 caracteres); dato sensible
 * @param expiresAt     vigencia real del cobro (instante UTC); {@code null} si Pey no la informo
 * @param amountCents   monto del cobro en centavos MXN ({@code long}, &gt; 0)
 * @param qrImagePng    el mismo QR dibujado como PNG, tal como lo entregó Pey; {@code null} si no hay imagen (un
 *                      arreglo vacío cuenta como ausente). Dato sensible, igual que el texto
 */
public record PaymentQr(UUID intentId, int attemptNumber, String qrPayload, Instant expiresAt, long amountCents,
        byte[] qrImagePng) {

    /** Sin imagen: solo el texto del QR. */
    public PaymentQr(UUID intentId, int attemptNumber, String qrPayload, Instant expiresAt, long amountCents) {
        this(intentId, attemptNumber, qrPayload, expiresAt, amountCents, null);
    }

    public PaymentQr {
        qrImagePng = qrImagePng == null || qrImagePng.length == 0 ? null : qrImagePng.clone();
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(qrPayload, "qrPayload");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber debe ser >= 1.");
        }
        if (qrPayload.isBlank()) {
            throw new IllegalArgumentException("qrPayload no puede estar vacio.");
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents debe ser > 0.");
        }
    }

    /** Copia defensiva: el arreglo del registro no se comparte. */
    @Override
    public byte[] qrImagePng() {
        return qrImagePng == null ? null : qrImagePng.clone();
    }

    /** Sin el texto del QR ni su imagen: este objeto no debe llegar a un log. */
    @Override
    public String toString() {
        return "PaymentQr[redacted]";
    }
}
