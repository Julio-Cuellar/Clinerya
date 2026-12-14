package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.PeyWebhookFields;
import com.jclinical.payments.domain.webhook.PeyWebhookPayloadReader;

import java.util.Optional;

/**
 * Lee solo los campos mínimos del cuerpo de Pey.
 *
 * <p><b>Rutas provisionales:</b> hasta tener el webhook real (B3 verifica la documentación de Pey),
 * se usan las de los cuerpos sintéticos. Si Pey usa otras, solo cambian estas constantes y sus
 * pruebas. El monto solo se acepta como entero en centavos; un decimal o un texto se ignora (null)
 * y la conciliación lo trata como monto desconocido.
 */
public class JacksonPeyWebhookPayloadReader implements PeyWebhookPayloadReader {

    static final String TYPE = "/type";
    static final String TRANSACTION_ID = "/data/transactionId";
    static final String CHARGE_ID = "/data/chargeId";
    static final String PAID_AMOUNT_CENTS = "/data/amountCents";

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
        return Optional.of(new PeyWebhookFields(
                text(root.at(TYPE)), text(root.at(TRANSACTION_ID)), text(root.at(CHARGE_ID)),
                cents(root.at(PAID_AMOUNT_CENTS))));
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    private static Long cents(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong() && node.asLong() >= 0 ? node.asLong() : null;
    }
}
