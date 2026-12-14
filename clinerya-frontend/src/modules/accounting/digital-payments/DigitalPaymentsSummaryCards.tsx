import { IconAlertTriangle, IconClock, IconListCheck, IconMessageCircleExclamation, IconProgress } from "@tabler/icons-react";
import type { DigitalPaymentsSummary } from "./types";
import { formatAge } from "./logic";

export function DigitalPaymentsSummaryCards({ summary }: { summary: DigitalPaymentsSummary }) {
  const unknown = summary.byStatus.UNKNOWN ?? 0;
  const issueFailed = summary.byStatus.ISSUE_FAILED ?? 0;
  const reviewRequired = summary.byStatus.REVIEW_REQUIRED ?? 0;
  const cards = [
    { label: "UNKNOWN", value: unknown, icon: IconAlertTriangle, style: "warning" },
    { label: "ISSUE_FAILED", value: issueFailed, icon: IconMessageCircleExclamation, style: "danger" },
    { label: "REVIEW_REQUIRED", value: reviewRequired, icon: IconListCheck, style: "warning" },
    { label: "Cola de emisión", value: summary.readyJobs, icon: IconProgress, style: "neutral" },
    { label: "Trabajo más viejo", value: formatAge(summary.oldestReadyAgeSeconds), icon: IconClock, style: "neutral" },
    { label: "Casos abiertos", value: summary.openCases, icon: IconListCheck, style: "neutral" }
  ];
  return (
    <section className="digital-summary-grid" aria-label="Resumen de pagos digitales">
      {cards.map(({ label, value, icon: Icon, style }) => (
        <article className={`digital-summary-card ${style}`} key={label}>
          <span className="digital-summary-icon"><Icon size={20} aria-hidden="true" /></span>
          <span>{label}</span><strong>{value}</strong>
        </article>
      ))}
      <span className="digital-summary-caption">En emisión: {summary.inFlightJobs}</span>
    </section>
  );
}
