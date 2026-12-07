package com.jclinical.billing.infra.adapters.out.stripe;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.billing.domain.stripe.BillingEvent;
import com.jclinical.billing.domain.stripe.BillingEventType;
import com.jclinical.core.plan.ClinicPlanCode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Traduce el JSON de un evento de Stripe al evento de dominio. Se lee el JSON crudo y no los
 * objetos del SDK para no depender de la versión de API con la que Stripe emite el evento.
 */
public class StripeEventMapper {

    private static final Map<String, BillingEventType> TYPES = Map.of(
            "invoice.paid", BillingEventType.INVOICE_PAID,
            "invoice.payment_failed", BillingEventType.INVOICE_PAYMENT_FAILED,
            "customer.subscription.deleted", BillingEventType.SUBSCRIPTION_DELETED,
            "customer.subscription.updated", BillingEventType.SUBSCRIPTION_UPDATED,
            "checkout.session.completed", BillingEventType.CHECKOUT_COMPLETED);

    private final ObjectMapper json = new ObjectMapper();

    /**
     * Lee el cuerpo del webhook y comprueba que sea un evento con {@code id}, {@code type} y {@code created}.
     *
     * @throws IllegalArgumentException si no es JSON válido o le faltan esos campos
     */
    public JsonNode parse(String payload) {
        try {
            JsonNode root = json.readTree(payload);
            if (root == null || !root.isObject() || text(root, "id") == null || text(root, "type") == null
                    || !root.path("created").canConvertToLong()) {
                throw new IllegalArgumentException("El evento no tiene id, type y created.");
            }
            return root;
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("El cuerpo no es un evento JSON valido.", ex);
        }
    }

    /** Igual que {@link #map(JsonNode)} partiendo del cuerpo sin leer. */
    public Optional<BillingEvent> map(String payload) {
        return map(parse(payload));
    }

    /** Normaliza un evento de Stripe; devuelve vacío para los tipos que el sistema no usa. */
    public Optional<BillingEvent> map(JsonNode root) {
        BillingEventType type = TYPES.get(text(root, "type"));
        if (type == null) {
            return Optional.empty();
        }
        JsonNode object = root.path("data").path("object");
        Instant created = Instant.ofEpochSecond(root.path("created").asLong());
        return Optional.of(switch (type) {
            case INVOICE_PAID, INVOICE_PAYMENT_FAILED -> fromInvoice(root, type, created, object);
            case SUBSCRIPTION_DELETED, SUBSCRIPTION_UPDATED -> build(root, type, created,
                    text(object, "id"), text(object, "customer"), null, null, object.path("metadata"));
            case CHECKOUT_COMPLETED -> build(root, type, created, text(object, "subscription"),
                    text(object, "customer"), null, text(object, "client_reference_id"), object.path("metadata"));
        });
    }

    private BillingEvent fromInvoice(JsonNode root, BillingEventType type, Instant created, JsonNode invoice) {
        JsonNode parent = invoice.path("parent").path("subscription_details");
        String subscriptionId = firstNonNull(text(parent, "subscription"), text(invoice, "subscription"));
        JsonNode metadata = firstObject(
                parent.path("metadata"),
                invoice.path("subscription_details").path("metadata"),
                invoice.path("lines").path("data").path(0).path("metadata"),
                invoice.path("metadata"));
        return build(root, type, created, subscriptionId, text(invoice, "customer"), text(invoice, "id"), null, metadata,
                Math.max(0L, parseLong(text(invoice, "amount_paid"))), text(invoice, "currency"));
    }

    private BillingEvent build(JsonNode root, BillingEventType type, Instant created, String subscriptionId,
                               String customerId, String invoiceId, String clinicReference, JsonNode metadata) {
        return build(root, type, created, subscriptionId, customerId, invoiceId, clinicReference, metadata, 0L, null);
    }

    private BillingEvent build(JsonNode root, BillingEventType type, Instant created, String subscriptionId,
                               String customerId, String invoiceId, String clinicReference, JsonNode metadata,
                               long amountPaidCents, String currency) {
        UUID clinicId = parseUuid(firstNonNull(clinicReference, text(metadata, "clinicId")));
        if (clinicId == null) {
            clinicId = parseUuid(text(metadata, "clinicId"));
        }
        return new BillingEvent(text(root, "id"), type, created, subscriptionId, customerId, invoiceId, clinicId,
                parsePlan(text(metadata, "planCode")),
                (int) Math.max(0, parseLong(text(metadata, "extraUsers"))),
                Math.max(0L, parseLong(text(metadata, "extraStorageBytes"))), amountPaidCents, currency);
    }

    private static JsonNode firstObject(JsonNode... candidates) {
        for (JsonNode candidate : candidates) {
            if (candidate != null && candidate.isObject() && candidate.size() > 0) {
                return candidate;
            }
        }
        return candidates[candidates.length - 1];
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() || !value.isValueNode() || value.asText().isBlank() ? null : value.asText();
    }

    private static UUID parseUuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static ClinicPlanCode parsePlan(String value) {
        try {
            return value == null ? null : ClinicPlanCode.fromText(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static long parseLong(String value) {
        try {
            return value == null ? 0L : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
