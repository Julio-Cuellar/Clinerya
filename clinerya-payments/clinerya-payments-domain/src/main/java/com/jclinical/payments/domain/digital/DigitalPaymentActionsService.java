package com.jclinical.payments.domain.digital;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.tx.Atomic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/** Solicita reenvíos dentro de una TX; publica solo ids y la caducidad UTC, nunca el texto QR. */
public final class DigitalPaymentActionsService {
    private final ResendFactsPort facts;
    private final PaymentStaffActionStore actions;
    private final DigitalPaymentsPermissionPort permissions;
    private final DomainEventPublisherPort events;
    private final Atomic atomic;
    private final Clock clock;
    private final DigitalPaymentActionPolicy policy;

    public DigitalPaymentActionsService(ResendFactsPort facts, PaymentStaffActionStore actions,
            DigitalPaymentsPermissionPort permissions, DomainEventPublisherPort events, Atomic atomic,
            Clock clock, int maxPerHour, long minimumIntervalMinutes) {
        this.facts = Objects.requireNonNull(facts); this.actions = Objects.requireNonNull(actions);
        this.permissions = Objects.requireNonNull(permissions); this.events = Objects.requireNonNull(events);
        this.atomic = Objects.requireNonNull(atomic); this.clock = Objects.requireNonNull(clock);
        this.policy = new DigitalPaymentActionPolicy(maxPerHour, minimumIntervalMinutes);
    }

    public ActionReceipt requestResend(UUID userId, UUID clinicId, UUID intentId, String idempotencyKey,
                                       Long confirmedAmountCents, String note) {
        requireManager(userId, clinicId);
        validateKey(idempotencyKey);
        if (confirmedAmountCents == null || confirmedAmountCents < 0)
            throw error("AMOUNT_MISMATCH", DigitalPaymentActionException.Category.BAD_REQUEST);
        if (note != null && note.length() > 500)
            throw error("INVALID_NOTE", DigitalPaymentActionException.Category.BAD_REQUEST);
        String requestHash = requestHash(intentId, confirmedAmountCents, note);
        return atomic.run(() -> {
            var locked = facts.lockAndRead(clinicId, intentId)
                    .orElseThrow(() -> error("NOT_FOUND", DigitalPaymentActionException.Category.NOT_FOUND));
            var prior = actions.findByIdempotencyKey(clinicId, idempotencyKey);
            if (prior.isPresent()) {
                if (!prior.get().requestHash().equals(requestHash))
                    throw error("IDEMPOTENCY_KEY_REUSED", DigitalPaymentActionException.Category.CONFLICT);
                return receipt(prior.get());
            }
            Instant now = clock.instant();
            Instant since = now.minus(Duration.ofHours(1));
            int count = actions.countByIntentSince(clinicId, intentId, PaymentStaffAction.Kind.RESEND_QR, since);
            Instant last = actions.lastRequestedAt(clinicId, intentId, PaymentStaffAction.Kind.RESEND_QR).orElse(null);
            String reason = policy.reason(locked, now, count, last, true, confirmedAmountCents, locked.amountCents());
            if (reason != null) {
                var category = "AMOUNT_MISMATCH".equals(reason) ? DigitalPaymentActionException.Category.BAD_REQUEST :
                        "RESEND_RATE_LIMITED".equals(reason) ? DigitalPaymentActionException.Category.RATE_LIMITED : DigitalPaymentActionException.Category.CONFLICT;
                long retry = category == DigitalPaymentActionException.Category.RATE_LIMITED ? policy.retryAfterSeconds(now, count, last) : 0;
                throw new DigitalPaymentActionException(reason, category, retry);
            }
            UUID actionId = UUID.randomUUID();
            PaymentStaffAction action = new PaymentStaffAction(actionId, clinicId, intentId, PaymentStaffAction.Kind.RESEND_QR,
                    idempotencyKey, requestHash, userId, note, confirmedAmountCents, false,
                    PaymentStaffAction.Status.REQUESTED, null, now, now);
            var inserted = actions.insertRequested(action);
            if (!inserted.created()) {
                if (!inserted.action().requestHash().equals(requestHash))
                    throw error("IDEMPOTENCY_KEY_REUSED", DigitalPaymentActionException.Category.CONFLICT);
                return receipt(inserted.action());
            }
            UUID eventId = UUID.nameUUIDFromBytes(("resend:" + actionId).getBytes(StandardCharsets.UTF_8));
            events.publish(DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED,
                    new PaymentQrResendRequestedEvent(eventId, clinicId, locked.requestId(), intentId, actionId,
                            locked.qrExpiresAt(), now));
            return receipt(action);
        });
    }

    public ActionStatus actionStatus(UUID userId, UUID clinicId, UUID intentId, UUID actionId) {
        requireManager(userId, clinicId);
        PaymentStaffAction action = actions.findById(clinicId, actionId)
                .filter(a -> a.intentId().equals(intentId))
                .orElseThrow(() -> error("NOT_FOUND", DigitalPaymentActionException.Category.NOT_FOUND));
        return new ActionStatus(action.id(), action.kind().name(), action.status().name(), action.outcomeCode(), action.createdAt(), action.updatedAt());
    }

    private void requireManager(UUID userId, UUID clinicId) {
        if (userId == null || clinicId == null || !permissions.canManage(userId, clinicId))
            throw new ClinicAccessDeniedException("No tienes permiso para gestionar pagos digitales de esta clínica.");
    }
    private static void validateKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{1,64}"))
            throw error("INVALID_IDEMPOTENCY_KEY", DigitalPaymentActionException.Category.BAD_REQUEST);
    }
    private static String requestHash(UUID intent, long cents, String note) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((intent + "\n" + cents + "\n" + (note == null ? "" : note)).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 no está disponible.", e); }
    }
    /** Every accepted POST/replay returns the REST acknowledgement status; polling reports persisted final state. */
    private static ActionReceipt receipt(PaymentStaffAction action) { return new ActionReceipt(action.id(), PaymentStaffAction.Status.REQUESTED.name()); }
    private static DigitalPaymentActionException error(String reason, DigitalPaymentActionException.Category category) { return new DigitalPaymentActionException(reason, category); }

    public record ActionReceipt(UUID actionId, String status) {}
    public record ActionStatus(UUID actionId, String kind, String status, String outcomeCode, java.time.Instant createdAt, java.time.Instant updatedAt) {}
}
