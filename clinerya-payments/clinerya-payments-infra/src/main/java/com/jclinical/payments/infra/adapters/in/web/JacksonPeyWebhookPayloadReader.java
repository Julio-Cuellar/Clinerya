package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.PeyWebhookFields;
import com.jclinical.payments.domain.webhook.PeyWebhookPayloadReader;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Lee solo los campos mínimos del cuerpo de Pey, según su documentación
 * (docs.pey.mx/docs/webhooks/codi/qr y /pn): cuerpo plano con {@code type}, {@code transactionId},
 * {@code codiQrId} (solo en QR), {@code amount} en pesos MXN (número decimal), {@code datePaid} en segundos y
 * {@code metadata.externalMetadata.intentId} (el metadato que Payments envía al emitir).
 *
 * <p>El monto se convierte a centavos de forma exacta; un texto, un negativo, cero o una fracción de
 * centavo se ignoran (null) y la conciliación lo trata como monto desconocido. En un pago por push no
 * hay {@code codiQrId}: la respuesta de emisión de Pey devuelve el {@code transactionId}, así que ese es
 * el identificador del cobro ({@code chargeId}) que enlaza con el intent.
 */
public class JacksonPeyWebhookPayloadReader implements PeyWebhookPayloadReader {

    static final String TYPE = "/type";
    static final String TRANSACTION_ID = "/transactionId";
    static final String CHARGE_ID = "/codiQrId";
    static final String PUSH_PREFIX = "codi.pn.";
    static final String PAID_AMOUNT_PESOS = "/amount";
    static final String DATE_PAID_SECONDS = "/datePaid";
    /** Pey devuelve aquí el {@code metadata} que Payments mandó al emitir (valores como texto). */
    static final String INTENT_REF = "/metadata/externalMetadata/intentId";

    private final ObjectMapper objectMapper;

    public JacksonPeyWebhookPayloadReader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<PeyWebhookFields> read(String rawBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }
        String type = text(root.at(TYPE));
        String transactionId = text(root.at(TRANSACTION_ID));
        String chargeId = text(root.at(CHARGE_ID));
        if (chargeId == null && type != null && type.startsWith(PUSH_PREFIX)) {
            chargeId = transactionId;
        }
        return Optional.of(new PeyWebhookFields(
                type, transactionId, chargeId,
                centsFromPesos(root.at(PAID_AMOUNT_PESOS)),
                uuid(root.at(INTENT_REF)),
                instantFromSeconds(root.at(DATE_PAID_SECONDS))));
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    private static UUID uuid(JsonNode node) {
        String text = text(node);
        if (text == null) {
            return null;
        }
        try {
            return UUID.fromString(text.strip());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Instant instantFromSeconds(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(node.asLong());
        } catch (DateTimeException ex) {
            return null;
        }
    }

    private static Long centsFromPesos(JsonNode node) {
        if (!node.isNumber()) {
            return null;
        }
        try {
            BigDecimal cents = node.decimalValue().movePointRight(2);
            if (cents.signum() <= 0 || cents.stripTrailingZeros().scale() > 0) {
                return null;
            }
            return cents.longValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            return null;
        }
    }
}
