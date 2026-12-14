package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.service.StaffPaymentActionService;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.events.PaymentStaffActionProcessedEvent;
import com.jclinical.core.payments.PaymentQr;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StaffPaymentActionServiceTest {

    private static final String QR_TEXT = "0002010102122653codi-test-qr";
    private final PaymentWorld w = new PaymentWorld();
    private final UUID actionId = UUID.randomUUID();
    private AppointmentRequest request;
    private StaffPaymentActionService service;

    @BeforeEach
    void setUp() {
        request = w.awaitingPayment();
        service = new StaffPaymentActionService(w.requests, w.inbox, w.booking, w.events::publish, w.outbound,
                w.qrs, w.progress, w.clock);
    }

    private PaymentQrResendRequestedEvent event(UUID eventId, UUID intentId, Instant expiresAt) {
        return new PaymentQrResendRequestedEvent(eventId, w.clinicId, request.id(), intentId, actionId, expiresAt,
                w.clock.instant());
    }

    private void adopt(UUID intentId) {
        w.requests.byId.put(request.id(), request.paymentEventApplied(intentId, 1));
        w.progress.advance(intentId, 1, request.id(), PaymentProgressPhase.ISSUED, null);
    }

    @Test
    void enqueuesTheSameQrAsQrResendAndPublishesDeterministicSuccess() {
        Instant expiry = w.clock.instant().plus(Duration.ofMinutes(20));
        adopt(request.id());
        w.qrs.put(w.clinicId, new PaymentQr(request.id(), 1, QR_TEXT, expiry, 12_550));

        service.handle(event(UUID.randomUUID(), request.id(), expiry));

        assertEquals(1, w.outbound.sent.size());
        assertEquals("QR_RESEND", w.outbound.sent.getFirst().paymentMessageKind());
        assertTrue(w.outbound.sent.getFirst().reply().text().contains(QR_TEXT));
        PaymentStaffActionProcessedEvent result = result();
        assertEquals(PaymentStaffActionProcessedEvent.ENQUEUED, result.outcome());
        assertEquals(UUID.nameUUIDFromBytes((actionId + ":ENQUEUED").getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                result.eventId());
        assertFalse(result.toString().contains(QR_TEXT));
    }

    @Test
    void replayOfTheSameEventDoesNotEnqueueOrPublishTwice() {
        Instant expiry = w.clock.instant().plus(Duration.ofMinutes(20));
        adopt(request.id());
        w.qrs.put(w.clinicId, new PaymentQr(request.id(), 1, QR_TEXT, expiry, 12_550));
        PaymentQrResendRequestedEvent event = event(UUID.randomUUID(), request.id(), expiry);

        service.handle(event);
        service.handle(event);

        assertEquals(1, w.outbound.sent.size());
        assertEquals(1, w.events.byKey(DomainEventRoutingKeys.PAYMENT_STAFF_ACTION_PROCESSED).size());
    }

    @Test
    void reportsEveryBusinessOutcomeAndDoesNotSendWhenRejected() {
        Instant expiry = w.clock.instant().plus(Duration.ofMinutes(20));
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.NOT_ADOPTED, result().outcome());

        w.inbox.consumed.clear();
        adopt(request.id());
        w.requests.byId.put(request.id(), request.expired());
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.REQUEST_NOT_AWAITING, result().outcome());

        w.inbox.consumed.clear();
        w.requests.byId.put(request.id(), request.paymentEventApplied(request.id(), 1));
        w.progress.advance(request.id(), 1, request.id(), PaymentProgressPhase.ISSUED, null);
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.QR_NOT_FOUND, result().outcome());

        w.inbox.consumed.clear();
        w.qrs.put(w.clinicId, new PaymentQr(request.id(), 1, QR_TEXT, expiry, 12_550));
        service.handle(event(UUID.randomUUID(), request.id(), w.clock.instant().plusSeconds(120)));
        assertEquals(PaymentStaffActionProcessedEvent.QR_EXPIRING, result().outcome());
        assertTrue(w.outbound.sent.isEmpty());
    }

    @Test
    void validatesQrIdentityAndExpiryUsingStoredAndRequestedBounds() {
        Instant expiry = w.clock.instant().plus(Duration.ofMinutes(20));
        adopt(request.id());
        w.qrs.put(w.clinicId, new PaymentQr(request.id(), 2, QR_TEXT, expiry, 12_550));
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.QR_NOT_FOUND, result().outcome());

        w.inbox.consumed.clear();
        w.qrs.put(w.clinicId, new PaymentQr(request.id(), 1, QR_TEXT, expiry, 12_550));
        service.handle(event(UUID.randomUUID(), request.id(), w.clock.instant().plusSeconds(120)));
        assertEquals(PaymentStaffActionProcessedEvent.QR_EXPIRING, result().outcome());
        assertTrue(w.outbound.sent.isEmpty());
    }

    @Test
    void rejectsUnknownRequestIntentMismatchAndNonIssuedPhase() {
        Instant expiry = w.clock.instant().plus(Duration.ofMinutes(20));
        PaymentQrResendRequestedEvent unknownRequest = new PaymentQrResendRequestedEvent(UUID.randomUUID(), w.clinicId,
                UUID.randomUUID(), request.id(), actionId, expiry, w.clock.instant());
        service.handle(unknownRequest);
        assertEquals(PaymentStaffActionProcessedEvent.NOT_ADOPTED, result().outcome());

        w.inbox.consumed.clear();
        UUID adoptedIntent = UUID.randomUUID();
        w.requests.byId.put(request.id(), request.paymentEventApplied(adoptedIntent, 1));
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.NOT_ADOPTED, result().outcome());

        w.inbox.consumed.clear();
        w.requests.byId.put(request.id(), request.paymentEventApplied(request.id(), 1));
        w.progress.advance(request.id(), 1, request.id(), PaymentProgressPhase.FAILED, null);
        service.handle(event(UUID.randomUUID(), request.id(), expiry));
        assertEquals(PaymentStaffActionProcessedEvent.NOT_ADOPTED, result().outcome());
        assertTrue(w.outbound.sent.isEmpty());
    }

    @Test
    void malformedEventsAreRejectedBeforeInboxOrAnySideEffect() {
        assertThrows(IllegalArgumentException.class, () -> service.handle(null));
        PaymentQrResendRequestedEvent missingAction = new PaymentQrResendRequestedEvent(UUID.randomUUID(), w.clinicId,
                request.id(), request.id(), null, null, w.clock.instant());
        assertThrows(IllegalArgumentException.class, () -> service.handle(missingAction));
        assertTrue(w.inbox.consumed.isEmpty());
        assertTrue(w.events.published.isEmpty());
    }

    private PaymentStaffActionProcessedEvent result() {
        var published = w.events.byKey(DomainEventRoutingKeys.PAYMENT_STAFF_ACTION_PROCESSED);
        assertFalse(published.isEmpty());
        return (PaymentStaffActionProcessedEvent) published.getLast().payload();
    }
}
