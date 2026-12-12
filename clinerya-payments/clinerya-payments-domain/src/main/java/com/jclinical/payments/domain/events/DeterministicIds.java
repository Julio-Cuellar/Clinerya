package com.jclinical.payments.domain.events;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

/**
 * Identificadores deterministas (UUIDv5, RFC 4122) de los eventos de Payments (I6: entrega al-menos-una-vez, los
 * consumidores deduplican por {@code eventId}). El espacio de nombres es el {@code intentId}: el mismo hecho de
 * negocio produce siempre el mismo id aunque el evento se vuelva a encolar. Es el mismo esquema que usa
 * Automation para {@code appointment.booking.failed}.
 */
public final class DeterministicIds {

    private DeterministicIds() {
    }

    /** {@code eventId} de {@code fraud.assessment.requested}: uno por (intent, transacción de Pey). */
    public static UUID requestedEventId(UUID intentId, String transactionId) {
        return uuidV5(intentId, "fraud.assessment.requested:" + Objects.requireNonNull(transactionId, "transactionId"));
    }

    /** {@code eventId} de {@code payment.codi.confirmed}: uno por intent (un intent se confirma una sola vez). */
    public static UUID confirmedEventId(UUID intentId) {
        return uuidV5(intentId, "payment.codi.confirmed");
    }

    /** {@code eventId} de {@code payment.codi.suspended}: uno por (intent, motivo). */
    public static UUID suspendedEventId(UUID intentId, String reason) {
        return uuidV5(intentId, "payment.codi.suspended:" + Objects.requireNonNull(reason, "reason"));
    }

    /** UUIDv5 de {@code name} dentro de {@code namespace}: mismo par, mismo id. */
    public static UUID uuidV5(UUID namespace, String name) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16)
                    .putLong(namespace.getMostSignificantBits())
                    .putLong(namespace.getLeastSignificantBits()).array());
            byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer buffer = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(buffer.getLong(), buffer.getLong());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-1 no disponible", impossible);
        }
    }
}
