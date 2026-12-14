package com.jclinical.payments.domain.pey;

/** Resultado de emisión; Unknown nunca autoriza un reintento ciego. */
public sealed interface PeyChargeResult permits PeyChargeResult.Accepted, PeyChargeResult.Rejected, PeyChargeResult.Unknown {
    record Accepted(PeyCharge charge) implements PeyChargeResult { }
    /** Rechazo definitivo: el adaptador asegura que no se creó un cargo. */
    record Rejected(String reasonCode) implements PeyChargeResult { }
    /** Respuesta ambigua o timeout; se debe reconciliar antes de cualquier acción nueva. */
    record Unknown() implements PeyChargeResult { }
}
