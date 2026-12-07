package com.jclinical.billing.infra.adapters.out.stripe;

import com.stripe.model.Invoice;
import java.time.Instant;

/** Lo mínimo de una factura de Stripe que el titular necesita ver en su historial de facturación. */
public record InvoiceSummary(
        String id,
        String number,
        Instant createdAt,
        long totalCents,
        String currency,
        String status,
        String hostedInvoiceUrl,
        String pdfUrl) {

    /** Convierte una factura de Stripe en el resumen que ve el titular; los importes que faltan cuentan como cero. */
    public static InvoiceSummary from(Invoice invoice) {
        return new InvoiceSummary(
                invoice.getId(),
                invoice.getNumber(),
                invoice.getCreated() == null ? null : Instant.ofEpochSecond(invoice.getCreated()),
                invoice.getTotal() == null ? 0L : invoice.getTotal(),
                invoice.getCurrency(),
                invoice.getStatus(),
                invoice.getHostedInvoiceUrl(),
                invoice.getInvoicePdf());
    }
}
