import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { formatInvoiceAmount, invoiceLabel } from "../invoiceHistory";
import type { InvoiceSummary } from "../types";

const dateFormat = new Intl.DateTimeFormat("es-MX", { day: "2-digit", month: "short", year: "numeric" });

/** Historial de facturación del titular. `refreshKey` permite recargarlo cuando llega un pago nuevo. */
export function InvoiceHistory({ clinicId, refreshKey = 0 }: { clinicId: string; refreshKey?: number }) {
  const [invoices, setInvoices] = useState<InvoiceSummary[] | null>(null);
  const [error, setError] = useState("");

  useEffect(() => {
    let cancelled = false;
    planApi
      .invoices(clinicId)
      .then((loaded) => {
        if (!cancelled) setInvoices(loaded);
      })
      .catch((caught) => {
        if (!cancelled) setError(getFriendlyError(caught));
      });
    return () => {
      cancelled = true;
    };
  }, [clinicId, refreshKey]);

  return (
    <section className="invoice-history" aria-labelledby="invoice-history-title">
      <h4 id="invoice-history-title">Historial de facturación</h4>
      {error && <p className="form-error" role="alert">{error}</p>}
      {!error && invoices === null && <p className="description">Cargando facturas...</p>}
      {invoices && invoices.length === 0 && <p className="description">Todavía no hay facturas.</p>}
      {invoices && invoices.length > 0 && (
        <ul className="invoice-list">
          {invoices.map((invoice) => (
            <li key={invoice.id} className="invoice-row">
              <div>
                <strong>{invoiceLabel(invoice)}</strong>
                <span className="description">{invoice.createdAt ? dateFormat.format(new Date(invoice.createdAt)) : ""}</span>
              </div>
              <span className="invoice-amount">{formatInvoiceAmount(invoice.totalCents, invoice.currency)}</span>
              <span className={`invoice-status invoice-status-${invoice.status ?? "unknown"}`}>
                {invoice.status === "paid" ? "Pagada" : invoice.status === "open" ? "Pendiente" : invoice.status ?? ""}
              </span>
              {(invoice.hostedInvoiceUrl || invoice.pdfUrl) && (
                <a href={(invoice.pdfUrl ?? invoice.hostedInvoiceUrl) as string} target="_blank" rel="noopener noreferrer">Ver</a>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
