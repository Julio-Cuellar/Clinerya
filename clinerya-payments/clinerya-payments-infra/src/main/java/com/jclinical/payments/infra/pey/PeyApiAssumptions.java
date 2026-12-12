package com.jclinical.payments.infra.pey;

/**
 * SUPUESTO — validar en B3-spike. Único lugar con rutas, nombres de campos y cabeceras
 * tentativos del API HTTP de Pey; no representa un contrato confirmado por el proveedor.
 */
public record PeyApiAssumptions(
        String createPath, String lookupPathPrefix, String authorizationHeader, String authorizationPrefix,
        String idempotencyHeader, String referenceField, String amountField, String currencyField,
        String channelField, String chargeIdField, String expiresAtField, String qrPayloadField,
        String currencyValue, boolean notFoundIsConclusive) {

    /** Valores de integración provisionales, todos pendientes de validar con documentación de Pey. */
    public static PeyApiAssumptions provisional() {
        return new PeyApiAssumptions("/charges", "/charges/by-reference/", "Authorization", "Bearer ",
                "Idempotency-Key", "reference", "amount", "currency", "channel", "chargeId",
                "expiresAt", "qrPayload", "MXN", false);
    }
}
