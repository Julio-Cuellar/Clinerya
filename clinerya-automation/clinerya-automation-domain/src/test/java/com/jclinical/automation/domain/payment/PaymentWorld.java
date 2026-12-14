package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.domain.ports.out.ConsumedEventsPort;
import com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort;
import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort;
import com.jclinical.automation.domain.ports.out.PaymentProgressPort;
import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort.QrFailure;
import com.jclinical.automation.domain.ports.out.SlotAvailabilityPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.automation.domain.service.AppointmentRequestService;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.automation.domain.service.PaymentWindowPolicy;
import com.jclinical.core.payments.PaymentQr;
import com.jclinical.core.payments.PaymentQrPort;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Mundo en memoria para las pruebas de A4/A5: solicitudes, inbox, agenda, outbox, cola al paciente y alertas, con una
 * "transaccion" que revierte todo si algo lanza (ACK solo tras commit). Todas las dobles son thread-safe: la prueba
 * de carrera (IT-12 (vi)) las usa desde varios hilos.
 */
final class PaymentWorld {

    static final Instant START_INSTANT = Instant.parse("2026-12-14T15:00:00Z");
    static final LocalDateTime SLOT_START = LocalDateTime.of(2026, 12, 15, 10, 0);
    static final Duration SWEEP_MARGIN = Duration.ofMinutes(3);
    static final Duration WINDOW = Duration.ofMinutes(30);
    static final long DEPOSIT = 50_000L;

    final UUID clinicId = UUID.randomUUID();
    final UUID doctorId = UUID.randomUUID();
    final UUID patientId = UUID.randomUUID();

    final MutableClock clock = new MutableClock(START_INSTANT);
    final Requests requests = new Requests();
    final Inbox inbox = new Inbox();
    final Booking booking = new Booking(clock);
    final Events events = new Events();
    final Outbound outbound = new Outbound();
    final Alerts alerts = new Alerts();
    final Qrs qrs = new Qrs();
    final Progress progress = new Progress();

    final PaymentEventService service = new PaymentEventService(requests, inbox, booking, events::publish, outbound, alerts, qrs,
            new PaymentWindowPolicy(WINDOW, SWEEP_MARGIN, Duration.ofMinutes(1)), clock, progress);
    final AppointmentRequestService sweeper;

    PaymentWorld() {
        sweeper = new AppointmentRequestService(requests, booking, new NoSlots(), events::publish, request -> { }, clock);
        sweeper.setPaymentPolicy(new PaymentWindowPolicy(WINDOW, SWEEP_MARGIN, Duration.ofMinutes(1)));
    }

    /** Solicitud en AWAITING_PAYMENT recien aceptada: sin intento (0), sin intent, sin evento adoptado. */
    AppointmentRequest awaitingPayment() {
        UUID holdId = booking.newActiveHold(clinicId, doctorId, SLOT_START);
        AppointmentRequest pending = new AppointmentRequest(UUID.randomUUID(), clinicId, UUID.randomUUID(), patientId,
                "Ana López", "5215512345678", doctorId, "Dra. B", SLOT_START, SLOT_START.plusMinutes(30), holdId,
                Status.PENDING, List.of(), null, null, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), null,
                null, null);
        AppointmentRequest awaiting = pending.awaitingPayment(holdId, SLOT_START, SLOT_START.plusMinutes(30), DEPOSIT,
                clock.instant().plus(WINDOW), LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        requests.byId.put(awaiting.id(), awaiting);
        return awaiting;
    }

    AppointmentRequest current(UUID requestId) {
        return requests.byId.get(requestId);
    }

    /** Ejecuta la accion como una TX: si lanza, todo lo escrito (inbox, solicitud, agenda, outbox, cola) se revierte. */
    <T> T tx(Supplier<T> action) {
        Object[] snapshot = {requests.snapshot(), inbox.snapshot(), booking.snapshot(), events.snapshot(), outbound.snapshot()};
        try {
            return action.get();
        } catch (RuntimeException failure) {
            requests.restore(snapshot[0]);
            inbox.restore(snapshot[1]);
            booking.restore(snapshot[2]);
            events.restore(snapshot[3]);
            outbound.restore(snapshot[4]);
            throw failure;
        }
    }

