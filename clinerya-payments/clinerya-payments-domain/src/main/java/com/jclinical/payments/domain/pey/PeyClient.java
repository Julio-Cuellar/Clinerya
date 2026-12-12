package com.jclinical.payments.domain.pey;

/**
 * Puerto de Payments para emitir y consultar cobros CoDi de Pey. Habla el contrato REAL de Pey
 * (docs.pey.mx, OpenAPI 2026-10-20): Pey no ofrece idempotencia ni consulta por referencia comercial.
 */
public interface PeyClient {
    /**
     * Una sola emisión, sin reintentos ni idempotencia (Pey no la ofrece). Un timeout, 5xx, 503, respuesta
     * ilegible o ambigua devuelve {@link PeyChargeResult.Unknown}: el cobro pudo haberse creado, así que
     * el llamador nunca debe reemitir a ciegas. Cada emisión lleva {@code metadata.intentId} para que el
     * webhook ({@code metadata.externalMetadata.intentId}) pueda resolver un {@code Unknown}.
     *
     * @param request solicitud con el monto en centavos enteros (MXN)
     * @return aceptado, rechazado de forma definitiva (Pey no creó nada) o desconocido; nunca lanza
     */
    PeyChargeResult createCharge(PeyChargeRequest request);

    /**
     * Consulta por el identificador que devolvió la emisión ({@link PeyCharge#chargeId()}), no por
     * referencia comercial (Pey no la soporta).
     *
     * @param chargeId identificador devuelto en la emisión (QR: IDC; push: transactionId)
     * @param mode canal con el que se emitió; decide qué endpoint de consulta se usa
     * @return {@code Found} con los pagos liquidados, {@code ConclusiveNotFound} solo ante un 404 de Pey,
     *         o {@code Inconclusive} ante cualquier otra cosa; nunca lanza
     */
    PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode);
}
