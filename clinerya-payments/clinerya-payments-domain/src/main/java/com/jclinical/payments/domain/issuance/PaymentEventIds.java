package com.jclinical.payments.domain.issuance;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Identificadores deterministas (UUIDv5) de los eventos y del intent que produce B6/B6b. Que sean funcion pura del
 * {@code eventId}/{@code commandId} de entrada hace que una reentrega o un replay desde la DLQ reemita exactamente el
 * mismo evento, que los consumidores deduplican por {@code eventId} (I6).
 */
public final class PaymentEventIds {

    /** Espacio de nombres propio de los eventos de pago de Payments (distinto del de los contratos antifraude). */
    private static final UUID NAMESPACE = UUID.fromString("5b0e6b0a-8d57-4f6c-9d0d-6f1c2a7d3e41");

    private PaymentEventIds() {
    }

    /**
     * {@code intentId} determinista del intento 1 que nace de un {@code request.resolved}: UUIDv5 de su
     * {@code eventId}. Tambien es el {@code intentId} del {@code failed(REQUEST_EXPIRED)} de un evento vencido,
     * que nunca existe en Payments (N-27).
     */
    public static UUID intentIdFor(UUID sourceEventId) {
        return uuid5("intent:" + sourceEventId);
    }

    /**
     * Id de un evento de salida: UUIDv5 de {@code (base, purpose)}, p. ej. {@code (intentId, "issued")} o
     * {@code (eventId, "failed")}.
     */
    public static UUID eventId(UUID base, String purpose) {
        return uuid5(purpose + ":" + base);
    }

    /** Id determinista del progreso {@code payment.codi.queued} de un intent. */
    public static UUID queuedEventId(UUID intentId) {
        return eventId(intentId, "queued");
    }

    private static UUID uuid5(String name) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16).putLong(NAMESPACE.getMostSignificantBits())
                    .putLong(NAMESPACE.getLeastSignificantBits()).array());
            byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer bytes = ByteBuffer.wrap(hash);
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("UUID algorithm unavailable");
        }
    }
}
