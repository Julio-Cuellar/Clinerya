package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCaseType;

/**
 * Decisión pura sobre un pago: clase en el ledger, caso a abrir ({@code null} = ninguno), motivo del
 * paso a {@code REVIEW_REQUIRED} ({@code null} = el estado no cambia) y si el pago puede seguir al
 * flujo normal ({@code →RISK_PENDING}, que ejecuta B8, no B14).
 */
public record Classification(
        TransactionClass transactionClass,
        ReviewCaseType caseType,
        ReviewTrigger reviewTrigger,
        boolean eligibleForRiskAssessment) {

    static Classification duplicate() {
        return new Classification(TransactionClass.DUPLICATE, ReviewCaseType.DUPLICATE, null, false);
    }
}