    void tx(Runnable action) {
        tx(() -> {
            action.run();
            return null;
        });
    }

    // ---- dobles -------------------------------------------------------------------------------

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final class Requests implements AppointmentRequestRepositoryPort {
        final Map<UUID, AppointmentRequest> byId = new LinkedHashMap<>();
        final List<String> writes = new ArrayList<>();
        boolean loseNextCas;

        @Override
        public synchronized AppointmentRequest save(AppointmentRequest request) {
            byId.put(request.id(), request);
            return request;
        }

        @Override
        public synchronized Optional<AppointmentRequest> findByIdAndClinicId(UUID requestId, UUID clinicId) {
            return Optional.ofNullable(byId.get(requestId)).filter(found -> found.clinicId().equals(clinicId));
        }

        @Override
        public synchronized List<AppointmentRequest> findPendingByDoctor(UUID clinicId, UUID doctorStaffId) {
            return List.of();
        }

        @Override
        public synchronized List<AppointmentRequest> findOverdue(LocalDateTime cutoff) {
            return List.of();
        }

        @Override
        public synchronized boolean compareAndSet(Status expected, AppointmentRequest next) {
            AppointmentRequest current = byId.get(next.id());
            if (loseNextCas) {
                loseNextCas = false;
                return false;
            }
            if (current == null || current.status() != expected) {
                return false;
            }
            writes.add("cas:" + next.status());
            byId.put(next.id(), next);
            return true;
        }

        @Override
        public synchronized boolean compareAndSetPayment(Status expected, int expectedAttempt, UUID expectedIntentId,
                                                         AppointmentRequest next) {
            AppointmentRequest current = byId.get(next.id());
            if (loseNextCas) {
                loseNextCas = false;
                return false;
            }
            if (current == null || current.status() != expected || current.activeAttempt() != expectedAttempt
                    || !Objects.equals(current.activeIntentId(), expectedIntentId)) {
                return false;
            }
            writes.add("casPayment:" + next.status());
            byId.put(next.id(), next);
            return true;
        }

        @Override
        public synchronized List<AppointmentRequest> findAwaitingPaymentSweepable(Instant sweepCutoff) {
            return byId.values().stream()
                    .filter(request -> request.status() == Status.AWAITING_PAYMENT && !request.paymentEventAdopted()
                            && request.validUntil().isBefore(sweepCutoff))
                    .toList();
        }

        @Override
        public synchronized boolean expireIfSweepable(UUID requestId, UUID clinicId, Instant sweepCutoff) {
            AppointmentRequest current = byId.get(requestId);
            if (current == null || current.status() != Status.AWAITING_PAYMENT || current.paymentEventAdopted()
                    || !current.validUntil().isBefore(sweepCutoff)) {
                return false;
            }
            writes.add("cas:EXPIRED");
            byId.put(requestId, current.expired());
            return true;
        }

        synchronized Object snapshot() {
            return new Object[]{new LinkedHashMap<>(byId), new ArrayList<>(writes)};
        }

        @SuppressWarnings("unchecked")
        synchronized void restore(Object snapshot) {
            Object[] saved = (Object[]) snapshot;
            byId.clear();
            byId.putAll((Map<UUID, AppointmentRequest>) saved[0]);
            writes.clear();
            writes.addAll((List<String>) saved[1]);
        }
    }

    static final class Inbox implements ConsumedEventsPort {
        final Set<UUID> consumed = new HashSet<>();

        @Override
        public synchronized boolean markConsumed(UUID eventId) {
            return consumed.add(eventId);
        }

        synchronized Object snapshot() {
            return new HashSet<>(consumed);
        }

        @SuppressWarnings("unchecked")
        synchronized void restore(Object snapshot) {
            consumed.clear();
            consumed.addAll((Set<UUID>) snapshot);
        }
    }

    record Published(String routingKey, Object payload) {}

    static final class Events {
        final List<Published> published = new ArrayList<>();

        synchronized void publish(String routingKey, Object payload) {
            published.add(new Published(routingKey, payload));
        }

        synchronized List<Published> byKey(String routingKey) {
            return published.stream().filter(event -> event.routingKey().equals(routingKey)).toList();
        }

