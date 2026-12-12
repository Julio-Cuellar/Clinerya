package com.jclinical.payments.infra.pey;

/**
 * Constantes del contrato REAL de la API de Pey (CoDi API, OpenAPI 2026-10-20), verificadas en B3-spike
 * contra la especificación publicada. Referencias en https://docs.pey.mx (OpenAPI en
 * {@code https://docs.pey.mx/openapi.json}; webhooks en {@code /docs/webhooks/codi/qr/} y {@code /codi/pn/}).
 *
 * <p>Hechos que condicionan el diseño: Pey solo tiene producción (URL base {@code https://api.pey.mx}),
 * no ofrece idempotencia ni consulta por referencia comercial, y los montos viajan en pesos (número
 * decimal) mientras Payments usa centavos enteros.
 */
final class PeyApi {
    private PeyApi() { }

    /** {@code POST} emite un QR CoDi; responde 201 con {@code id} (IDC) y {@code qrString}. */
    static final String CREATE_QR_PATH = "/codi/qr";
    /** {@code POST} emite una notificación push CoDi; responde 200 con {@code transactionId} y {@code codiId}. */
    static final String CREATE_PUSH_PATH = "/codi/pn";
    /** {@code GET /transaction/{id}}: una transacción (estado PENDING o PAID). */
    static final String TRANSACTION_PATH = "/transaction/";
    /** {@code GET /transaction/codi/qr/{id}?nextToken=}: hasta 20 transacciones de un QR, más recientes primero. */
    static final String QR_TRANSACTIONS_PATH = "/transaction/codi/qr/";

    /** Autenticación: {@code Authorization: Bearer <API key>}. */
    static final String AUTHORIZATION_HEADER = "Authorization";
    static final String AUTHORIZATION_PREFIX = "Bearer ";

    /** Expiración mínima en segundos; 0 significa "sin expirar" y está prohibido usarlo. */
    static final int MIN_EXPIRATION_SECONDS = 360;
    /** Largo máximo del concepto. */
    static final int MAX_CONCEPT_LENGTH = 40;
    /** Páginas (20 transacciones c/u) que se leen de un QR antes de declarar la consulta no concluyente. */
    static final int MAX_LOOKUP_PAGES = 5;

    /** Clave de metadata con la que se correlaciona: Pey la devuelve en el webhook como {@code metadata.externalMetadata.intentId}. */
    static final String METADATA_INTENT_ID = "intentId";
    static final String STATUS_PAID = "PAID";
}
