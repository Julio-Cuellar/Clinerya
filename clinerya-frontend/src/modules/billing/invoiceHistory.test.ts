import { describe, expect, it } from "vitest";
import { formatInvoiceAmount, invoiceLabel } from "./invoiceHistory";
import type { InvoiceSummary } from "./types";

const base: InvoiceSummary = {
  id: "in_1",
  number: "ABC-0001",
  createdAt: "2026-12-07T16:23:33Z",
  totalCents: 59900,
  currency: "mxn",
  status: "paid",
  hostedInvoiceUrl: "https://invoice.stripe.com/i/x",
  pdfUrl: null
};

describe("formatInvoiceAmount", () => {
  it("formats Stripe's cents as pesos", () => {
    expect(formatInvoiceAmount(59900, "mxn")).toContain("599");
  });

  it("falls back to MXN when Stripe sends no currency", () => {
    expect(formatInvoiceAmount(29900, null)).toContain("299");
  });
});

describe("invoiceLabel", () => {
  it("marks the zero-amount invoice of the free trial as the trial", () => {
    expect(invoiceLabel({ ...base, totalCents: 0 })).toBe("Prueba gratuita de 14 días");
  });

  it("does not call an unpaid $599 invoice a free trial", () => {
    expect(invoiceLabel({ ...base, status: "open" })).toBe("Factura ABC-0001");
  });

  it("uses the invoice number for paid invoices", () => {
    expect(invoiceLabel(base)).toBe("Factura ABC-0001");
  });

  it("copes with invoices that have no number yet", () => {
    expect(invoiceLabel({ ...base, number: null })).toBe("Factura");
  });
});
