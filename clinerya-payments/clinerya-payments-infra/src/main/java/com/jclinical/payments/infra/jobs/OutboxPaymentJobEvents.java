package com.jclinical.payments.infra.jobs;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.issuance.PaymentEventIds;
import com.jclinical.payments.domain.jobs.JobIntent;
import com.jclinical.payments.domain.jobs.PaymentJobEvents;

import java.time.Clock;
import java.util.Objects;

/**
 * Escribe en el outbox compartido ({@code clinerya-messaging}) los eventos de los jobs de B12, en la misma transaccion
 * del CAS que los origina (I5): no publican nada al broker y un rollback los descarta.
 *
 * <p>{@code failed} usa el mismo {@code eventId} que B6 ({@code UUIDv5(intentId, "failed")}): un intent llega a un estado
 * terminal una sola vez y el consumidor (A4) deduplica por ese id (I6). {@code suspended} usa
 * {@link DeterministicIds#suspendedEventId} ((intent, motivo)), el mismo esquema de B8/B9, para que un motivo nuevo no se
 * descarte como duplicado de uno anterior. Llevan {@code requestId}, {@code intentId} y {@code attemptNumber} (guarda de
 * A4/A5); nunca el {@code chargeId} ni datos personales (I9).
 */
public class OutboxPaymentJobEvents implements PaymentJobEvents {

    private static final String PURPOSE_FAILED = "failed";

    private final DomainEventPublisherPort publisher;
    private final Clock clock;

    public OutboxPaymentJobEvents(DomainEventPublisherPort publisher, Clock clock) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void suspended(JobIntent intent, String reason) {
        publisher.publish(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, new PaymentCodiSuspendedEvent(
                DeterministicIds.suspendedEventId(intent.id(), reason), intent.clinicId(), intent.requestId(),
                intent.id(), intent.attemptNumber(), reason, clock.instant()));
    }

    @Override
    public void failed(JobIntent intent, String reason) {
        publisher.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                PaymentEventIds.eventId(intent.id(), PURPOSE_FAILED), intent.clinicId(), intent.requestId(),
                intent.id(), intent.attemptNumber(), reason, clock.instant()));
    }
}
