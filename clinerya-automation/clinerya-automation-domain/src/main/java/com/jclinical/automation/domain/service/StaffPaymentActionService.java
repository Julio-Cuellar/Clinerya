package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.ports.in.HandleStaffPaymentActionsUseCase;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.domain.ports.out.ConsumedEventsPort;
import com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort;
import com.jclinical.automation.domain.ports.out.PaymentProgressPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.events.PaymentStaffActionProcessedEvent;
import com.jclinical.core.payments.PaymentQrPort;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/** Procesa el reenvío del QR vigente con inbox, bloqueo de agenda y outbox dentro de la transacción del listener. */
public final class StaffPaymentActionService implements HandleStaffPaymentActionsUseCase {

    private final AppointmentRequestRepositoryPort requests;
    private final ConsumedEventsPort inbox;
    private final SlotBookingPort booking;
    private final DomainEventPublisherPort events;
    private final PaymentQrDelivery qrDelivery;
    private final PaymentProgressPort progress;
    private final Clock clock;

    public StaffPaymentActionService(AppointmentRequestRepositoryPort requests, ConsumedEventsPort inbox,
                                     SlotBookingPort booking, DomainEventPublisherPort events,
                                     OutboundMessageQueuePort outbound, PaymentQrPort qrs,
                                     PaymentProgressPort progress, Clock clock) {
        this.requests = Objects.requireNonNull(requests, "requests");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.booking = Objects.requireNonNull(booking, "booking");
        this.events = Objects.requireNonNull(events, "events");
        this.qrDelivery = new PaymentQrDelivery(qrs, outbound, clock);
        this.progress = Objects.requireNonNull(progress, "progress");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void handle(PaymentQrResendRequestedEvent event) {
        validate(event);
        if (!inbox.markConsumed(event.eventId())) return;
        AppointmentRequest unlocked = requests.findByIdAndClinicId(event.requestId(), event.clinicId()).orElse(null);
        if (unlocked == null) {
            publish(event, PaymentStaffActionProcessedEvent.NOT_ADOPTED);
            return;
        }
        booking.lockSchedule(event.clinicId(), unlocked.doctorStaffId());
        AppointmentRequest request = requests.findByIdAndClinicId(event.requestId(), event.clinicId()).orElse(null);
        if (request == null || request.status() != Status.AWAITING_PAYMENT) {
            publish(event, PaymentStaffActionProcessedEvent.REQUEST_NOT_AWAITING);
            return;
        }
        if (!request.paymentEventAdopted() || !event.intentId().equals(request.activeIntentId())
                || request.activeAttempt() < 1
                || !progress.isCurrentIssued(event.intentId(), request.activeAttempt())) {
            publish(event, PaymentStaffActionProcessedEvent.NOT_ADOPTED);
            return;
        }
        PaymentQrDelivery.Result delivery = qrDelivery.enqueue(request, event.intentId(), request.activeAttempt(),
                event.qrExpiresAt(), "QR_RESEND");
        String outcome = switch (delivery) {
            case ENQUEUED -> PaymentStaffActionProcessedEvent.ENQUEUED;
            case EXPIRING -> PaymentStaffActionProcessedEvent.QR_EXPIRING;
            case NOT_FOUND, ATTEMPT_MISMATCH, TOO_LONG -> PaymentStaffActionProcessedEvent.QR_NOT_FOUND;
        };
        publish(event, outcome);
    }

    private void publish(PaymentQrResendRequestedEvent request, String outcome) {
        UUID resultId = UUID.nameUUIDFromBytes((request.actionId() + ":" + outcome).getBytes(StandardCharsets.UTF_8));
        events.publish(DomainEventRoutingKeys.PAYMENT_STAFF_ACTION_PROCESSED,
                new PaymentStaffActionProcessedEvent(resultId, request.clinicId(), request.intentId(), request.actionId(),
                        outcome, clock.instant()));
    }

    private static void validate(PaymentQrResendRequestedEvent event) {
        if (event == null || event.eventId() == null || event.clinicId() == null || event.requestId() == null
                || event.intentId() == null || event.actionId() == null) {
            throw new IllegalArgumentException("Evento de reenvío malformado: faltan identificadores.");
        }
    }
}
