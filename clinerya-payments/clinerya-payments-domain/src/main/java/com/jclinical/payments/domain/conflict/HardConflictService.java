package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.PaymentIntentTransitions;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.LedgerAppendResult;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.CaseLogEntry;
import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.CaseOpenResult;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCasePort;
import com.jclinical.payments.domain.review.ReviewCaseType;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.REVIEW_REQUIRED;

/**
 * B14: registra cada pago liquidado en el ledger y resuelve los conflictos duros (E2, E3, F-09).
 *
 * <p><b>Idempotencia (I4, I6):</b> el {@code transaction_id} es la llave. Repetir la misma
 * transacción (re-notificación con otro {@code webhook-id}, replay, reproceso de la bandeja) devuelve
 * {@link ConflictResult.Outcome#ALREADY_RECORDED} sin duplicar fila ni caso; si sus campos
 * inmutables difieren falla con {@link LedgerImmutableFieldMismatchException}. Un {@code transaction_id}
 * distinto sobre un intent con pago ya registrado es {@code DUPLICATE}: ledger + caso, y el estado del
 * intent <b>no</b> cambia. Solo los conflictos duros ({@code SLOT_LOST}, {@code AMOUNT_MISMATCH},
 * pago tardío sobre un cobro vivo) pasan el intent a {@code REVIEW_REQUIRED}, con compare-and-set.
 *
 * <p><b>Orden y efectos:</b> todo ocurre en una transacción ({@link Atomic}) que toma primero la
 * fila del intent ({@code FOR UPDATE}); no abre llamadas HTTP. La transición feliz
 * ({@code ISSUED→RISK_PENDING}, {@code EXPIRED→RISK_PENDING}) y el outbox pertenecen a B8: este
 * servicio solo avisa con {@link ConflictResult#eligibleForRiskAssessment()}. Instantes UTC; montos
 * en centavos. No registra datos personales.
 */
public class HardConflictService {

    private final PaymentLedgerPort ledger;
    private final PaymentIntentPort intents;
    private final ReviewCasePort cases;
    private final HoldReadPort holds;
    private final Atomic atomic;
    private final Clock clock;
    private final Supplier<UUID> ids;
    private final CaseNotificationPort notifications;

    public HardConflictService(PaymentLedgerPort ledger, PaymentIntentPort intents, ReviewCasePort cases,
                               HoldReadPort holds, Atomic atomic, Clock clock, Supplier<UUID> ids) {
        this(ledger, intents, cases, holds, atomic, CaseNotificationPort.NONE, clock, ids);
    }

    /** Con aviso in-app de cada caso nuevo (se invoca dentro de la transacción: ver {@link CaseNotificationPort}). */
    public HardConflictService(PaymentLedgerPort ledger, PaymentIntentPort intents, ReviewCasePort cases,
                               HoldReadPort holds, Atomic atomic, CaseNotificationPort notifications, Clock clock,
                               Supplier<UUID> ids) {
        this.notifications = notifications;
        this.ledger = ledger;
        this.intents = intents;
        this.cases = cases;
        this.holds = holds;
        this.atomic = atomic;
        this.clock = clock;
        this.ids = ids;
    }

    /**
     * Registra el pago y aplica la política de conflictos. Es seguro llamarlo de nuevo con el mismo
     * pago.
     *
     * @throws IntentNotFoundException si el intent no existe
     * @throws PaymentObservationMismatchException si el {@code chargeId} no es el del intent
     * @throws PaymentNotApplicableException si el intent está en {@code ASSESSING}/{@code ISSUING}
     * @throws LedgerImmutableFieldMismatchException si el {@code transaction_id} ya existe con otros datos
     * @throws ConcurrentIntentChangeException si el intent cambió de estado durante la operación
     */
    public ConflictResult record(PaymentObservation payment) {
        return atomic.run(() -> doRecord(payment));
    }

