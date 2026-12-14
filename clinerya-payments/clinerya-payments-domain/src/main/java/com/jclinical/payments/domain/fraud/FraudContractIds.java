package com.jclinical.payments.domain.fraud;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** Deterministic UUIDv5 identifiers defined by antifraud contract v1.0. */
public final class FraudContractIds {
    private static final UUID NAMESPACE = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private FraudContractIds() { }

    /** UUIDv5 for PRE_QR assessment responses, named by the request UUID string. */
    public static UUID preQrAssessmentId(UUID requestId) { return uuid5(requestId.toString()); }
    /**
     * UUIDv5 of the PRE_QR {@code requestId} of an intent (plan §4): re-evaluating the same intent after a crash is
     * idempotent because the request id never changes.
     */
    public static UUID preQrRequestId(UUID intentId) { return uuid5(intentId.toString()); }
    /** UUIDv5 for POST_WEBHOOK completed events, named by the correlation event UUID string. */
    public static UUID postWebhookCompletedEventId(UUID correlationEventId) { return uuid5(correlationEventId.toString()); }
    private static UUID uuid5(String name) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16).putLong(NAMESPACE.getMostSignificantBits()).putLong(NAMESPACE.getLeastSignificantBits()).array());
            byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50); hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer bytes = ByteBuffer.wrap(hash);
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("UUID algorithm unavailable"); }
    }
}
