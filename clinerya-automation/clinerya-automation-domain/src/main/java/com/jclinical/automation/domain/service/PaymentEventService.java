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
import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort.QrFailure;
import com.jclinical.automation.domain.ports.out.PaymentProgressPort;
import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort.HoldInfo;
import com.jclinical.automation.domain.ports.out.SlotBookingPort.PaidBooking;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.core.events.AppointmentBookingFailedEvent;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.core.events.PaymentRetryRequestedEvent;
import com.jclinical.core.payments.PaymentQr;
import com.jclinical.core.payments.PaymentQrPort;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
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

    /** TTL del apartado nuevo que reserva un pago tardio desde PAYMENT_FAILED: se consume en la misma TX. */
    private static final int PAID_HOLD_MINUTES = 1;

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
    private final PaymentQrPort qrs;
    private final PaymentWindowPolicy paymentPolicy;
    private final Clock clock;
    private final PaymentProgressPort progress;

    public PaymentEventService(AppointmentRequestRepositoryPort requests, ConsumedEventsPort inbox, SlotBookingPort booking,
                               DomainEventPublisherPort events, OutboundMessageQueuePort outbound,
                               PaymentEventAlertsPort alerts, PaymentQrPort qrs, PaymentWindowPolicy paymentPolicy,
                               Clock clock) {
        this(requests, inbox, booking, events, outbound, alerts, qrs, paymentPolicy, clock, null);
    }

    public PaymentEventService(AppointmentRequestRepositoryPort requests, ConsumedEventsPort inbox, SlotBookingPort booking,
                               DomainEventPublisherPort events, OutboundMessageQueuePort outbound,
                               PaymentEventAlertsPort alerts, PaymentQrPort qrs, PaymentWindowPolicy paymentPolicy,
                               Clock clock, PaymentProgressPort progress) {
        this.requests = requests;
        this.inbox = inbox;
        this.booking = booking;
        this.events = events;
        this.outbound = outbound;
        this.alerts = alerts;
        this.qrs = qrs;
        this.paymentPolicy = paymentPolicy;
        this.clock = clock;
        this.progress = progress;
    }

    @Override
    public void onQueued(PaymentCodiQueuedEvent event) {
        consume("queued", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                request -> {
                    if (request.status() != Status.AWAITING_PAYMENT
                            || !PaymentAdoption.decide(request, event.intentId(), event.attemptNumber()).applies()) {
                        return noOp("queued", request, "estado o intento no correlacionado");
                    }
                    if (progress != null && !progress.advance(event.intentId(), event.attemptNumber(), request.id(),
                            PaymentProgressPhase.QUEUED, event.acceptanceDeadline())) {
                        return noOp("queued", request, "fase posterior ya adoptada");
                    }
                    Step applied = cas(request, request.paymentEventApplied(event.intentId(), event.attemptNumber()));
                    if (applied != Step.APPLIED) return applied;
                    String text = "Estamos generando tu QR de anticipo. Te avisaremos por aquí cuando esté listo.";
                    outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(),
                            OutboundReply.text(text), null, null, List.of(text), event.intentId(),
                            event.attemptNumber(), event.acceptanceDeadline(), true, "PROGRESS"));
                    return Step.APPLIED;
                });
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
                    Step step = applyToAwaiting(request, event.intentId(), event.attemptNumber(), "issued");
                    if (step == Step.APPLIED) {
                        advancePhase(event.intentId(), event.attemptNumber(), request.id(), PaymentProgressPhase.ISSUED, null);
                        deliverQr(request, event);
                    }
                    return step;
                });
    }

    /**
     * A4b: entrega el cobro al paciente. Solo se llama cuando el {@code issued} gano el CAS de adopcion, asi que un
     * replay (inbox), un intento anterior u otro intent nunca llegan aqui. El evento no lleva el texto del QR
     * (contrato congelado): se lee por {@link PaymentQrPort}, con la clinica del evento. Si no hay QR entregable el
     * intento sigue adoptado (la solicitud no se barre) y se alerta; no se lanza, porque el redelivery no lo arreglaria.
     * La vigencia se muestra en la zona del reloj de Automation, la misma con la que se expresan los horarios.
     */
    private void deliverQr(AppointmentRequest request, PaymentCodiIssuedEvent event) {
        Optional<PaymentQr> found = qrs.findQr(request.clinicId(), event.intentId());
        if (found.isEmpty()) {
            qrNotDelivered(request, event, QrFailure.NOT_FOUND);
            return;
        }
        PaymentQr qr = found.get();
        if (qr.attemptNumber() != event.attemptNumber() || !qr.intentId().equals(event.intentId())) {
            qrNotDelivered(request, event, QrFailure.ATTEMPT_MISMATCH);
            return;
        }
        Instant validUntil = qr.expiresAt() != null ? qr.expiresAt() : event.expiresAt();
        if (validUntil == null || !validUntil.isAfter(clock.instant().plusSeconds(120))) {
            qrNotDelivered(request, event, QrFailure.EXPIRED);
            return;
        }
        LocalDateTime localValidUntil = validUntil == null ? null : LocalDateTime.ofInstant(validUntil, clock.getZone());
        String text = PaymentQrMessage.text(qr.amountCents(), localValidUntil, qr.qrPayload());
        if (text.length() > PaymentQrMessage.MAX_TEXT_LENGTH) {
            qrNotDelivered(request, event, QrFailure.TOO_LONG);
            return;
        }
        OutboundReply reply = qr.qrImagePng() == null ? OutboundReply.text(text)
                : OutboundReply.image(text, qr.qrImagePng(), PaymentQrMessage.caption(qr.amountCents(), localValidUntil));
        outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(), reply, null, null,
                List.of(PaymentQrMessage.singleLine(text)), event.intentId(), event.attemptNumber(), validUntil, false, "QR"));
        LOG.log(System.Logger.Level.INFO, "QR de cobro encolado request={0} attempt={1}", request.id(), event.attemptNumber());
    }

    private void qrNotDelivered(AppointmentRequest request, PaymentCodiIssuedEvent event, QrFailure reason) {
        alerts.qrNotDelivered(request.clinicId(), request.id(), event.intentId(), event.attemptNumber(), reason);
    }

    @Override
    public void onSuspended(PaymentCodiSuspendedEvent event) {
        consume("suspended", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                request -> {
                    Step step = applyToAwaiting(request, event.intentId(), event.attemptNumber(), "suspended");
                    if (step == Step.APPLIED) {
                        advancePhase(event.intentId(), event.attemptNumber(), request.id(), PaymentProgressPhase.SUSPENDED, null);
                        notify(request, "Estamos verificando tu pago del anticipo. Te avisaremos por aquí en cuanto quede "
                                + "confirmado; mientras tanto tu horario sigue apartado.", event.intentId(), event.attemptNumber());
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
                    Step closed = close(request, event.intentId(), event.attemptNumber(),
                            PaymentCodiFailedEvent.REQUEST_EXPIRED.equals(event.reason())
                                    ? "No alcanzamos a procesar tu anticipo a tiempo y el horario ya no está apartado. "
                                    + "Si quieres, te ayudamos a pedir un horario nuevo."
                                    : "No pudimos procesar tu anticipo y no se te hizo ningún cargo. Si quieres intentar de nuevo, "
                                    + "avísanos y lo reintentamos mientras el horario siga libre.");
                    if (closed == Step.APPLIED) advancePhase(event.intentId(), event.attemptNumber(), request.id(),
                            PaymentProgressPhase.FAILED, null);
                    return closed;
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
                    return close(request, event.intentId(), event.attemptNumber(),
                            "No pudimos iniciar un nuevo cobro en este momento y tu horario no quedó apartado. "
                                    + "Si quieres, escríbenos para intentarlo de nuevo.");
                });
    }

    // ---- A5: confirmed ----------------------------------------------------------------------------

    /**
     * Pago confirmado. Orden de §6.1: bloqueo del medico (en {@link #consume}), apartado (dentro de
     * {@code bookPaidHold}) y solicitud (CAS al final). El rechazo de negocio de la agenda llega como resultado, no
     * como excepcion: la TX hace commit del inbox, el CAS a {@code PAYMENT_BOOKING_FAILED} y el outbox de
     * {@code booking.failed}. Solo los errores tecnicos (y un CAS perdido tras reservar) lanzan y revierten todo.
     */
    @Override
    public void onConfirmed(PaymentCodiConfirmedEvent event) {
        consume("confirmed", event.eventId(), event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(),
                () -> publishBookingFailed(event.clinicId(), event.requestId(), event.intentId(), event.attemptNumber(), null,
                        AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE),
                request -> confirm(request, event));
    }

    private Step confirm(AppointmentRequest request, PaymentCodiConfirmedEvent event) {
        UUID intentId = event.intentId();
        int attempt = event.attemptNumber();
        boolean alreadyHandled = (request.status() == Status.BOOKED || request.status() == Status.PAYMENT_BOOKING_FAILED)
                && intentId.equals(request.activeIntentId());
        if (alreadyHandled) {
            return noOp("confirmed", request, "intent ya resuelto");
        }
        if (!isBookable(request, intentId, attempt)) {
            // F-01: nunca se descarta en silencio. Un pago de un intento anterior o de una solicitud ya cerrada es LATE.
            publishBookingFailed(request.clinicId(), request.id(), intentId, attempt, request.holdId(),
                    AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE);
            return Step.APPLIED;
        }
        UUID holdId = request.holdId();
        if (request.status() == Status.PAYMENT_FAILED) {
            // El apartado se libero al fallar el cobro: si el horario sigue libre se aparta de nuevo (no se revive uno liberado).
            try {
                holdId = booking.hold(request.clinicId(), request.doctorStaffId(), request.start(), request.end(), request.id(),
                        PAID_HOLD_MINUTES).holdId();
            } catch (SlotNoLongerAvailableException taken) {
                return failBooking(request, intentId, attempt, request.holdId(), "SLOT_TAKEN");
            }
        }
        PaidBooking result = booking.bookPaidHold(request.clinicId(), holdId, request.patientId(),
                AppointmentRequestService.BOOKING_REASON, request.serviceId());
        if (!result.isBooked()) {
            booking.release(request.clinicId(), holdId);
            return failBooking(request, intentId, attempt, holdId, result.rejection().name());
        }
        LocalDateTime now = LocalDateTime.now(clock);
        AppointmentRequest booked = request.bookedByPayment(holdId, result.appointmentId(), intentId, attempt, now);
        if (!requests.compareAndSetPayment(request.status(), request.activeAttempt(), request.activeIntentId(), booked)) {
            // La cita ya se creo en esta TX: no se puede releer y decidir otra vez. Se revierte todo y el redelivery decide.
            throw new IllegalStateException("La solicitud " + request.id() + " cambio mientras se agendaba el pago; se reintentara.");
        }
        events.publish(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED, new AppointmentRequestResolvedEvent(
                UUID.randomUUID(), booked.clinicId(), booked.id(), booked.conversationId(), Outcome.BOOKED, booked.doctorName(),
                booked.start(), booked.end(), null, List.of(), now, booked.holdId(), booked.doctorStaffId(),
                booked.depositCents(), booked.validUntil()));
        LOG.log(System.Logger.Level.INFO, "Pago confirmado agendado request={0} attempt={1}", request.id(), attempt);
        return Step.APPLIED;
    }

    /** Estados que aceptan un {@code confirmed}: AWAITING_PAYMENT (regla de adopcion) o PAYMENT_FAILED con {@code n == activeAttempt}. */
    private static boolean isBookable(AppointmentRequest request, UUID intentId, int attempt) {
        return switch (request.status()) {
            case AWAITING_PAYMENT -> PaymentAdoption.decide(request, intentId, attempt).applies();
            case PAYMENT_FAILED -> attempt == request.activeAttempt()
                    && (request.activeIntentId() == null || request.activeIntentId().equals(intentId));
            default -> false;
        };
    }

    private Step failBooking(AppointmentRequest request, UUID intentId, int attempt, UUID holdId, String reason) {
        AppointmentRequest failed = request.paymentBookingFailed(intentId, attempt);
        if (!requests.compareAndSetPayment(request.status(), request.activeAttempt(), request.activeIntentId(), failed)) {
            throw new IllegalStateException("La solicitud " + request.id() + " cambio al cerrar el pago; se reintentara.");
        }
        publishBookingFailed(request.clinicId(), request.id(), intentId, attempt, holdId, reason);
        notify(request, "Recibimos tu anticipo, pero no pudimos agendar el horario. La clínica revisará tu caso y te "
                + "contactará.", intentId, attempt);
        return Step.APPLIED;
    }

    /** {@code eventId} = UUIDv5 del intent: un confirmed duplicado produce el mismo id y se deduplica aguas abajo. */
    private void publishBookingFailed(UUID clinicId, UUID requestId, UUID intentId, int attempt, UUID holdId, String reason) {
        events.publish(DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED, new AppointmentBookingFailedEvent(
                DeterministicIds.uuidV5(intentId, DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED), clinicId, requestId,
                intentId, attempt, holdId, reason, Instant.now(clock)));
        LOG.log(System.Logger.Level.WARNING, "booking.failed request={0} intent={1} reason={2}", requestId, intentId, reason);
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
        consume(kind, eventId, clinicId, requestId, intentId, attemptNumber, () -> { }, step);
    }

    /** {@code whenUnknown} corre si la solicitud no existe (el pago confirmado nunca se descarta en silencio). */
    void consume(String kind, UUID eventId, UUID clinicId, UUID requestId, UUID intentId, int attemptNumber,
                 Runnable whenUnknown, Function<AppointmentRequest, Step> step) {
        require(kind, eventId, clinicId, requestId, intentId, attemptNumber);
        if (!inbox.markConsumed(eventId)) {
            LOG.log(System.Logger.Level.DEBUG, "Evento de pago repetido kind={0} event={1}: sin efectos", kind, eventId);
            return;
        }
        AppointmentRequest unlocked = requests.findByIdAndClinicId(requestId, clinicId).orElse(null);
        if (unlocked == null) {
            LOG.log(System.Logger.Level.WARNING, "Evento de pago kind={0} para una solicitud desconocida request={1}", kind,
                    requestId);
            whenUnknown.run();
            return;
        }
        booking.lockSchedule(clinicId, unlocked.doctorStaffId());
        for (int attempt = 1; attempt <= MAX_CAS_ATTEMPTS; attempt++) {
            AppointmentRequest request = requests.findByIdAndClinicId(requestId, clinicId).orElse(null);
            if (request == null) {
                whenUnknown.run();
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
    private Step close(AppointmentRequest request, UUID intentId, int attemptNumber, String message) {
        Step step = cas(request, request.paymentFailed(attemptNumber));
        if (step == Step.APPLIED) {
            booking.release(request.clinicId(), request.holdId());
            notify(request, message, intentId, attemptNumber);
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

    private void notify(AppointmentRequest request, String text, UUID intentId, int attemptNumber) {
        outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(), OutboundReply.text(text), null,
                null, List.of(text), intentId, attemptNumber, null, false, "NOTICE"));
    }

    private void notify(AppointmentRequest request, String text) {
        outbound.enqueue(new PatientNotification(request.clinicId(), request.patientPhone(), OutboundReply.text(text)));
    }

    private void advancePhase(UUID intentId, int attemptNumber, UUID requestId, PaymentProgressPhase phase, Instant deadline) {
        if (progress != null) progress.advance(intentId, attemptNumber, requestId, phase, deadline);
    }
}
