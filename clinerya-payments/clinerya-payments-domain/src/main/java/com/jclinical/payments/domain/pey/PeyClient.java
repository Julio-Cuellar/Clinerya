package com.jclinical.payments.domain.pey;

/** Puerto de Payments para emitir y consultar cargos Pey sin reintentos automáticos. */
public interface PeyClient {
    /** Emite un cargo una vez; la clave idempotente es el intentId. */
    PeyChargeResult createCharge(PeyChargeRequest request);
    /** Consulta por referencia comercial estable (normalmente intentId). */
    PeyChargeLookupResult getCharge(String reference);
}
