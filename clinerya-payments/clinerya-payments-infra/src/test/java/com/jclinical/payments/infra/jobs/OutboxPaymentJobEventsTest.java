package com.jclinical.payments.infra.jobs;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.PaymentEventIds;
import com.jclinical.payments.domain.jobs.JobIntent;
import com.jclinical.payments.domain.jobs.JobReasons;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** B12: los eventos que los jobs mandan a Automation respetan el contrato de A4 (intentId y attemptNumber). */
class OutboxPaymentJobEventsTest {

    private static final Instant NOW = Instant.parse("2026-12-14T15:35:10Z");
    private static final JobIntent INTENT = new JobIntent(UUID.fromString("7f3c9d10-2222-4444-8888-1234567890cd"),
            UUID.fromString("2c8e1a40-1111-4444-8888-1234567890ab"), UUID.fromString("30000000-0000-0000-0000-000000000001"),
            3, PaymentIntentStatus.EXPIRED, PeyChargeMode.QR, "qr_secret_charge", NOW.minusSeconds(900), NOW.minusSeconds(60));

    private final List<String> keys = new ArrayList<>();
    private final List<Object> payloads = new ArrayList<>();
    private final DomainEventPublisherPort publisher = (key, payload) -> {
        keys.add(key);
        payloads.add(payload);
    };
    private final OutboxPaymentJobEvents events = new OutboxPaymentJobEvents(publisher, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void failedCarriesRequestIntentAndAttemptSoAutomationCanReleaseTheHoldOfThatAttempt() {
        events.failed(INTENT, JobReasons.PAYMENT_EXPIRED);

        assertEquals(List.of(DomainEventRoutingKeys.PAYMENT_CODI_FAILED), keys);
        assertEquals(new PaymentCodiFailedEvent(PaymentEventIds.eventId(INTENT.id(), "failed"), INTENT.clinicId(),
                INTENT.requestId(), INTENT.id(), 3, JobReasons.PAYMENT_EXPIRED, NOW), payloads.get(0));
    }

    @Test
    void failedUsesTheSameDeterministicIdAsB6SoAReplayOrAConcurrentInstanceIsDeduplicated() {
        events.failed(INTENT, JobReasons.PAYMENT_EXPIRED);
        events.failed(INTENT, JobReasons.PAYMENT_EXPIRED);

        assertEquals(((PaymentCodiFailedEvent) payloads.get(0)).eventId(), ((PaymentCodiFailedEvent) payloads.get(1)).eventId());
    }

    @Test
    void suspendedIsDeterministicPerIntentAndReasonSoADifferentReasonIsNotDroppedAsADuplicate() {
        events.suspended(INTENT, JobReasons.UNKNOWN_UNRESOLVED);
        events.suspended(INTENT, JobReasons.UNKNOWN_UNRESOLVED);
        events.suspended(INTENT, JobReasons.FRAUD_TIMEOUT);

        PaymentCodiSuspendedEvent first = (PaymentCodiSuspendedEvent) payloads.get(0);
        assertEquals(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, keys.get(0));
        assertEquals(DeterministicIds.suspendedEventId(INTENT.id(), JobReasons.UNKNOWN_UNRESOLVED), first.eventId());
        assertEquals(first.eventId(), ((PaymentCodiSuspendedEvent) payloads.get(1)).eventId());
        assertEquals(DeterministicIds.suspendedEventId(INTENT.id(), JobReasons.FRAUD_TIMEOUT),
                ((PaymentCodiSuspendedEvent) payloads.get(2)).eventId());
        assertEquals(3, first.attemptNumber());
        assertEquals(INTENT.requestId(), first.requestId());
    }

    @Test
    void noEventCarriesTheChargeId() {
        events.failed(INTENT, JobReasons.PAYMENT_EXPIRED);
        events.suspended(INTENT, JobReasons.INTENT_EXPIRED);

        for (Object payload : payloads) {
            assertEquals(false, payload.toString().contains("qr_secret_charge"));
        }
    }
}