        synchronized Object snapshot() {
            return new ArrayList<>(published);
        }

        @SuppressWarnings("unchecked")
        synchronized void restore(Object snapshot) {
            published.clear();
            published.addAll((List<Published>) snapshot);
        }
    }

    static final class Outbound implements OutboundMessageQueuePort {
        final List<PatientNotification> sent = new ArrayList<>();
        RuntimeException failNext;

        @Override
        public synchronized void enqueue(PatientNotification notification) {
            if (failNext != null) {
                RuntimeException failure = failNext;
                failNext = null;
                throw failure;
            }
            sent.add(notification);
        }

        synchronized Object snapshot() {
            return new ArrayList<>(sent);
        }

        @SuppressWarnings("unchecked")
        synchronized void restore(Object snapshot) {
            sent.clear();
            sent.addAll((List<PatientNotification>) snapshot);
        }
    }

    record LateIssued(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber) {}

    record QrNotDelivered(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber, QrFailure reason) {}

    record QrLookup(UUID clinicId, UUID intentId) {}

    /** Puerto de lectura del QR (contrato de core): guarda por clinica y registra cada consulta. */
    static final class Qrs implements PaymentQrPort {
        final Map<UUID, PaymentQr> byIntent = new HashMap<>();
        final Map<UUID, UUID> clinicOfIntent = new HashMap<>();
        final List<QrLookup> lookups = new ArrayList<>();

        synchronized void put(UUID clinicId, PaymentQr qr) {
            byIntent.put(qr.intentId(), qr);
            clinicOfIntent.put(qr.intentId(), clinicId);
        }

        @Override
        public synchronized Optional<PaymentQr> findQr(UUID clinicId, UUID intentId) {
            lookups.add(new QrLookup(clinicId, intentId));
            return clinicId.equals(clinicOfIntent.get(intentId)) ? Optional.ofNullable(byIntent.get(intentId)) : Optional.empty();
        }
    }

    static final class Progress implements PaymentProgressPort {
        final Map<String, PaymentProgressPhase> phases = new HashMap<>();
        final Map<String, Instant> deadlines = new HashMap<>();
        private String key(UUID intent, int attempt) { return intent + ":" + attempt; }
        @Override public synchronized boolean advance(UUID intent, int attempt, UUID request, PaymentProgressPhase phase,
                                                       Instant deadline) {
            String key = key(intent, attempt);
            PaymentProgressPhase current = phases.get(key);
            if (current != null && current != PaymentProgressPhase.QUEUED) return current == phase;
            phases.put(key, phase);
            if (deadline != null) deadlines.put(key, deadline);
            return true;
        }
        @Override public synchronized boolean isCurrentQueued(UUID intent, int attempt, Instant now) {
            String key = key(intent, attempt);
            return phases.get(key) == PaymentProgressPhase.QUEUED && deadlines.get(key) != null
                    && deadlines.get(key).isAfter(now);
        }
        @Override public synchronized boolean isCurrentIssued(UUID intent, int attempt) {
            return phases.get(key(intent, attempt)) == PaymentProgressPhase.ISSUED;
        }
    }

    static final class Alerts implements PaymentEventAlertsPort {
        final List<LateIssued> lateIssued = new ArrayList<>();
        final List<QrNotDelivered> qrNotDelivered = new ArrayList<>();

        @Override
        public synchronized void qrNotDelivered(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber, QrFailure reason) {
            qrNotDelivered.add(new QrNotDelivered(clinicId, requestId, intentId, attemptNumber, reason));
        }

        @Override
        public synchronized void lateIssuedOnTerminalRequest(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber) {
            lateIssued.add(new LateIssued(clinicId, requestId, intentId, attemptNumber));
        }
    }

    enum HoldState { ACTIVE, RELEASED, CONSUMED }

    static final class Booking implements SlotBookingPort {
        record Held(UUID clinicId, UUID doctorStaffId, LocalDateTime start, LocalDateTime end, int minutes) {}

        final Map<UUID, Held> holds = new HashMap<>();
        final Map<UUID, HoldState> states = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        final Set<LocalDateTime> taken = new HashSet<>();
        final List<UUID> bookedHolds = new ArrayList<>();
        final UUID appointmentId = UUID.randomUUID();
        private final Clock clock;
        /** Rechazo de negocio de la agenda al reservar un pago confirmado (A5). */
        PaidBookingRejection rejectPaidBookingWith;
        RuntimeException technicalFailureOnBook;

