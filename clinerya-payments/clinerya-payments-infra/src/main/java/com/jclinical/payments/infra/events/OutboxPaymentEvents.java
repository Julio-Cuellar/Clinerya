package com.jclinical.payments.infra.events;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.review.PaymentOutboxPort;

import java.time.Clock;
import java.util.Objects;

/**
 * Outbox de Payments (I5): traduce lo que el dominio pide encolar a los eventos del contrato y los escribe con el
 * outbox compartido de {@code clinerya-messaging} ({@link DomainEventPublisherPort}). No publica nada al broker: la
 * fila nace en la <b>misma transacción</b> del cambio de estado (si esa transacción se revierte, el evento
 * desaparece) y el relay la entrega después con confirm.
 *
 * <p>Los {@code eventId} son deterministas ({@link DeterministicIds}): un mismo hecho vuelve a salir con el mismo
 * id y los consumidores (inbox por {@code eventId}, I6) lo deduplican. Los eventos no llevan datos personales (I9).
 */
public class OutboxPaymentEvents implements PaymentOutboxPort, PaymentEventsPort {

    /** Clave de enrutamiento de {@code fraud.assessment.requested} (contrato antifraude v1.0). */
    public static final String FRAUD_ASSESSMENT_REQUESTED = "fraud.assessment.requested";

    private final DomainEventPublisherPort publisher;
    private final Clock clock;

    public OutboxPaymentEvents(DomainEventPublisherPort publisher, Clock clock) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * {@code payment.codi.confirmed} (contrato congelado para A5 y B10). {@code occurredAt} es el instante de
     * encolado; {@code paidAt} el que informó Pey. Monto en centavos de MXN.
     */
    @Override
    public void enqueueConfirmed(ConfirmedPayment event) {
        publisher.publish(DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED, new PaymentCodiConfirmedEvent(
                DeterministicIds.confirmedEventId(event.intentId()), event.clinicId(), event.requestId(),
                event.intentId(), event.attemptNumber(), event.amountCents(), event.paidAt(), clock.instant()));
    }

    /** Se publica como {@link FraudAssessmentRequestedMessage}: instantes ISO-8601 como pide el contrato. */
    @Override
    public void enqueueFraudAssessmentRequested(FraudAssessmentRequested event) {
        publisher.publish(FRAUD_ASSESSMENT_REQUESTED, FraudAssessmentRequestedMessage.from(event));
    }

    @Override
    public void enqueueSuspended(SuspendedPayment event) {
        publisher.publish(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, new PaymentCodiSuspendedEvent(
                DeterministicIds.suspendedEventId(event.intentId(), event.reason()), event.clinicId(),
                event.requestId(), event.intentId(), event.attemptNumber(), event.reason(), clock.instant()));
    }
}
