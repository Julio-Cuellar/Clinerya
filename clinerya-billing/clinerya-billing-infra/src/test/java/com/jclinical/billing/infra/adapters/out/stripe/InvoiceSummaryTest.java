package com.jclinical.billing.infra.adapters.out.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.stripe.model.Invoice;
import com.stripe.net.ApiResource;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class InvoiceSummaryTest {

    private static Invoice invoice(String json) {
        return ApiResource.GSON.fromJson(json, Invoice.class);
    }

    @Test
    void mapsAPaidInvoiceKeepingOnlyWhatTheScreenNeeds() {
        Invoice stripeInvoice = invoice("""
                {"id":"in_1","number":"ABC-0001","created":1796660613,"total":59900,"amount_paid":0,
                 "currency":"mxn","status":"paid","customer_email":"owner@clinica.mx",
                 "hosted_invoice_url":"https://invoice.stripe.com/i/x","invoice_pdf":"https://pay.stripe.com/x/pdf"}
                """);

        InvoiceSummary summary = InvoiceSummary.from(stripeInvoice);

        assertEquals("in_1", summary.id());
        assertEquals("ABC-0001", summary.number());
        assertEquals(Instant.ofEpochSecond(1796660613L), summary.createdAt());
        assertEquals(59900L, summary.totalCents());
        assertEquals("mxn", summary.currency());
        assertEquals("paid", summary.status());
        assertEquals("https://invoice.stripe.com/i/x", summary.hostedInvoiceUrl());
        assertEquals("https://pay.stripe.com/x/pdf", summary.pdfUrl());
    }

    @Test
    void anUnpaidInvoiceKeepsItsRealTotalInsteadOfShowingZero() {
        InvoiceSummary summary = InvoiceSummary.from(invoice("""
                {"id":"in_3","created":1796660613,"total":59900,"amount_paid":0,"currency":"mxn","status":"open"}
                """));

        assertEquals(59900L, summary.totalCents());
        assertEquals("open", summary.status());
    }

    @Test
    void aTrialInvoiceWithoutNumberOrAmountStillMaps() {
        InvoiceSummary summary = InvoiceSummary.from(invoice("""
                {"id":"in_2","created":1796660613,"currency":"mxn","status":"paid"}
                """));

        assertNull(summary.number());
        assertEquals(0L, summary.totalCents());
        assertNull(summary.pdfUrl());
    }
}
