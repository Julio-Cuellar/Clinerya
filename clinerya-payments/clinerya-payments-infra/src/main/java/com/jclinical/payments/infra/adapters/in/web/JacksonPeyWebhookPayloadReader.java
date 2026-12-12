package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.PeyWebhookFields;
import com.jclinical.payments.domain.webhook.PeyWebhookPayloadReader;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Lee solo los campos mínimos del cuerpo de Pey, según su documentación
 * (docs.pey.mx/docs/webhooks/codi/qr y /pn): cuerpo plano con {@code type}, {@code transactionId},
 * {@code codiQrId} (solo en QR) y {@code amount} en pesos MXN (número decimal).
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
                centsFromPesos(root.at(PAID_AMOUNT_PESOS))));
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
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
