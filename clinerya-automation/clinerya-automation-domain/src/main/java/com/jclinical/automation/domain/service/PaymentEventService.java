package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.ports.in.HandlePaymentEventsUseCase;
import com.jclinical.automation.domain.ports.in.RetryPaymentUseCase;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.domain.ports.out.ConsumedEventsPort;
import com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort;
import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort.HoldInfo;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.core.events.PaymentRetryRequestedEvent;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Consumidores de los eventos de pago de Payments (A4) y accion de reintento. Corre dentro de UNA transaccion local
 * que abre el adaptador (inbox + solicitud + agenda + outbox + cola al paciente comparten commit; el ACK de Rabbit es
 * posterior) y respeta el orden global de bloqueos de §6.1: medico, apartado, solicitud.
 * <p>
 * Todo evento: (1) valida su forma, (2) se registra en el inbox ({@code consumed_events}); un replay es no-op,
 * (3) toma el bloqueo del medico y relee la solicitud, (4) decide con {@link PaymentAdoption} y (5) aplica un CAS que
 * ademas verifica {@code active_attempt}/{@code active_intent_id} leidos. Si el CAS pierde la carrera (contra el barrido
 * u otro evento) se relee y se decide de nuevo; tras {@value #MAX_CAS_ATTEMPTS} intentos se lanza un error tecnico y la
 * transaccion revierte (el inbox tambien), asi el redelivery lo reaplica. Solo el evento que gana el CAS produce
 * efectos. Todo evento aplicado deja {@code payment_event_adopted = TRUE}. Los logs llevan solo ids (I9).
 */
public class PaymentEventService implements HandlePaymentEventsUseCase, RetryPaymentUseCase {

    private static final System.Logger LOG = System.getLogger(PaymentEventService.class.getName());

    static final int MAX_CAS_ATTEMPTS = 3;

    /** Solicitudes sin cita que ya no pueden cobrar: un {@code issued} que llega aqui deja un QR cobrable sin reserva. */
    private static final Set<Status> TERMINAL_WITHOUT_APPOINTMENT = Set.of(Status.EXPIRED, Status.REJECTED, Status.DECLINED);

    /** Resultado de un paso: aplicado, descartado por no corresponder, o CAS perdido (hay que releer y decidir). */
    enum Step { APPLIED, NO_OP, LOST_CAS }

    private final AppointmentRequestRepositoryPort requests;
    private final ConsumedEventsPort inbox;
    private final SlotBookingPort booking;
    private final DomainEventPublisherPort events;
    private final OutboundMessageQueuePort outbound;
    private final PaymentEventAlertsPort alerts;
    private final PaymentWindowPolicy paymentPolicy;
    private final Clock clock;

    public PaymentEventService(AppointmentRequestRepositoryPort requests, ConsumedEventsPort inbox, SlotBookingPort booking,
                               DomainEventPublisherPort events, OutboundMessageQueuePort outbound,
                               PaymentEventAlertsPort alerts, PaymentWindowPolicy paymentPolicy, Clock clock) {
        this.requests = requests;
        this.inbox = inbox;
        this.booking = booking;
        this.events = events;
        this.outbound = outbound;
        this.alerts = alerts;
        this.paymentPolicy = paymentPolicy;
        this.clock = clock;
    }

    // ---- A4: issued / suspended / failed / retry.rejected -------------------------------------

    @Override
    public void onIssued(PaymentCodiIssuedEvent event) {
        consume("issued", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                request -> {
                    if (TERMINAL_WITHOUT_APPOINTMENT.contains(request.status())) {
                        // N-26: el barrido gano antes de que el issued llegara. No-op de estado, con alerta.
                        alerts.lateIssuedOnTerminalRequest(request.clinicId(), request.id(), event.intentId(),
                                event.attemptNumber());
                        return Step.NO_OP;
                    }
                    return applyToAwaiting(request, event.intentId(), event.attemptNumber(), "issued");
                });
    }

    @Override
    public void onSuspended(PaymentCodiSuspendedEvent event) {
        consume("suspended", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                request -> {
                    Step step = applyToAwaiting(request, event.intentId(), event.attemptNumber(), "suspended");
                    if (step == Step.APPLIED) {
                        notify(request, "Estamos verificando tu pago del anticipo. Te avisaremos por aquí en cuanto quede "
                                + "confirmado; mientras tanto tu horario sigue apartado.");
                    }
                    return step;
                });
    }

    @Override
    public void onFailed(PaymentCodiFailedEvent event) {
        consume("failed", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                request -> {
                    if (request.status() != Status.AWAITING_PAYMENT) {
                        return noOp("failed", request, "estado " + request.status());
                    }
                    if (!PaymentAdoption.decide(request, event.intentId(), event.attemptNumber()).applies()) {
                        return noOp("failed", request, "intento anterior u otro intent");
                    }
                    return close(request, event.attemptNumber(),
                            PaymentCodiFailedEvent.REQUEST_EXPIRED.equals(event.reason())
                                    ? "No alcanzamos a procesar tu anticipo a tiempo y el horario ya no está apartado. "
                                    + "Si quieres, te ayudamos a pedir un horario nuevo."
                                    : "No pudimos procesar tu anticipo y no se te hizo ningún cargo. Si quieres intentar de nuevo, "
                                    + "avísanos y lo reintentamos mientras el horario siga libre.");
                });
    }

    @Override
    public void onRetryRejected(PaymentRetryRejectedEvent event) {
        consume("retry.rejected", event.eventId(), event.clinicId(), event.requestId(), event.intentId(),
                event.attemptNumber(), request -> {
                    // CAS correlacionado: solo el comando que Automation mismo emitio (intent propuesto y numero de intento).
                    boolean correlated = request.status() == Status.AWAITING_PAYMENT
                            && event.intentId().equals(request.activeIntentId())
                            && event.attemptNumber() == request.activeAttempt();
                    if (!correlated) {
                        return noOp("retry.rejected", request, "no correlacionado");
                    }
                    return close(request, event.attemptNumber(),
                            "No pudimos iniciar un nuevo cobro en este momento y tu horario no quedó apartado. "
                                    + "Si quieres, escríbenos para intentarlo de nuevo.");
                });
    }

    // ---- accion de reintento --------------------------------------------------------------------

    @Override
    public RetryResult retry(UUID clinicId, UUID requestId) {
        AppointmentRequest unlocked = requests.findByIdAndClinicId(requestId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("La solicitud no existe."));
        booking.lockSchedule(clinicId, unlocked.doctorStaffId());
        AppointmentRequest request = requests.findByIdAndClinicId(requestId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("La solicitud no existe."));
        if (request.status() != Status.PAYMENT_FAILED || request.depositCents() == null) {
            throw new IllegalStateException("El pago solo se reintenta desde PAYMENT_FAILED.");
        }
        HoldInfo hold;
        try {
            hold = booking.hold(clinicId, request.doctorStaffId(), request.start(), request.end(), request.id(),
                    (int) paymentPolicy.paymentWindow().toMinutes());
        } catch (SlotNoLongerAvailableException taken) {
            notify(request, "Ese horario ya no está disponible. Si quieres, te ayudamos a pedir un horario nuevo.");
            return RetryResult.SLOT_UNAVAILABLE;
        }
        UUID proposedIntent = UUID.randomUUID();
        int attempt = request.activeAttempt() + 1;
        AppointmentRequest next = request.paymentRetry(hold.holdId(), hold.expiresAt(), proposedIntent, attempt);
        if (!requests.compareAndSetPayment(Status.PAYMENT_FAILED, request.activeAttempt(), request.activeIntentId(), next)) {
            booking.release(clinicId, hold.holdId());
            throw new IllegalStateException("La solicitud ya fue procesada por otra operación.");
        }
        events.publish(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED, new PaymentRetryRequestedEvent(UUID.randomUUID(),
                clinicId, request.id(), proposedIntent, hold.holdId(), request.doctorStaffId(), attempt,
                request.depositCents(), hold.expiresAt(), clock.instant()));
        LOG.log(System.Logger.Level.INFO, "Reintento de pago solicitado request={0} attempt={1}", request.id(), attempt);
        return RetryResult.REQUESTED;
    }

    // ---- infraestructura comun -------------------------------------------------------------------

    /**
     * Plantilla de todo consumidor: forma valida, inbox, bloqueo del medico (§6.1), relectura y decision con CAS; relee
     * y decide de nuevo si el CAS pierde la carrera.
     */
    void consume(String kind, UUID eventId, UUID clinicId, UUID requestId, UUID intentId, int attemptNumber,
                 Function<AppointmentRequest, Step> step) {
        require(kind, eventId, clinicId, requestId, intentId, attemptNumber);
        if (!inbox.markConsumed(eventId)) {
            LOG.log(System.Logger.Level.DEBUG, "Evento de pago repetido kind={0} event={1}: sin efectos", kind, eventId);
            return;
        }
        AppointmentRequest unlocked = requests.findByIdAndClinicId(requestId, clinicId).orElse(null);
        if (unlocked == null) {
            LOG.log(System.Logger.Level.WARNING, "Evento de pago kind={0} para una solicitud desconocida request={1}", kind,
                    requestId);
            return;
        }
        booking.lockSchedule(clinicId, unlocked.doctorStaffId());
        for (int attempt = 1; attempt <= MAX_CAS_ATTEMPTS; attempt++) {
            AppointmentRequest request = requests.findByIdAndClinicId(requestId, clinicId).orElse(null);
            if (request == null) {
                return;
            }
            if (step.apply(request) != Step.LOST_CAS) {
                return;
            }
        }
        throw new IllegalStateException("Conflicto concurrente al aplicar el evento de pago " + kind + " de la solicitud "
                + requestId + "; se reintentara.");
    }

    private static void require(String kind, UUID eventId, UUID clinicId, UUID requestId, UUID intentId, int attemptNumber) {
        if (eventId == null || clinicId == null || requestId == null || intentId == null || attemptNumber < 1) {
            throw new IllegalArgumentException("Evento de pago " + kind + " malformado: faltan ids o attemptNumber < 1.");
        }
    }

    /** Aplica un evento que solo mueve metadatos del intento (issued, suspended): exige {@code AWAITING_PAYMENT}. */
    private Step applyToAwaiting(AppointmentRequest request, UUID intentId, int attemptNumber, String kind) {
        if (request.status() != Status.AWAITING_PAYMENT) {
            return noOp(kind, request, "estado " + request.status());
        }
        if (!PaymentAdoption.decide(request, intentId, attemptNumber).applies()) {
            return noOp(kind, request, "intento anterior u otro intent");
        }
        return cas(request, request.paymentEventApplied(intentId, attemptNumber));
    }

    /** Cierra el intento: {@code -> PAYMENT_FAILED}, libera el apartado y avisa al paciente (solo si gana el CAS). */
    private Step close(AppointmentRequest request, int attemptNumber, String message) {
        Step step = cas(request, request.paymentFailed(attemptNumber));
        if (step == Step.APPLIED) {
            booking.release(request.clinicId(), request.holdId());
            notify(request, message);
        }
        return step;
    }

    private Step cas(AppointmentRequest current, AppointmentRequest next) {
        return requests.compareAndSetPayment(current.status(), current.activeAttempt(), current.activeIntentId(), next)
                ? Step.APPLIED : Step.LOST_CAS;
    }

    private Step noOp(String kind, AppointmentRequest request, String reason) {
        LOG.log(System.Logger.Level.DEBUG, "Evento de pago kind={0} sin efecto request={1}: {2}", kind, request.id(), reason);
        return Step.NO_OP;
    }

    private void notify(AppointmentRequest request, String text) {
        outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(), OutboundReply.text(text)));
    }
}
