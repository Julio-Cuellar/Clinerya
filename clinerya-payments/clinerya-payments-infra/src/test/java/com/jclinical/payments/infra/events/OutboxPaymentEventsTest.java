package com.jclinical.payments.infra.events;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OutboxPaymentEventsTest {

    private static final UUID INTENT = UUID.fromString("7f3c9d10-2222-4444-8888-1234567890cd");
    private static final UUID CLINIC = UUID.fromString("2c8e1a40-1111-4444-8888-1234567890ab");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-14T15:35:10Z");
    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:29:05Z");

    private final List<String> keys = new ArrayList<>();
    private final List<Object> payloads = new ArrayList<>();
    private final DomainEventPublisherPort publisher = (key, payload) -> {
        keys.add(key);
        payloads.add(payload);
    };
    private final OutboxPaymentEvents events = new OutboxPaymentEvents(publisher, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void confirmedIsPublishedWithTheFrozenContractAndADeterministicEventId() {
        events.enqueueConfirmed(new ConfirmedPayment(INTENT, CLINIC, REQUEST, UUID.randomUUID(), 2, 15_000L, "MXN",
                PAID_AT, "tx_1", false));

        assertEquals(List.of(DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED), keys);
        assertEquals(new PaymentCodiConfirmedEvent(DeterministicIds.confirmedEventId(INTENT), CLINIC, REQUEST, INTENT,
                2, 15_000L, PAID_AT, NOW), payloads.get(0));
    }

    @Test
    void theSameConfirmedQueuedTwiceCarriesTheSameEventIdSoConsumersDeduplicate() {
        ConfirmedPayment confirmed = new ConfirmedPayment(INTENT, CLINIC, REQUEST, null, 1, 15_000L, "MXN", PAID_AT,
                "tx_1", true);

        events.enqueueConfirmed(confirmed);
        events.enqueueConfirmed(confirmed);

        assertEquals(((PaymentCodiConfirmedEvent) payloads.get(0)).eventId(),
                ((PaymentCodiConfirmedEvent) payloads.get(1)).eventId());
    }

    @Test
    void suspendedIsPublishedWithTheReasonCode() {
        events.enqueueSuspended(new SuspendedPayment(INTENT, CLINIC, REQUEST, 3, "FRAUD_REVIEW"));

        assertEquals(List.of(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED), keys);
        assertEquals(new PaymentCodiSuspendedEvent(DeterministicIds.suspendedEventId(INTENT, "FRAUD_REVIEW"), CLINIC,
                REQUEST, INTENT, 3, "FRAUD_REVIEW", NOW), payloads.get(0));
    }

    @Test
    void theFraudAssessmentRequestIsPublishedAsTheContractMessageOnItsRoutingKey() {
        FraudAssessmentPort.FraudAssessmentRequested requested = new FraudAssessmentPort.FraudAssessmentRequested("1.0",
                UUID.randomUUID(), OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC), "POST_WEBHOOK", CLINIC, INTENT,
                "tx_1", "msg_1", FraudAssessmentPort.Channel.QR, 15_000L, 15_000L, "MXN",
                FraudAssessmentPort.IntentStatus.ISSUED, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(PAID_AT, ZoneOffset.UTC), true,
                "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
                new FraudAssessmentPort.PostSignals(0, 1, 45_000L));

        events.enqueueFraudAssessmentRequested(requested);

        assertEquals(List.of("fraud.assessment.requested"), keys);
        assertEquals(FraudAssessmentRequestedMessage.from(requested), payloads.get(0));
    }

    @Test
    void aFailingPublisherPropagatesSoTheTransactionRollsBack() {
        OutboxPaymentEvents failing = new OutboxPaymentEvents((key, payload) -> {
            throw new IllegalStateException("outbox no disponible");
        }, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThrows(IllegalStateException.class, () -> failing.enqueueSuspended(
                new SuspendedPayment(INTENT, CLINIC, REQUEST, 1, "AMOUNT_MISMATCH")));
    }
}
