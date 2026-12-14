package com.jclinical.payments.domain.webhook;

/**
 * Los únicos campos que se leen del cuerpo de Pey: tipo de evento, id de la transacción, id del
 * cobro y monto pagado en centavos. Todo lo demás se queda en el cuerpo crudo guardado.
 */
public record PeyWebhookFields(String eventType, String transactionId, String chargeId, Long paidAmountCents) {

    /** Sin tipo o sin transacción no se puede conciliar: se guarda para revisión. */
    public boolean complete() {
        return eventType != null && !eventType.isBlank() && transactionId != null && !transactionId.isBlank();
    }
}
