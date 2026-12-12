package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.ProposedOption;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.ports.in.ExpireAppointmentRequestsUseCase;
import com.jclinical.automation.domain.ports.in.RespondAppointmentRequestUseCase;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.ChoiceResult;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import com.jclinical.automation.domain.ports.out.DoctorAlertPort;
import com.jclinical.automation.domain.ports.out.SlotAvailabilityPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort.HoldInfo;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.security.ClinicAccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Ciclo de vida de una solicitud de cita (CU-3). El paciente la envia desde la conversacion; solo el
 * medico asignado la acepta, la rechaza o propone otros horarios. Cada respuesta del medico (y el
 * vencimiento) se publica como {@link AppointmentRequestResolvedEvent} para que la conversacion del
 * paciente reaccione; la agenda solo se toca por {@link SlotBookingPort}.
 * <p>
 * Anticipo (plan de pagos, A1): si {@link DepositDecisionPort} exige anticipo, aceptar o elegir una opcion no
 * agenda; la solicitud pasa a {@code AWAITING_PAYMENT} por compare-and-set, tras renovar el apartado hasta
 * {@code ahora + ventana_de_pago}, y se emite {@code request.resolved(PAYMENT_REQUIRED)}. Orden de bloqueos de
 * §6.1 en todo mutador: bloqueo del medico, apartado, solicitud. Sin anticipo el comportamiento no cambia.
 */
