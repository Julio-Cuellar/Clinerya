package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCaseType;

import java.util.UUID;

/**
 * Resultado de {@link HardConflictService#record}. {@code eligibleForRiskAssessment} indica que el
 * pago es la transacción primaria, puntual y exacta y el intent está en {@code ISSUED},
 * {@code UNKNOWN} o {@code EXPIRED}: B8 puede aplicar el CAS a {@code RISK_PENDING}.
 */
public record ConflictResult(
        Outcome outcome,
        TransactionClass transactionClass,
        ReviewCaseType caseType,
        UUID caseId,
        boolean movedToReview,
        boolean eligibleForRiskAssessment) {

    public enum Outcome {
        /** La transacción se escribió en el ledger en esta llamada. */
        RECORDED,
        /** La transacción ya estaba en el ledger (re-notificación o reproceso): no se duplicó nada. */
        ALREADY_RECORDED
    }
}