        Booking(Clock clock) {
            this.clock = clock;
        }

        synchronized UUID newActiveHold(UUID clinicId, UUID doctorStaffId, LocalDateTime start) {
            UUID holdId = UUID.randomUUID();
            holds.put(holdId, new Held(clinicId, doctorStaffId, start, start.plusMinutes(30), 30));
            states.put(holdId, HoldState.ACTIVE);
            return holdId;
        }

        @Override
        public synchronized HoldInfo hold(UUID clinicId, UUID doctorStaffId, LocalDateTime start, LocalDateTime end,
                                          UUID reference, int holdMinutes) {
            calls.add("hold");
            boolean heldByOther = holds.entrySet().stream().anyMatch(entry -> states.get(entry.getKey()) == HoldState.ACTIVE
                    && entry.getValue().start().equals(start));
            if (taken.contains(start) || heldByOther) {
                throw new SlotNoLongerAvailableException();
            }
            UUID holdId = UUID.randomUUID();
            holds.put(holdId, new Held(clinicId, doctorStaffId, start, end, holdMinutes));
            states.put(holdId, HoldState.ACTIVE);
            return new HoldInfo(holdId, clock.instant().plus(Duration.ofMinutes(holdMinutes)));
        }

        @Override
        public synchronized HoldInfo renew(UUID clinicId, UUID holdId, Instant requestedExpiresAt) {
            calls.add("renew");
            return new HoldInfo(holdId, requestedExpiresAt);
        }

        @Override
        public synchronized void lockSchedule(UUID clinicId, UUID doctorStaffId) {
            calls.add("lock");
        }

        @Override
        public synchronized void release(UUID clinicId, UUID holdId) {
            calls.add("release:" + holdId);
            if (states.get(holdId) == HoldState.ACTIVE) {
                states.put(holdId, HoldState.RELEASED);
            }
        }

        @Override
        public synchronized UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason) {
            throw new UnsupportedOperationException("A5 usa bookPaidHold");
        }

        @Override
        public synchronized PaidBooking bookPaidHold(UUID clinicId, UUID holdId, UUID patientId, String reason, UUID serviceId) {
            calls.add("bookPaid:" + holdId);
            if (technicalFailureOnBook != null) {
                throw technicalFailureOnBook;
            }
            if (rejectPaidBookingWith != null) {
                return PaidBooking.rejected(rejectPaidBookingWith);
            }
            if (states.get(holdId) != HoldState.ACTIVE) {
                return PaidBooking.rejected(PaidBookingRejection.HOLD_RELEASED);
            }
            states.put(holdId, HoldState.CONSUMED);
            bookedHolds.add(holdId);
            return PaidBooking.booked(appointmentId);
        }

        @Override
        public synchronized Optional<UUID> doctorStaffIdOfUser(UUID clinicId, UUID userId) {
            return Optional.empty();
        }

        synchronized HoldState stateOf(UUID holdId) {
            return states.get(holdId);
        }

        synchronized long callsStartingWith(String prefix) {
            return calls.stream().filter(call -> call.startsWith(prefix)).count();
        }

        synchronized Object snapshot() {
            return new Object[]{new HashMap<>(holds), new HashMap<>(states), new ArrayList<>(calls), new ArrayList<>(bookedHolds)};
        }

        @SuppressWarnings("unchecked")
        synchronized void restore(Object snapshot) {
            Object[] saved = (Object[]) snapshot;
            holds.clear();
            holds.putAll((Map<UUID, Held>) saved[0]);
            states.clear();
            states.putAll((Map<UUID, HoldState>) saved[1]);
            calls.clear();
            calls.addAll((List<String>) saved[2]);
            bookedHolds.clear();
            bookedHolds.addAll((List<UUID>) saved[3]);
        }
    }

    static final class NoSlots implements SlotAvailabilityPort {
        @Override
        public List<AvailableSlot> availableSlots(UUID clinicId, UUID doctorStaffId, LocalDate from, int days, int limit) {
            return List.of();
        }
    }
}
