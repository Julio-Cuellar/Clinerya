package com.jclinical.payments.domain.fraud;

import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentTransitions;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.tx.Atomic;

import java.util.Objects;
import java.util.Optional;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.RISK_PENDING;

/**
 * B9 (CLINYA-68, E6): consume {@code fraud.assessment.completed} (POST_WEBHOOK) y resuelve el intent que B8 dejó en
 * {@code RISK_PENDING}. Todo en una sola transacción ({@link Atomic}):
 * <ol>
 *   <li>guarda la evaluación en {@code fraud_reviews}; si ese {@code correlationEventId} ya estaba (entrega
 *       repetida o replay desde la DLQ) no hace nada más ({@link Outcome#ALREADY_PROCESSED});</li>
 *   <li>solo un intent en {@code RISK_PENDING} cambia de estado; en cualquier otro estado la evaluación queda
 *       registrada y no se confirma nada ({@link Outcome#NO_CHANGE});</li>
 *   <li>{@code ALLOW} y la revalidación del cobro primario del ledger (existe; mismo cobro, moneda y monto que lo
 *       esperado) ⇒ compare-and-set {@code RISK_PENDING → PAID}, que a la vez deja el cobro primario en las
 *       columnas del intent, y encola {@code payment.codi.confirmed};</li>
 *   <li>{@code REVIEW}/{@code BLOCK}, o una revalidación que falla ⇒ {@code REVIEW_REQUIRED} con
 *       {@code failure_reason} ({@code FRAUD_REVIEW}, {@code FRAUD_BLOCK}, {@code NO_PRIMARY_TRANSACTION},
 *       {@code AMOUNT_MISMATCH}) y {@code payment.codi.suspended}; el caso formal lo abre B11 (F-06).</li>
 * </ol>
 * <b>No escribe {@code payment_transactions}</b> (B14): solo lee la transacción primaria. No decide
 * {@code SLOT_LOST}: la disponibilidad del hold la decide A5 (F-04). Nunca confirma sin un pago exacto registrado.
 * Un error técnico revierte todo y se propaga para que el mensaje se reintente o termine en la DLQ.
 */
public class FraudCompletedService {

    /** Qué hizo el servicio con un {@code completed}. */
    public enum Outcome {
        /** {@code RISK_PENDING → PAID} y {@code confirmed} encolado. */
        PAID,
        /** {@code RISK_PENDING → REVIEW_REQUIRED} y {@code suspended} encolado. */
        REVIEW_REQUIRED,
        /** Evaluación registrada, el intent no estaba en {@code RISK_PENDING}: no cambia nada. */
        NO_CHANGE,
        /** Ese {@code completed} ya se había procesado: no cambia nada. */
        ALREADY_PROCESSED
    }

    private final FraudReviewPort reviews;
    private final PaymentIntentPort intents;
    private final PaymentLedgerPort ledger;
    private final IntentSettlementPort settlement;
    private final PaymentOutboxPort confirmedOutbox;
    private final PaymentEventsPort events;
    private final Atomic atomic;

    public FraudCompletedService(FraudReviewPort reviews, PaymentIntentPort intents, PaymentLedgerPort ledger,
                                 IntentSettlementPort settlement, PaymentOutboxPort confirmedOutbox,
                                 PaymentEventsPort events, Atomic atomic) {
        this.reviews = Objects.requireNonNull(reviews, "reviews");
        this.intents = Objects.requireNonNull(intents, "intents");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.settlement = Objects.requireNonNull(settlement, "settlement");
        this.confirmedOutbox = Objects.requireNonNull(confirmedOutbox, "confirmedOutbox");
        this.events = Objects.requireNonNull(events, "events");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
    }

    /**
     * @throws IntentNotFoundException si el intent no existe
     * @throws FraudAssessmentRejectedException si la evaluación es de otra clínica que el intent
     * @throws ConcurrentIntentChangeException si el intent cambió de estado durante la operación
     */
    public Outcome onCompleted(FraudAssessmentCompleted completed) {
        Objects.requireNonNull(completed, "completed");
        return atomic.run(() -> resolve(completed));
    }

    private Outcome resolve(FraudAssessmentCompleted completed) {
        IntentSnapshot intent = intents.lockAndFind(completed.paymentIntentId())
                .orElseThrow(() -> new IntentNotFoundException(completed.paymentIntentId()));
        if (!intent.clinicId().equals(completed.clinicId())) {
            throw new FraudAssessmentRejectedException("La evaluación no corresponde a la clínica del intent");
        }
        if (!reviews.recordPostWebhook(completed)) {
            return Outcome.ALREADY_PROCESSED;
        }
        if (intent.status() != RISK_PENDING) {
            return Outcome.NO_CHANGE;
        }
        Optional<PaymentTransaction> primary = ledger.findPrimary(intent.id());
        if (completed.decision() == Decision.REVIEW) {
            return review(intent, "FRAUD_REVIEW", primary.orElse(null));
        }
        if (completed.decision() == Decision.BLOCK) {
            return review(intent, "FRAUD_BLOCK", primary.orElse(null));
        }
        if (primary.isEmpty()) {
            return review(intent, "NO_PRIMARY_TRANSACTION", null);
        }
        if (!matchesExpected(intent, primary.get())) {
            return review(intent, "AMOUNT_MISMATCH", primary.get());
        }
        if (!settlement.markPaid(intent.id(), primary.get())) {
            throw concurrentChange(intent);
        }
        confirmedOutbox.enqueueConfirmed(new ConfirmedPayment(intent.id(), intent.clinicId(),
                intent.appointmentRequestId(), intent.holdId(), intent.attemptNumber(), primary.get().amountCents(),
                primary.get().currency(), primary.get().paidAt(), primary.get().transactionId(), false));
        return Outcome.PAID;
    }

    /** Revalidación: el cobro primario es del mismo cobro, en la misma moneda y por el monto exacto esperado. */
    private static boolean matchesExpected(IntentSnapshot intent, PaymentTransaction primary) {
        return primary.amountCents() == intent.amountCents()
                && primary.currency().equals(intent.currency())
                && (intent.chargeId() == null || intent.chargeId().equals(primary.chargeId()));
    }

    private Outcome review(IntentSnapshot intent, String reason, PaymentTransaction primary) {
        PaymentIntentTransitions.requireReviewAllowed(intent.status(), ReviewTrigger.FRAUD_REVIEW);
        if (!settlement.markReviewRequired(intent.id(), RISK_PENDING, reason, primary)) {
            throw concurrentChange(intent);
        }
        events.enqueueSuspended(new SuspendedPayment(intent.id(), intent.clinicId(), intent.appointmentRequestId(),
                intent.attemptNumber(), reason));
        return Outcome.REVIEW_REQUIRED;
    }

    private ConcurrentIntentChangeException concurrentChange(IntentSnapshot intent) {
        return new ConcurrentIntentChangeException(intent.id(), RISK_PENDING,
                intents.lockAndFind(intent.id()).map(IntentSnapshot::status).orElse(null));
    }
}
