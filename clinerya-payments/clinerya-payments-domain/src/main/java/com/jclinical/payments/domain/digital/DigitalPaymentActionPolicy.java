package com.jclinical.payments.domain.digital;

import java.time.Duration;
import java.time.Instant;

/** Política pura de reenvío: caducidades UTC, separación en segundos y máximo de solicitudes por hora. */
public final class DigitalPaymentActionPolicy {
    private final int maxPerHour;
    private final Duration minimumInterval;

    public DigitalPaymentActionPolicy(int maxPerHour, long minimumIntervalMinutes) {
        if (maxPerHour < 1 || minimumIntervalMinutes < 1) throw new IllegalArgumentException("Límites de reenvío inválidos.");
        this.maxPerHour = maxPerHour;
        this.minimumInterval = Duration.ofMinutes(minimumIntervalMinutes);
    }

    /** Devuelve {@code null} si está permitido; {@code confirmedAmountCents} se expresa en centavos. */
    public String reason(ResendFactsPort.ResendFacts facts, Instant now, int sentInLastHour,
                         Instant lastSentAt, boolean canManage, Long confirmedAmountCents, Long configuredAmountCents) {
        if (!canManage) return "NO_PERMISSION";
        if (!"ISSUED".equals(facts.status())) return "INTENT_NOT_ISSUED";
        if (facts.qrExpiresAt() == null || !facts.qrExpiresAt().isAfter(now.plus(minimumInterval))) return "QR_EXPIRING";
        if (facts.hasPayment()) return "ALREADY_PAID";
        if (confirmedAmountCents != null && !confirmedAmountCents.equals(configuredAmountCents)) return "AMOUNT_MISMATCH";
        if (sentInLastHour >= maxPerHour) return "RESEND_RATE_LIMITED";
        if (lastSentAt != null && lastSentAt.plus(minimumInterval).isAfter(now)) return "RESEND_RATE_LIMITED";
        return null;
    }

    public long retryAfterSeconds(Instant now, int sentInLastHour, Instant lastSentAt) {
        // The port does not expose the oldest request in the rolling hour; wait a full window for a safe retry.
        if (sentInLastHour >= maxPerHour) return 3600;
        if (lastSentAt != null && lastSentAt.plus(minimumInterval).isAfter(now))
            return Math.max(1, Duration.between(now, lastSentAt.plus(minimumInterval)).toSeconds());
        return 1;
    }
}
