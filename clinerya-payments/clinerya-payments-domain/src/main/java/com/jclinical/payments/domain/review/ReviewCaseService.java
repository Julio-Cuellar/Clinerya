package com.jclinical.payments.domain.review;

import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.PaymentIntentTransitions;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.CLOSED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.PAID;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.REVIEW_REQUIRED;

/**
 * B11: casos de revisión de pagos. Crea los casos de forma idempotente (por transacción y tipo, I4),
 * exige la disposición contable antes de resolver un caso con dinero, deja una bitácora de cada
 * acción y aplica el override D5 ({@code REVIEW_REQUIRED → PAID}) por compare-and-set.
 *
 * <p><b>Roles y tenant:</b> setDisposition, resolve, override y cierre exigen {@link CaseActor#administrator()};
 * todo caso se busca por {@code (clinicId, caseId)} y uno de otra clínica es {@link CaseNotFoundException}
 * (IDOR, §9). La capa web aporta el actor y la clínica del token.
 *
 * <p><b>Transacciones:</b> cada operación pública corre dentro de {@link Atomic}: el cambio de estado,
 * el caso, su bitácora, el encolado del outbox y el aviso son todo-o-nada. Montos en centavos, instantes
 * UTC, sin datos personales (las notas las escribe un administrador y no deben incluirlos).
 */
public class ReviewCaseService {

    /** Largo mínimo de una nota de resolución/override: evita «ok». Máximo: el de la columna. */
    static final int MIN_NOTE_LENGTH = 5;
    static final int MAX_NOTE_LENGTH = 1000;
    private static final String ADMIN_ROLE = "ADMIN";

    private final ReviewCasePort cases;
    private final PaymentIntentPort intents;
    private final PaymentLedgerPort ledger;
    private final PaymentOutboxPort outbox;
    private final CaseNotificationPort notifications;
    private final Atomic atomic;
    private final Clock clock;
    private final Supplier<UUID> ids;

