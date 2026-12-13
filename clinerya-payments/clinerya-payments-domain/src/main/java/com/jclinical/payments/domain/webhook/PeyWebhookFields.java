package com.jclinical.payments.domain.webhook;

import java.time.Instant;
import java.util.UUID;

/**
 * Los únicos campos que se leen del cuerpo de Pey: tipo de evento, id de la transacción, id del
 * cobro, monto pagado en centavos, el {@code intentId} que Payments mandó como metadato al emitir
 * ({@code metadata.externalMetadata.intentId}; B8 lo usa para enlazar un intent en {@code UNKNOWN}) y
 * el instante de pago ({@code datePaid}, UTC). Todo lo demás se queda en el cuerpo crudo guardado.
 *
 * <p>{@code intentRef} y {@code paidAt} son nulos si el cuerpo no los trae o no son válidos: nunca se
 * adivinan.
 */
public record PeyWebhookFields(String eventType, String transactionId, String chargeId, Long paidAmountCents,
                               UUID intentRef, Instant paidAt) {

    /** Forma anterior (B7), sin referencia al intent ni fecha de pago. */
    public PeyWebhookFields(String eventType, String transactionId, String chargeId, Long paidAmountCents) {
        this(eventType, transactionId, chargeId, paidAmountCents, null, null);
    }

    /** Sin tipo o sin transacción no se puede conciliar: se guarda para revisión. */
    public boolean complete() {
        return eventType != null && !eventType.isBlank() && transactionId != null && !transactionId.isBlank();
    }
}
