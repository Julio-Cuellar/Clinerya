package com.jclinical.payments.domain.webhook;

/**
 * Resumen de una pasada de {@link WebhookProcessingService#processPending}.
 *
 * @param processed filas tomadas en la pasada (suma de todas las demás)
 * @param advanced pagos que pasaron a {@code RISK_PENDING} con su evaluación encolada
 * @param recorded pagos vinculados y registrados en el ledger sin cambio de estado (duplicados, tardíos, …)
 * @param review intents movidos a {@code REVIEW_REQUIRED}
 * @param deferred filas que esperan a que exista el cobro ({@code ASSESSING}/{@code ISSUING})
 * @param noIntent filas cuyo cobro no corresponde a ningún intent (se reintenta hasta el máximo)
 * @param failed filas que fallaron (permanentes o por error técnico revertido)
 */
public record DispatchReport(int processed, int advanced, int recorded, int review, int deferred, int noIntent,
                             int failed) {
}
