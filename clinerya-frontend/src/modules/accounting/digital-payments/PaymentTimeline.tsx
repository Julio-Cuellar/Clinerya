import { IconAlertTriangle, IconCircleCheck, IconInfoCircle } from "@tabler/icons-react";
import type { PaymentTimelineEntry } from "./types";

const sourceLabels: Record<string, string> = {
  STATUS: "Estado", JOB: "Emisión", PEY_CALL: "Pey", RECEIPT: "Recibo", EVENT: "Evento",
  MESSAGE: "Mensaje", WEBHOOK: "Webhook", FRAUD: "Antifraude", CASE: "Caso", ACTION: "Acción", LEDGER: "Libro contable"
};
const severityLabels: Record<string, string> = { INFO: "Información", WARN: "Advertencia", ERROR: "Error" };

export function PaymentTimeline({ entries }: { entries: PaymentTimelineEntry[] }) {
  if (entries.length === 0) return <p className="digital-empty-timeline">Sin eventos registrados.</p>;
  return (
    <ol className="digital-timeline" aria-label="Línea de tiempo del pago">
      {entries.map((entry, index) => {
        const severity = entry.severity.toUpperCase();
        const SeverityIcon = severity === "ERROR" ? IconAlertTriangle : severity === "WARN" ? IconInfoCircle : IconCircleCheck;
        return (
          <li className={`digital-timeline-entry severity-${severity.toLowerCase()}`} key={`${entry.at}-${entry.code}-${index}`}>
            <span className="digital-timeline-icon" aria-label={severityLabels[severity] ?? entry.severity}>
              <SeverityIcon size={18} aria-hidden="true" />
            </span>
            <div className="digital-timeline-content">
              <div className="digital-timeline-meta">
                <span className="digital-source">{sourceLabels[entry.source] ?? entry.source}</span>
                <time dateTime={entry.at}>{new Date(entry.at).toLocaleString("es-MX", { dateStyle: "medium", timeStyle: "short", timeZone: "UTC" })} UTC</time>
                <span className="digital-severity">{severityLabels[severity] ?? entry.severity}</span>
              </div>
              <strong>{entry.title}</strong>
              {entry.detail && <p>{entry.detail}</p>}
              <small>{entry.code}</small>
            </div>
          </li>
        );
      })}
    </ol>
  );
}