    private ConflictResult doRecord(PaymentObservation payment) {
        IntentSnapshot intent = intents.lockAndFind(payment.intentId())
                .orElseThrow(() -> new IntentNotFoundException(payment.intentId()));
        if (intent.chargeId() != null && !intent.chargeId().equals(payment.chargeId())) {
            throw new PaymentObservationMismatchException(
                    "El pago no corresponde al cobro del intent " + intent.id());
        }
        PaymentTransaction candidate = new PaymentTransaction(payment.transactionId(), intent.id(), intent.clinicId(),
                payment.chargeId(), payment.amountCents(), payment.currency(), payment.paidAt(),
                TransactionClass.PRIMARY, payment.source());

        Optional<PaymentTransaction> existing = ledger.find(payment.transactionId());
        if (existing.isPresent()) {
            return replay(intent, existing.get(), candidate);
        }

        Classification decision = PaymentClassifier.classify(intent, payment, holdStillHeld(intent, payment));
        LedgerAppendResult appended = ledger.append(candidate.withClass(decision.transactionClass()));
        if (appended == LedgerAppendResult.PRIMARY_TAKEN) {
            // Otro pago ganó la carrera por la transacción primaria: este es el segundo (E2).
            decision = Classification.duplicate();
            appended = ledger.append(candidate.withClass(TransactionClass.DUPLICATE));
        }
        if (appended == LedgerAppendResult.ALREADY_RECORDED) {
            return replay(intent, ledger.find(payment.transactionId()).orElseThrow(), candidate);
        }

        ReviewCase opened = decision.caseType() == null ? null
                : openCase(intent, payment.transactionId(), decision.caseType());
        boolean moved = decision.reviewTrigger() != null && moveToReview(intent, decision.reviewTrigger(), decision.caseType());
        return new ConflictResult(ConflictResult.Outcome.RECORDED, decision.transactionClass(), decision.caseType(),
                opened == null ? null : opened.id(), moved, decision.eligibleForRiskAssessment());
    }

    /** La transacción ya está en el ledger: se verifican los campos inmutables y se garantiza su caso. */
    private ConflictResult replay(IntentSnapshot intent, PaymentTransaction existing, PaymentTransaction candidate) {
        List<String> diff = existing.differingImmutableFields(candidate);
        if (!diff.isEmpty()) {
            throw new LedgerImmutableFieldMismatchException(existing.transactionId(), diff);
        }
        List<ReviewCase> found = cases.findByTransaction(existing.transactionId());
        ReviewCase reviewCase = found.isEmpty() ? null : found.get(0);
        if (reviewCase == null) {
            ReviewCaseType type = switch (existing.transactionClass()) {
                case DUPLICATE -> ReviewCaseType.DUPLICATE;
                case LATE -> intent.status() == PaymentIntentStatus.CANCELLED
                        ? ReviewCaseType.LATE_CANCELLED : ReviewCaseType.LATE;
                case PRIMARY -> null;
            };
            if (type != null) {
                reviewCase = openCase(intent, existing.transactionId(), type);
            }
        }
        boolean eligible = existing.transactionClass() == TransactionClass.PRIMARY && reviewCase == null
                && existing.transactionId().equals(intent.primaryTransactionId())
                && PaymentClassifier.canAdvanceToRiskPending(intent.status());
        return new ConflictResult(ConflictResult.Outcome.ALREADY_RECORDED, existing.transactionClass(),
                reviewCase == null ? null : reviewCase.type(), reviewCase == null ? null : reviewCase.id(), false,
                eligible);
    }

    private boolean holdStillHeld(IntentSnapshot intent, PaymentObservation payment) {
        boolean late = intent.expiresAt() != null && payment.paidAt().isAfter(intent.expiresAt());
        if (!late) {
            return true;
        }
        if (intent.holdId() == null) {
            return false;
        }
        return !holds.find(intent.holdId()).isLostAt(clock.instant());
    }

    private ReviewCase openCase(IntentSnapshot intent, String transactionId, ReviewCaseType type) {
        Instant now = clock.instant();
        UUID caseId = ids.get();
        CaseOpenResult result = cases.openIfAbsent(
                ReviewCase.open(caseId, intent.clinicId(), intent.id(), transactionId, type, null, now),
                CaseLogEntry.opened(caseId, type, null, now));
        if (result.created()) {
            notifications.caseOpened(intent.clinicId(), result.reviewCase().id(), type);
        }
        return result.reviewCase();
    }

    /** @return {@code true} si este llamador hizo el CAS a {@code REVIEW_REQUIRED}. */
    private boolean moveToReview(IntentSnapshot intent, ReviewTrigger trigger, ReviewCaseType cause) {
        if (intent.status() == REVIEW_REQUIRED) {
            return false;
        }
        PaymentIntentTransitions.requireReviewAllowed(intent.status(), trigger);
        if (intents.compareAndSetStatus(intent.id(), intent.status(), REVIEW_REQUIRED, cause.name())) {
            return true;
        }
        PaymentIntentStatus actual = intents.lockAndFind(intent.id()).map(IntentSnapshot::status).orElse(null);
        if (actual == REVIEW_REQUIRED) {
            return false;
        }
        throw new ConcurrentIntentChangeException(intent.id(), intent.status(), actual);
    }
}
