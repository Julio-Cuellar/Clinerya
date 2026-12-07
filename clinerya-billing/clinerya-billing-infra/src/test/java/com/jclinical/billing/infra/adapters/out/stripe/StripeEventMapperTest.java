package com.jclinical.billing.infra.adapters.out.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.billing.domain.stripe.BillingEvent;
import com.jclinical.billing.domain.stripe.BillingEventType;
import com.jclinical.core.plan.ClinicPlanCode;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StripeEventMapperTest {

    private static final UUID CLINIC = UUID.fromString("8bc8c659-0dda-4aeb-889f-62f5fdf4357e");
    private static final String META =
            "{\"clinicId\":\"8bc8c659-0dda-4aeb-889f-62f5fdf4357e\",\"planCode\":\"PRO\",\"extraUsers\":\"3\"}";

    private final StripeEventMapper mapper = new StripeEventMapper();

    private static String event(String type, String object) {
        return "{\"id\":\"evt_1\",\"type\":\"" + type + "\",\"created\":1796644800,\"data\":{\"object\":" + object + "}}";
    }

    @Test
    void mapsInvoicePaidReadingTheSubscriptionMetadataFromTheInvoiceParent() {
        String invoice = "{\"id\":\"in_1\",\"customer\":\"cus_1\",\"parent\":{\"subscription_details\":"
                + "{\"subscription\":\"sub_1\",\"metadata\":" + META + "}}}";

        BillingEvent mapped = mapper.map(event("invoice.paid", invoice)).orElseThrow();

        assertEquals(BillingEventType.INVOICE_PAID, mapped.type());
        assertEquals("evt_1", mapped.eventId());
        assertEquals(Instant.ofEpochSecond(1796644800L), mapped.createdAt());
        assertEquals("in_1", mapped.invoiceId());
        assertEquals("sub_1", mapped.subscriptionId());
        assertEquals("cus_1", mapped.customerId());
        assertEquals(CLINIC, mapped.clinicId());
        assertEquals(ClinicPlanCode.PRO, mapped.planCode());
        assertEquals(3, mapped.extraUsers());
    }

    @Test
    void mapsInvoicePaidInTheLegacyShapes() {
        String legacy = "{\"id\":\"in_2\",\"customer\":\"cus_1\",\"subscription\":\"sub_1\","
                + "\"subscription_details\":{\"metadata\":" + META + "}}";
        BillingEvent top = mapper.map(event("invoice.paid", legacy)).orElseThrow();
        assertEquals("sub_1", top.subscriptionId());
        assertEquals(CLINIC, top.clinicId());

        String lines = "{\"id\":\"in_3\",\"customer\":\"cus_1\",\"subscription\":\"sub_1\","
                + "\"lines\":{\"data\":[{\"metadata\":" + META + "}]}}";
        BillingEvent fromLines = mapper.map(event("invoice.paid", lines)).orElseThrow();
        assertEquals(ClinicPlanCode.PRO, fromLines.planCode());
    }

    @Test
    void mapsPaymentFailedAndSubscriptionEvents() {
        String invoice = "{\"id\":\"in_4\",\"customer\":\"cus_1\",\"subscription\":\"sub_1\"}";
        assertEquals(BillingEventType.INVOICE_PAYMENT_FAILED,
                mapper.map(event("invoice.payment_failed", invoice)).orElseThrow().type());

        String subscription = "{\"id\":\"sub_1\",\"customer\":\"cus_1\",\"metadata\":" + META + "}";
        BillingEvent deleted = mapper.map(event("customer.subscription.deleted", subscription)).orElseThrow();
        assertEquals(BillingEventType.SUBSCRIPTION_DELETED, deleted.type());
        assertEquals("sub_1", deleted.subscriptionId());
        assertEquals(CLINIC, deleted.clinicId());
        assertEquals(BillingEventType.SUBSCRIPTION_UPDATED,
                mapper.map(event("customer.subscription.updated", subscription)).orElseThrow().type());
    }

    @Test
    void mapsCheckoutCompletedFromTheClientReference() {
        String session = "{\"id\":\"cs_1\",\"client_reference_id\":\"" + CLINIC + "\",\"customer\":\"cus_1\","
                + "\"subscription\":\"sub_1\",\"metadata\":" + META + "}";

        BillingEvent mapped = mapper.map(event("checkout.session.completed", session)).orElseThrow();

        assertEquals(BillingEventType.CHECKOUT_COMPLETED, mapped.type());
        assertEquals(CLINIC, mapped.clinicId());
        assertEquals("sub_1", mapped.subscriptionId());
        assertNull(mapped.invoiceId());
    }

    @Test
    void unknownPlansAndBrokenMetadataBecomeUnmappedInsteadOfFailing() {
        String invoice = "{\"id\":\"in_5\",\"subscription\":\"sub_1\",\"subscription_details\":{\"metadata\":"
                + "{\"clinicId\":\"not-a-uuid\",\"planCode\":\"ESENCIAL\",\"extraUsers\":\"abc\"}}}";

        BillingEvent mapped = mapper.map(event("invoice.paid", invoice)).orElseThrow();

        assertNull(mapped.clinicId());
        assertNull(mapped.planCode());
        assertEquals(0, mapped.extraUsers());
    }

    @Test
    void ignoresEventTypesTheDomainDoesNotHandle() {
        Optional<BillingEvent> other = mapper.map(event("customer.created", "{\"id\":\"cus_1\"}"));
        assertTrue(other.isEmpty());
    }

    @Test
    void rejectsPayloadsThatAreNotJsonEvents() {
        assertThrows(IllegalArgumentException.class, () -> mapper.map("not json"));
        assertThrows(IllegalArgumentException.class, () -> mapper.map("{\"type\":\"invoice.paid\"}"));
    }

    @Test
    void invoicePaidCarriesWhatStripeActuallyCharged() {
        String invoice = "{\"id\":\"in_1\",\"customer\":\"cus_1\",\"amount_paid\":59900,\"currency\":\"mxn\","
                + "\"parent\":{\"subscription_details\":{\"subscription\":\"sub_1\",\"metadata\":" + META + "}}}";

        BillingEvent mapped = mapper.map(event("invoice.paid", invoice)).orElseThrow();

        assertEquals(59900L, mapped.amountPaidCents());
        assertEquals("mxn", mapped.currency());
    }

    @Test
    void aTrialInvoiceChargesZero() {
        String invoice = "{\"id\":\"in_0\",\"customer\":\"cus_1\",\"amount_paid\":0,\"currency\":\"mxn\","
                + "\"parent\":{\"subscription_details\":{\"subscription\":\"sub_1\",\"metadata\":" + META + "}}}";

        assertEquals(0L, mapper.map(event("invoice.paid", invoice)).orElseThrow().amountPaidCents());
    }
}
