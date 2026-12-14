package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort;
import com.jclinical.core.payments.PaymentQr;
import com.jclinical.core.payments.PaymentQrPort;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Construye la misma notificación de cobro para la emisión original y para su reenvío. */
final class PaymentQrDelivery {

    private static final long MIN_REMAINING_SECONDS = 120;

    private final PaymentQrPort qrs;
    private final OutboundMessageQueuePort outbound;
    private final Clock clock;

    PaymentQrDelivery(PaymentQrPort qrs, OutboundMessageQueuePort outbound, Clock clock) {
        this.qrs = Objects.requireNonNull(qrs, "qrs");
        this.outbound = Objects.requireNonNull(outbound, "outbound");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Encola el texto/imagen del mismo QR si coincide el intent e intento y conserva más de 2 minutos de vigencia.
     * El texto del QR solo pasa al mensaje saliente; no se guarda en eventos, alertas ni errores.
     */
    Result enqueue(AppointmentRequest request, UUID intentId, int attemptNumber, Instant eventExpiry, String messageKind) {
        Optional<PaymentQr> found = qrs.findQr(request.clinicId(), intentId);
        if (found.isEmpty()) return Result.NOT_FOUND;
        PaymentQr qr = found.get();
        if (!qr.intentId().equals(intentId) || qr.attemptNumber() != attemptNumber) return Result.ATTEMPT_MISMATCH;
        Instant validUntil = qr.expiresAt() == null ? eventExpiry : eventExpiry == null ? qr.expiresAt()
                : qr.expiresAt().isBefore(eventExpiry) ? qr.expiresAt() : eventExpiry;
        if (validUntil == null || !validUntil.isAfter(clock.instant().plusSeconds(MIN_REMAINING_SECONDS))) {
            return Result.EXPIRING;
        }
        LocalDateTime localValidUntil = LocalDateTime.ofInstant(validUntil, clock.getZone());
        String text = PaymentQrMessage.text(qr.amountCents(), localValidUntil, qr.qrPayload());
        if (text.length() > PaymentQrMessage.MAX_TEXT_LENGTH) return Result.TOO_LONG;
        var reply = qr.qrImagePng() == null ? com.jclinical.automation.domain.model.OutboundReply.text(text)
                : com.jclinical.automation.domain.model.OutboundReply.image(text, qr.qrImagePng(),
                        PaymentQrMessage.caption(qr.amountCents(), localValidUntil));
        outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(), reply, null, null,
                List.of(PaymentQrMessage.singleLine(text)), intentId, attemptNumber, validUntil, false, messageKind));
        return Result.ENQUEUED;
    }

    enum Result { ENQUEUED, NOT_FOUND, ATTEMPT_MISMATCH, EXPIRING, TOO_LONG }
}