    public ReviewCaseService(ReviewCasePort cases, PaymentIntentPort intents, PaymentLedgerPort ledger,
                             PaymentOutboxPort outbox, CaseNotificationPort notifications, Atomic atomic,
                             Clock clock, Supplier<UUID> ids) {
        this.cases = Objects.requireNonNull(cases, "cases");
        this.intents = Objects.requireNonNull(intents, "intents");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    // ---------------------------------------------------------------- F-06

    /**
     * Da su caso formal a los intents que ya estaban en {@code REVIEW_REQUIRED} sin ninguno (F-06). El
     * tipo sale de {@code failure_reason}; si no se reconoce, {@code RECONCILIATION}. Cuelga de la
     * transacción primaria si se conoce. Idempotente: un intent con caso no vuelve a salir.
     *
     * @param limit máximo de intents por llamada (lote)
     * @return cuántos casos se crearon
     */
    public int openMissingFormalCases(int limit) {
        List<IntentSnapshot> pending = atomic.run(() -> intents.findReviewRequiredWithoutCase(limit));
        int created = 0;
        for (IntentSnapshot candidate : pending) {
            Boolean opened = atomic.run(() -> openFormalCase(candidate.id()));
            if (opened) {
                created++;
            }
        }
        return created;
    }

    private boolean openFormalCase(UUID intentId) {
        Optional<IntentSnapshot> locked = intents.lockAndFind(intentId);
        if (locked.isEmpty() || locked.get().status() != REVIEW_REQUIRED) {
            return false;
        }
        IntentSnapshot intent = locked.get();
        return openCase(intent, intent.primaryTransactionId(), typeForFailureReason(intent.failureReason()), null)
                .created();
    }

    static ReviewCaseType typeForFailureReason(String failureReason) {
        if (failureReason == null) {
            return ReviewCaseType.RECONCILIATION;
        }
        return switch (failureReason.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "FRAUD_TIMEOUT" -> ReviewCaseType.FRAUD_TIMEOUT;
            case "RISK_REVIEW", "FRAUD_REVIEW" -> ReviewCaseType.FRAUD_REVIEW;
            case "RISK_BLOCKED", "FRAUD_BLOCK" -> ReviewCaseType.FRAUD_BLOCK;
            case "SLOT_LOST" -> ReviewCaseType.SLOT_LOST;
            case "AMOUNT_MISMATCH" -> ReviewCaseType.AMOUNT_MISMATCH;
            case "DUPLICATE" -> ReviewCaseType.DUPLICATE;
            case "LATE" -> ReviewCaseType.LATE;
            case "LATE_CANCELLED" -> ReviewCaseType.LATE_CANCELLED;
            default -> ReviewCaseType.RECONCILIATION;
        };
    }

    // ---------------------------------------------------------------- D-3

    /**
     * {@code appointment.booking.failed} (D-3). {@code SLOT_LOST}: abre el caso sobre la transacción
     * primaria y pasa el intent de {@code PAID} a {@code REVIEW_REQUIRED}. Cualquier otro motivo: caso
     * {@code BOOKING_FAILED} sin tocar el estado. Idempotente: un replay no crea ni mueve nada, aunque el
     * intent haya vuelto a {@code PAID} por override (el estado solo se mueve si el caso se crea ahora).
     *
     * @throws IntentNotFoundException si el intent no existe
     * @throws ConcurrentIntentChangeException si el intent cambió durante la operación
     */
    public BookingFailureOutcome onBookingFailed(BookingFailure failure) {
        Objects.requireNonNull(failure, "failure");
        return atomic.run(() -> {
            IntentSnapshot intent = intents.lockAndFind(failure.intentId())
                    .orElseThrow(() -> new IntentNotFoundException(failure.intentId()));
            ReviewCaseType type = failure.isSlotLost() ? ReviewCaseType.SLOT_LOST : ReviewCaseType.BOOKING_FAILED;
            CaseOpenResult result = openCase(intent, intent.primaryTransactionId(), type, null);
            boolean moved = false;
            if (result.created() && failure.isSlotLost() && intent.status() == PAID) {
                PaymentIntentTransitions.requireReviewAllowed(PAID, ReviewTrigger.SLOT_LOST);
                if (!intents.compareAndSetStatus(intent.id(), PAID, REVIEW_REQUIRED)) {
                    throw new ConcurrentIntentChangeException(intent.id(), PAID, currentStatus(intent.id()));
                }
                cases.appendLog(new CaseLogEntry(result.reviewCase().id(), "INTENT_REVIEW_REQUIRED", null, "SYSTEM",
                        PAID.name(), REVIEW_REQUIRED.name(), "SLOT_LOST", clock.instant()));
                moved = true;
            }
            return new BookingFailureOutcome(result.reviewCase().id(), result.created(), moved);
        });
    }

    // ---------------------------------------------------------------- consulta

    /** @return el caso si existe y es de esa clínica. */
    public Optional<ReviewCase> findCase(UUID clinicId, UUID caseId) {
        return cases.findById(caseId).filter(c -> c.clinicId().equals(clinicId));
    }

    /** @return casos abiertos de la clínica, los más antiguos primero. */
    public List<ReviewCase> listOpen(UUID clinicId, int limit) {
        return cases.findOpenByClinic(clinicId, limit);
    }

    /** @return la bitácora del caso, o vacía si el caso no es de esa clínica. */
    public List<CaseLogEntry> logOf(UUID clinicId, UUID caseId) {
        return findCase(clinicId, caseId).map(c -> cases.log(c.id())).orElse(List.of());
    }

    // ---------------------------------------------------------------- disposición y resolución

    /**
     * Registra la disposición contable de un caso con dinero (transacción primaria, duplicada o tardía).
     * Puede corregirse mientras el caso esté abierto.
     *
     * @throws NotAuthorizedException si el actor no es administrador
     * @throws CaseNotFoundException si el caso no existe o es de otra clínica
     * @throws CaseNotOpenException si el caso ya está resuelto
     * @throws IllegalArgumentException si el caso no tiene dinero o la nota excede el máximo
     */
    public void setDisposition(UUID clinicId, UUID caseId, CaseActor actor, AccountingDisposition disposition,
                               String note) {
        actor.requireAdministrator();
        Objects.requireNonNull(disposition, "disposition");
        requireMaxLength(note);
        atomic.run(() -> {
            ReviewCase current = requireOpenCase(clinicId, caseId);
            if (!current.hasMoney()) {
                throw new IllegalArgumentException("Un caso sin transacción no tiene disposición contable");
            }
            if (!cases.setDisposition(caseId, disposition)) {
                throw new CaseNotOpenException(caseId);
            }
            cases.appendLog(log(caseId, "DISPOSITION_SET", actor, null, null,
                    disposition.name() + (note == null || note.isBlank() ? "" : ": " + note)));
            return null;
        });
    }

    /**
     * Resuelve un caso. Con dinero asociado exige antes la disposición contable.
     *
     * @throws DispositionRequiredException si falta la disposición
     * @throws IllegalArgumentException si la nota es demasiado corta o larga
     */
    public void resolve(UUID clinicId, UUID caseId, CaseActor actor, String note) {
        actor.requireAdministrator();
        requireNote(note);
        atomic.run(() -> {
            resolveOpenCase(requireOpenCase(clinicId, caseId), actor, note);
            return null;
        });
    }

    // ---------------------------------------------------------------- override D5

    /**
     * Override D5: {@code REVIEW_REQUIRED → PAID} por compare-and-set, con nota. Precondición O-Q: solo si
     * hay un pago primario liquidado (transacción {@code PRIMARY} en el ledger, o {@code paid_at} y
     * {@code paid_amount_cents} en el intent). Encola {@code payment.codi.confirmed} en el outbox, fija la
     * disposición {@link AccountingDisposition#TICKET_AND_ENTRY} si el caso tiene dinero y no la tenía, y
     * resuelve el caso. Nada de esto ocurre si alguna parte falla.
     *
     * @throws OverrideRejectedException si incumple una precondición (ver {@link OverrideRejectedException.Reason})
     * @throws ConcurrentIntentChangeException si el intent cambió de estado antes del CAS
     */
    public void overrideToPaid(UUID clinicId, UUID caseId, CaseActor actor, String note) {
        actor.requireAdministrator();
        requireNote(note);
        atomic.run(() -> {
            ReviewCase current = requireOpenCase(clinicId, caseId);
            IntentSnapshot intent = intents.lockAndFind(current.intentId())
                    .orElseThrow(() -> new IntentNotFoundException(current.intentId()));
            if (intent.status() != REVIEW_REQUIRED) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.INTENT_NOT_IN_REVIEW);
            }
            if (!intent.hasRecordedPayment()) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.NO_SETTLED_PAYMENT);
            }
            if (current.hasMoney() && !current.transactionId().equals(intent.primaryTransactionId())) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.CASE_NOT_ON_PRIMARY);
            }
            if (current.disposition() != null && current.disposition() != AccountingDisposition.TICKET_AND_ENTRY) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.DISPOSITION_CONFLICT);
            }
            if (!intents.overrideReviewToPaid(intent.id())) {
                throw new ConcurrentIntentChangeException(intent.id(), REVIEW_REQUIRED, currentStatus(intent.id()));
            }
            IntentSnapshot paid = intents.lockAndFind(intent.id())
                    .orElseThrow(() -> new IntentNotFoundException(intent.id()));
            outbox.enqueueConfirmed(new ConfirmedPayment(paid.id(), paid.clinicId(), paid.appointmentRequestId(),
                    paid.holdId(), paid.attemptNumber(), paid.paidAmountCents(), paid.currency(), paid.paidAt(),
                    paid.primaryTransactionId(), true));
            if (current.hasMoney() && current.disposition() == null) {
                cases.setDisposition(caseId, AccountingDisposition.TICKET_AND_ENTRY);
            }
            cases.appendLog(log(caseId, "OVERRIDE_PAID", actor, REVIEW_REQUIRED.name(), PAID.name(), note));
            requireResolved(caseId, note);
            cases.appendLog(log(caseId, "RESOLVED", actor, OPEN_NAME, RESOLVED_NAME, note));
            return null;
        });
    }

    // ---------------------------------------------------------------- cierre sin pago

    /**
     * {@code REVIEW_REQUIRED → CLOSED} para un intent que nunca liquidó. Exige evidencia de que el QR ya no
     * es cobrable (p. ej. la consulta del cobro a Pey) y que no haya pago primario registrado: con dinero
     * liquidado el único camino es el override D5 o la disposición contable.
     *
     * @param evidence referencia breve de la evidencia (sin datos personales)
     * @param qrNoLongerCollectible confirmación explícita del administrador
     */
    public void closeUnpaid(UUID clinicId, UUID caseId, CaseActor actor, String note, String evidence,
                            boolean qrNoLongerCollectible) {
        actor.requireAdministrator();
        requireNote(note);
        if (evidence == null || evidence.isBlank()) {
            throw new IllegalArgumentException("La evidencia de que el QR ya no es cobrable es obligatoria");
        }
        if (!qrNoLongerCollectible) {
            throw new IllegalArgumentException("Debe confirmarse que el QR ya no es cobrable");
        }
        requireMaxLength(evidence);
        atomic.run(() -> {
            ReviewCase current = requireOpenCase(clinicId, caseId);
            IntentSnapshot intent = intents.lockAndFind(current.intentId())
                    .orElseThrow(() -> new IntentNotFoundException(current.intentId()));
            if (intent.status() != REVIEW_REQUIRED) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.INTENT_NOT_IN_REVIEW);
            }
            if (intent.hasRecordedPayment()) {
                throw new OverrideRejectedException(OverrideRejectedException.Reason.SETTLED_PAYMENT_EXISTS);
            }
            if (current.hasMoney() && current.disposition() == null) {
                throw new DispositionRequiredException(caseId);
            }
            if (!intents.compareAndSetStatus(intent.id(), REVIEW_REQUIRED, CLOSED)) {
                throw new ConcurrentIntentChangeException(intent.id(), REVIEW_REQUIRED, currentStatus(intent.id()));
            }
            cases.appendLog(log(caseId, "INTENT_CLOSED", actor, REVIEW_REQUIRED.name(), CLOSED.name(),
                    "evidencia: " + evidence));
            requireResolved(caseId, note);
            cases.appendLog(log(caseId, "RESOLVED", actor, OPEN_NAME, RESOLVED_NAME, note));
            return null;
        });
    }

    // ---------------------------------------------------------------- internos

    private static final String OPEN_NAME = ReviewCaseStatus.OPEN.name();
    private static final String RESOLVED_NAME = ReviewCaseStatus.RESOLVED.name();

    private CaseOpenResult openCase(IntentSnapshot intent, String transactionId, ReviewCaseType type, String note) {
        Instant now = clock.instant();
        UUID caseId = ids.get();
        CaseOpenResult result = cases.openIfAbsent(
                ReviewCase.open(caseId, intent.clinicId(), intent.id(), transactionId, type, note, now),
                CaseLogEntry.opened(caseId, type, note, now));
        if (result.created()) {
            notifications.caseOpened(intent.clinicId(), result.reviewCase().id(), type);
        }
        return result;
    }

    private ReviewCase requireOpenCase(UUID clinicId, UUID caseId) {
        ReviewCase found = findCase(clinicId, caseId).orElseThrow(() -> new CaseNotFoundException(caseId));
        if (found.status() != ReviewCaseStatus.OPEN) {
            throw new CaseNotOpenException(caseId);
        }
        return found;
    }

    private void resolveOpenCase(ReviewCase current, CaseActor actor, String note) {
        if (current.hasMoney() && current.disposition() == null) {
            throw new DispositionRequiredException(current.id());
        }
        requireResolved(current.id(), note);
        cases.appendLog(log(current.id(), "RESOLVED", actor, OPEN_NAME, RESOLVED_NAME, note));
    }

    private void requireResolved(UUID caseId, String note) {
        if (!cases.resolve(caseId, clock.instant(), note)) {
            throw new CaseNotOpenException(caseId);
        }
    }

    private PaymentIntentStatus currentStatus(UUID intentId) {
        return intents.lockAndFind(intentId).map(IntentSnapshot::status).orElse(null);
    }

    private CaseLogEntry log(UUID caseId, String action, CaseActor actor, String from, String to, String note) {
        return new CaseLogEntry(caseId, action, actor.staffId(), ADMIN_ROLE, from, to, note, clock.instant());
    }

    private static void requireNote(String note) {
        if (note == null || note.trim().length() < MIN_NOTE_LENGTH) {
            throw new IllegalArgumentException("La nota es obligatoria (mínimo " + MIN_NOTE_LENGTH + " caracteres)");
        }
        requireMaxLength(note);
    }

    private static void requireMaxLength(String text) {
        if (text != null && text.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException("El texto excede " + MAX_NOTE_LENGTH + " caracteres");
        }
    }
}
