package com.jclinical.payments.domain.fraud;

/**
 * Bitácora de evaluaciones POST_WEBHOOK ({@code payments.fraud_reviews}, M2). La idempotencia la decide el índice
 * único {@code ux_fraud_reviews_post_webhook_correlation} (E6), no una lectura previa.
 */
public interface FraudReviewPort {

    /**
     * Guarda la evaluación si no se había guardado ya.
     *
     * @return {@code true} si la fila es nueva; {@code false} si ese {@code correlationEventId} ya estaba (el
     *         {@code completed} se entregó otra vez: no debe producir ningún efecto más)
     */
    boolean recordPostWebhook(FraudAssessmentPort.FraudAssessmentCompleted completed);
}