public class AppointmentRequestService
        implements AppointmentRequestPort, RespondAppointmentRequestUseCase, ExpireAppointmentRequestsUseCase {

    private static final System.Logger LOG = System.getLogger(AppointmentRequestService.class.getName());

    static final int HOLD_MINUTES = (int) AppointmentRequest.RESPONSE_WINDOW.toMinutes();
    static final int MAX_PROPOSED_OPTIONS = 3;
    static final int PROPOSABLE_SEARCH_DAYS = 14;
    static final int MAX_PROPOSABLE_SLOTS = 30;
    static final int MAX_REASON_LENGTH = 500;
    static final String BOOKING_REASON = "Solicitada por WhatsApp";

    private final AppointmentRequestRepositoryPort requests;
    private final SlotBookingPort booking;
    private final SlotAvailabilityPort slots;
    private final DomainEventPublisherPort events;
    private final DoctorAlertPort alerts;
    private final Clock clock;

    private DepositDecisionPort deposits = request -> DepositDecision.NONE;
    private PaymentWindowPolicy paymentPolicy = PaymentWindowPolicy.defaults();
    private TransactionBoundary transactions = new TransactionBoundary() {
        @Override
        public <T> T execute(Supplier<T> action) {
            return action.get();
        }
    };

    /** Delimita una transaccion; el barrido ejecuta cada solicitud en la suya (E10, §6.1 regla 1). */
    public interface TransactionBoundary {
        <T> T execute(Supplier<T> action);
    }

    public AppointmentRequestService(AppointmentRequestRepositoryPort requests, SlotBookingPort booking,
                                     SlotAvailabilityPort slots, DomainEventPublisherPort events, DoctorAlertPort alerts,
                                     Clock clock) {
        this.requests = requests;
        this.booking = booking;
        this.slots = slots;
        this.events = events;
        this.alerts = alerts;
        this.clock = clock;
    }

    /** Por omision no cancela nada (motor anterior sin reprogramacion); el agente conecta la agenda. */
    private com.jclinical.automation.domain.ports.out.AppointmentCancellationPort cancellation = (clinic, appointment, patient, reason) -> { };

    /** Por omision nunca exige anticipo. La politica real la entrega Payments (B2/A3). */
    public void setDepositDecision(DepositDecisionPort deposits) {
        this.deposits = deposits;
    }

    public void setPaymentPolicy(PaymentWindowPolicy paymentPolicy) {
        this.paymentPolicy = paymentPolicy;
    }

    /** Por omision no abre transacciones (el barrido corre en la del llamador). */
    public void setTransactionBoundary(TransactionBoundary transactions) {
        this.transactions = transactions;
    }

    public void setAppointmentCancellation(com.jclinical.automation.domain.ports.out.AppointmentCancellationPort cancellation) {
        this.cancellation = cancellation;
    }

    /**
     * Reprogramar: cuando la nueva cita queda agendada, la original se cancela. Si la original ya no se
     * puede cancelar (ya paso o ya estaba cancelada), la nueva cita sigue en pie: no hay nada que deshacer.
     */
    private void cancelReplaced(AppointmentRequest request, LocalDateTime newStart) {
        if (request.replacesAppointmentId() == null) {
            return;
        }
        try {
            cancellation.cancel(request.clinicId(), request.replacesAppointmentId(), request.patientId(),
                    "reprogramada al " + SlotLabel.of(newStart));
        } catch (com.jclinical.automation.domain.ports.out.AppointmentCancellationPort.NotCancellableException alreadyGone) {
            // La original ya no estaba vigente; la nueva cita es la que cuenta.
        }
    }

    // ---- paciente ---------------------------------------------------------------------------

    @Override
    public UUID submit(NewAppointmentRequest request) {
        UUID requestId = UUID.randomUUID();
        UUID holdId = booking.hold(request.clinicId(), request.doctorStaffId(), request.start(), request.end(),
                requestId, HOLD_MINUTES).holdId();
        AppointmentRequest saved = requests.save(new AppointmentRequest(requestId, request.clinicId(),
                request.conversationId(), request.patientId(), request.patientName(), request.patientPhone(),
                request.doctorStaffId(), request.doctorName(), request.start(), request.end(), holdId, Status.PENDING,
                List.of(), null, null, now(), null, request.replacesAppointmentId(), request.serviceId()));
        alerts.newRequest(saved);
        return requestId;
    }

    @Override
    public UUID chooseOption(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end) {
        return choose(clinicId, requestId, start, end).appointmentId();
    }

    /**
     * Elegir una opcion propuesta. Con anticipo (C-3/C-5), en una sola TX: bloqueo del medico, renueva primero el
     * apartado elegido a {@code ahora + ventana_de_pago}; solo si la renovacion tiene exito libera las demas
     * (por id de apartado, O-L), y el CAS {@code OPTIONS_PROPOSED -> AWAITING_PAYMENT} actualiza
     * {@code hold_id}, {@code start} y {@code end}, limpia las opciones y emite
     * {@code request.resolved(PAYMENT_REQUIRED)}. Si el apartado elegido ya vencio la opcion se trata como ocupada
     * ({@link SlotNoLongerAvailableException}) y la solicitud sigue en OPTIONS_PROPOSED (O-O).
     */
    @Override
    public ChoiceResult choose(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end) {
        AppointmentRequest request = find(clinicId, requestId);
        if (request.status() != Status.OPTIONS_PROPOSED || request.isOverdueAt(now())) {
            throw new SlotNoLongerAvailableException("La propuesta del médico ya no está vigente.");
        }
        ProposedOption chosen = request.proposedOptions().stream()
                .filter(option -> option.start().equals(start) && option.end().equals(end))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Ese horario no está entre las opciones propuestas."));

        booking.lockSchedule(clinicId, request.doctorStaffId());
        DepositDecision deposit = depositFor(request);
        if (deposit.required()) {
            HoldInfo renewed = renewForPayment(clinicId, chosen.holdId());
            request.proposedOptions().stream()
                    .filter(option -> !option.holdId().equals(chosen.holdId()))
                    .sorted(Comparator.comparing(ProposedOption::holdId))
                    .forEach(option -> booking.release(clinicId, option.holdId()));
            AppointmentRequest awaiting = request.awaitingPayment(chosen.holdId(), chosen.start(), chosen.end(),
                    deposit.depositCents(), renewed.expiresAt(), now());
            if (!requests.compareAndSet(Status.OPTIONS_PROPOSED, awaiting)) {
                throw new SlotNoLongerAvailableException("La propuesta del médico ya no está vigente.");
            }
            publish(awaiting, Outcome.PAYMENT_REQUIRED, List.of());
            return ChoiceResult.pendingPayment();
        }

        UUID appointmentId = booking.book(clinicId, chosen.holdId(), request.patientId(), BOOKING_REASON, request.serviceId());
        request.proposedOptions().stream()
                .filter(option -> !option.holdId().equals(chosen.holdId()))
                .forEach(option -> booking.release(clinicId, option.holdId()));
        if (!requests.compareAndSet(Status.OPTIONS_PROPOSED, request.booked(appointmentId, now()))) {
            throw new SlotNoLongerAvailableException("La propuesta del médico ya no está vigente.");
        }
        cancelReplaced(request, start);
        return ChoiceResult.booked(appointmentId);
    }

    @Override
    public void declineOptions(UUID clinicId, UUID requestId) {
        AppointmentRequest request = find(clinicId, requestId);
        if (request.status() != Status.OPTIONS_PROPOSED) {
            return;
        }
        request.proposedOptions().forEach(option -> booking.release(clinicId, option.holdId()));
        requests.save(request.declined());
    }

    // ---- medico -----------------------------------------------------------------------------

    @Override
    public List<AppointmentRequest> listPending(UUID actingUserId, UUID clinicId) {
        if (actingUserId == null) {
            return List.of();
        }
        LocalDateTime now = now();
        return booking.doctorStaffIdOfUser(clinicId, actingUserId)
                .map(doctorStaffId -> requests.findPendingByDoctor(clinicId, doctorStaffId).stream()
                        .filter(request -> !request.isOverdueAt(now))
                        .toList())
                .orElse(List.of());
    }

    @Override
    public List<AvailableSlot> proposableSlots(UUID actingUserId, UUID clinicId, UUID requestId) {
        AppointmentRequest request = pendingOfDoctor(actingUserId, clinicId, requestId);
        return slots.availableSlots(clinicId, request.doctorStaffId(), now().toLocalDate(),
                PROPOSABLE_SEARCH_DAYS, MAX_PROPOSABLE_SLOTS);
    }

    /**
     * El medico acepta. Con anticipo no agenda: bloqueo del medico, renueva el apartado y el CAS
     * {@code PENDING -> AWAITING_PAYMENT} emite {@code request.resolved(PAYMENT_REQUIRED)}; un
     * {@code renewHold} rechazado significa «la solicitud vencio», no un fallo tecnico. Sin anticipo agenda como
     * siempre, ahora con CAS {@code PENDING -> BOOKED} (E10).
     */
    @Override
    public AppointmentRequest accept(UUID actingUserId, UUID clinicId, UUID requestId) {
        AppointmentRequest request = pendingOfDoctor(actingUserId, clinicId, requestId);
        booking.lockSchedule(clinicId, request.doctorStaffId());
        DepositDecision deposit = depositFor(request);
        if (deposit.required()) {
            HoldInfo renewed;
            try {
                renewed = renewForPayment(clinicId, request.holdId());
            } catch (SlotNoLongerAvailableException expired) {
                throw new IllegalStateException("La solicitud venció: el horario apartado ya no está vigente.");
            }
            AppointmentRequest awaiting = request.awaitingPayment(request.holdId(), request.start(), request.end(),
                    deposit.depositCents(), renewed.expiresAt(), now());
            if (!requests.compareAndSet(Status.PENDING, awaiting)) {
                throw new IllegalStateException("Esta solicitud ya fue respondida.");
            }
            publish(awaiting, Outcome.PAYMENT_REQUIRED, List.of());
            return awaiting;
        }
        UUID appointmentId;
        try {
            appointmentId = booking.book(clinicId, request.holdId(), request.patientId(), BOOKING_REASON, request.serviceId());
        } catch (SlotNoLongerAvailableException refused) {
            throw new IllegalStateException(refused.getMessage());
        }
        AppointmentRequest booked = request.booked(appointmentId, now());
        if (!requests.compareAndSet(Status.PENDING, booked)) {
            throw new IllegalStateException("Esta solicitud ya fue respondida.");
        }
        cancelReplaced(request, request.start());
        publish(booked, Outcome.BOOKED, List.of());
        return booked;
    }

    @Override
    public AppointmentRequest reject(UUID actingUserId, UUID clinicId, UUID requestId, String reason) {
        String cleanReason = reason == null || reason.isBlank() ? null : reason.trim();
        if (cleanReason != null && cleanReason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("El motivo no puede pasar de " + MAX_REASON_LENGTH + " caracteres.");
        }
        AppointmentRequest request = pendingOfDoctor(actingUserId, clinicId, requestId);
        booking.release(clinicId, request.holdId());
        AppointmentRequest rejected = requests.save(request.rejected(cleanReason, now()));
        publish(rejected, Outcome.REJECTED, List.of());
        return rejected;
    }

    /**
     * Las opciones se apartan antes de soltar el cupo original: si alguna ya no esta libre, se
     * liberan las que se alcanzaron a apartar y la solicitud queda como estaba.
     */
    @Override
    public AppointmentRequest proposeOptions(UUID actingUserId, UUID clinicId, UUID requestId, List<AvailableSlot> options) {
        AppointmentRequest request = pendingOfDoctor(actingUserId, clinicId, requestId);
        validateProposal(request, options);

        List<ProposedOption> held = new ArrayList<>();
        for (AvailableSlot option : options) {
            try {
                UUID holdId = booking.hold(clinicId, request.doctorStaffId(), option.start(), option.end(),
                        request.id(), HOLD_MINUTES).holdId();
                held.add(new ProposedOption(holdId, option.start(), option.end()));
            } catch (SlotNoLongerAvailableException taken) {
                held.forEach(alreadyHeld -> booking.release(clinicId, alreadyHeld.holdId()));
                throw new IllegalStateException("Uno de los horarios propuestos ya no está disponible. Elige otros.");
            }
        }
        booking.release(clinicId, request.holdId());
        AppointmentRequest proposed = requests.save(request.optionsProposed(held, now()));
        publish(proposed, Outcome.OPTIONS_PROPOSED, List.copyOf(options));
        return proposed;
    }

    // ---- vencimiento ------------------------------------------------------------------------

    /**
     * Barrido de vencimientos (E10), una transaccion por solicitud. Toma PENDING y OPTIONS_PROPOSED vencidas por la
     * ventana de 24 h y AWAITING_PAYMENT con el predicado unico de I12
     * ({@code payment_event_adopted = FALSE AND ahora > valid_until + M_barrido}). Cada una: bloqueo del medico,
     * CAS a EXPIRED (si lo pierde no hay efectos), libera el apartado y publica el vencimiento. Un fallo en una
     * solicitud no detiene el barrido de las demas.
     *
     * @return cuantas solicitudes expiro
     */
    @Override
    public int expireOverdue() {
        LocalDateTime now = now();
        int expired = 0;
        for (AppointmentRequest request : requests.findOverdue(now.minus(AppointmentRequest.RESPONSE_WINDOW))) {
            if (request.isOverdueAt(now) && sweep(request, () -> expireOpen(request))) {
                expired++;
            }
        }
        Instant sweepCutoff = clock.instant().minus(paymentPolicy.sweepMargin());
        for (AppointmentRequest request : requests.findAwaitingPaymentSweepable(sweepCutoff)) {
            if (sweep(request, () -> expireAwaitingPayment(request, sweepCutoff))) {
                expired++;
            }
        }
        return expired;
    }

    private boolean sweep(AppointmentRequest request, Supplier<Boolean> expiry) {
        try {
            return Boolean.TRUE.equals(transactions.execute(expiry));
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "No se pudo vencer la solicitud {0}: {1}", request.id(),
                    failure.getClass().getSimpleName());
            return false;
        }
    }

    private boolean expireOpen(AppointmentRequest request) {
        booking.lockSchedule(request.clinicId(), request.doctorStaffId());
        if (!requests.compareAndSet(request.status(), request.expired())) {
            return false;
        }
        releaseHoldsOf(request);
        publish(request.expired(), Outcome.EXPIRED, List.of());
        return true;
    }

    private boolean expireAwaitingPayment(AppointmentRequest request, Instant sweepCutoff) {
        booking.lockSchedule(request.clinicId(), request.doctorStaffId());
        if (!requests.expireIfSweepable(request.id(), request.clinicId(), sweepCutoff)) {
            return false;
        }
        releaseHoldsOf(request);
        publish(request.expired(), Outcome.EXPIRED, List.of());
        return true;
    }

    // ---- utilidades -------------------------------------------------------------------------

    private AppointmentRequest pendingOfDoctor(UUID actingUserId, UUID clinicId, UUID requestId) {
        AppointmentRequest request = find(clinicId, requestId);
        UUID actingDoctor = actingUserId == null ? null : booking.doctorStaffIdOfUser(clinicId, actingUserId).orElse(null);
        if (!request.doctorStaffId().equals(actingDoctor)) {
            throw new ClinicAccessDeniedException("Solo el médico de la cita puede responder esta solicitud.");
        }
        if (request.status() != Status.PENDING) {
            throw new IllegalStateException("Esta solicitud ya fue respondida.");
        }
        if (request.isOverdueAt(now())) {
            throw new IllegalStateException("La solicitud venció: pasaron 24 horas sin respuesta.");
        }
        return request;
    }

    private AppointmentRequest find(UUID clinicId, UUID requestId) {
        return requests.findByIdAndClinicId(requestId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("La solicitud no existe."));
    }

    private static void validateProposal(AppointmentRequest request, List<AvailableSlot> options) {
        if (options == null || options.isEmpty() || options.size() > MAX_PROPOSED_OPTIONS) {
            throw new IllegalArgumentException("Propón entre 1 y " + MAX_PROPOSED_OPTIONS + " horarios.");
        }
        if (new HashSet<>(options).size() != options.size()) {
            throw new IllegalArgumentException("No repitas horarios en la propuesta.");
        }
        boolean includesRequested = options.stream()
                .anyMatch(option -> option.start().equals(request.start()) && option.end().equals(request.end()));
        if (includesRequested) {
            throw new IllegalArgumentException("Ese es el horario que pidió el paciente: acéptalo en lugar de proponerlo.");
        }
    }

    private void releaseHoldsOf(AppointmentRequest request) {
        if (request.status() == Status.PENDING || request.status() == Status.AWAITING_PAYMENT) {
            booking.release(request.clinicId(), request.holdId());
        } else {
            request.proposedOptions().forEach(option -> booking.release(request.clinicId(), option.holdId()));
        }
    }

    /** La regla «sin anticipo en reprogramaciones» (O-M) vive aqui: ningun adaptador puede contradecirla. */
    private DepositDecision depositFor(AppointmentRequest request) {
        if (request.replacesAppointmentId() != null) {
            return DepositDecision.NONE;
        }
        DepositDecision decision = deposits.decide(request);
        return decision == null ? DepositDecision.NONE : decision;
    }

    /** E13/I12: renueva el apartado al piso {@code ahora + ventana_de_pago}; un rechazo es «la solicitud vencio». */
    private HoldInfo renewForPayment(UUID clinicId, UUID holdId) {
        return booking.renew(clinicId, holdId, clock.instant().plus(paymentPolicy.paymentWindow()));
    }

    private void publish(AppointmentRequest request, Outcome outcome, List<AvailableSlot> options) {
        events.publish(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED, new AppointmentRequestResolvedEvent(
                UUID.randomUUID(), request.clinicId(), request.id(), request.conversationId(), outcome,
                request.doctorName(), request.start(), request.end(), request.rejectionReason(), options, now(),
                request.holdId(), request.doctorStaffId(), request.depositCents(), request.validUntil()));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
