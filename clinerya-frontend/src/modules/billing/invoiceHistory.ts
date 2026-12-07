import type { InvoiceSummary } from "./types";

/** El importe es el total de la factura (no lo pagado): un cobro fallido sigue valiendo su total. Stripe entrega los importes en centavos de la moneda de la factura. */
export function formatInvoiceAmount(cents: number, currency: string | null): string {
  return new Intl.NumberFormat("es-MX", {
    style: "currency",
    currency: (currency ?? "mxn").toUpperCase(),
    maximumFractionDigits: 2
  }).format(cents / 100);
}

/** Solo la factura con total $0 (el inicio de la prueba) se muestra como prueba gratuita. */
export function invoiceLabel(invoice: InvoiceSummary): string {
  if (invoice.totalCents === 0) return "Prueba gratuita de 14 días";
  return invoice.number ? `Factura ${invoice.number}` : "Factura";
}
