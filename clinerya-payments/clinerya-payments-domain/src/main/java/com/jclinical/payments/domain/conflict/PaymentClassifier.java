package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCaseType;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;

/**
 * Reglas de §4/E2/E3 como función pura (sin I/O), para probarlas por tabla.
 *
 * <ol>
 *   <li>{@code ASSESSING}/{@code ISSUING}: no aplicable (el webhook queda {@code RECEIVED}, F-04).</li>
 *   <li>Intent con pago ya registrado: la misma transacción es la primaria (sin caso); otra es
 *       {@code DUPLICATE} (ledger + caso, estado intacto).</li>
 *   <li>{@code CANCELLED}: {@code LATE_CANCELLED} con cualquier {@code paidAt}; {@code ISSUE_FAILED}
 *       y {@code CLOSED}: {@code LATE}; el estado no cambia.</li>
 *   <li>{@code paidAt > expires_at}: {@code LATE}; {@code SLOT_LOST} si el hold se perdió; pasa a
 *       revisión (salvo que ya esté en {@code PAID} o {@code REVIEW_REQUIRED}).</li>
 *   <li>Monto o moneda distintos: {@code PRIMARY} (el dinero entró) con caso
 *       {@code AMOUNT_MISMATCH}.</li>
 *   <li>Si no: {@code PRIMARY}; elegible solo desde {@code ISSUED}, {@code UNKNOWN} o {@code EXPIRED}
 *       ({@code paidAt ≤ expires_at}, inclusive).</li>
 * </ol>
 */
final class PaymentClassifier {

    private PaymentClassifier() {
    }

    /** @return {@code true} si un pago puntual desde ese estado puede seguir a {@code RISK_PENDING}. */
    static boolean canAdvanceToRiskPending(PaymentIntentStatus status) {
        return status == ISSUED || status == UNKNOWN || status == EXPIRED;
    }

    /**
     * @param holdStillHeld {@code false} si el hold de la solicitud ya no protege el horario; solo
     *        importa para un pago tardío
     * @throws PaymentNotApplicableException si el intent aún no tiene cobro emitido
     */
    static Classification classify(IntentSnapshot intent, PaymentObservation payment, boolean holdStillHeld) {
        PaymentIntentStatus status = intent.status();
        if (status == ASSESSING || status == ISSUING) {
            throw new PaymentNotApplicableException(status);
        }
        if (intent.hasRecordedPayment()) {
            if (payment.transactionId().equals(intent.primaryTransactionId())) {
                return new Classification(TransactionClass.PRIMARY, null, null, false);
            }
            return Classification.duplicate();
        }
        if (status == CANCELLED) {
            return new Classification(TransactionClass.LATE, ReviewCaseType.LATE_CANCELLED, null, false);
        }
        if (status == ISSUE_FAILED || status == CLOSED) {
            return new Classification(TransactionClass.LATE, ReviewCaseType.LATE, null, false);
        }
        boolean settled = status == PAID || status == REVIEW_REQUIRED;
        if (intent.expiresAt() != null && payment.paidAt().isAfter(intent.expiresAt())) {
            if (!holdStillHeld) {
                return new Classification(TransactionClass.LATE, ReviewCaseType.SLOT_LOST,
                        settled ? null : ReviewTrigger.SLOT_LOST, false);
            }
            return new Classification(TransactionClass.LATE, ReviewCaseType.LATE,
                    settled ? null : ReviewTrigger.LATE_PAYMENT, false);
        }
        if (payment.amountCents() != intent.amountCents() || !payment.currency().equals(intent.currency())) {
            return new Classification(TransactionClass.PRIMARY, ReviewCaseType.AMOUNT_MISMATCH,
                    settled ? null : ReviewTrigger.AMOUNT_MISMATCH, false);
        }
        if (settled) {
            // Dinero sin pago previo registrado sobre un intent ya resuelto: ledger + conciliación manual.
            return new Classification(TransactionClass.PRIMARY, ReviewCaseType.RECONCILIATION, null, false);
        }
        return new Classification(TransactionClass.PRIMARY, null, null, canAdvanceToRiskPending(status));
    }
}
