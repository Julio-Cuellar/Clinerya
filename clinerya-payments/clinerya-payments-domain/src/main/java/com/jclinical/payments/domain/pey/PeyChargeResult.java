package com.jclinical.payments.domain.pey;

/** Resultado de emisión; Unknown nunca autoriza un reintento ciego. */
public sealed interface PeyChargeResult permits PeyChargeResult.Accepted, PeyChargeResult.Rejected, PeyChargeResult.Unknown {
    record Accepted(PeyCharge charge) implements PeyChargeResult { }
    /** Rechazo definitivo: el adaptador asegura que no se creó un cargo. */
    record Rejected(String reasonCode) implements PeyChargeResult { }
    /** Respuesta ambigua o timeout: Pey pudo crear el cobro. Nunca se reemite; se resuelve por webhook (metadata.intentId) o revisión manual. */
    record Unknown() implements PeyChargeResult { }
}
