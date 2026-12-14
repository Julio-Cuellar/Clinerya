import { IconArrowLeft, IconInfoCircle } from "@tabler/icons-react";
import { useState } from "react";
import { formatCents } from "./logic";
import { PaymentTimeline } from "./PaymentTimeline";
import { PaymentActionDialog } from "./PaymentActionDialog";
import type { DigitalPaymentDetail as DigitalPaymentDetailData } from "./types";

const actionReasonLabels: Record<string, string> = {
  QR_EXPIRING: "El QR está por vencer o ya venció.",
  INTENT_NOT_ISSUED: "Este intento ya no tiene un QR emitido.",
  NO_PERMISSION: "No tienes permiso para reenviar este QR.",
  RESEND_RATE_LIMITED: "Se alcanzó el límite de reenvíos. Inténtalo más tarde.",
  NOT_AVAILABLE_YET: "Esta acción aún no está disponible."
};

export function DigitalPaymentDetail({ detail, clinicId, onBack }: { detail: DigitalPaymentDetailData; clinicId: string; onBack: () => void }) {
  const [resendOpen, setResendOpen] = useState(false);
  const { row } = detail;
  const resendAction = detail.allowedActions.find((action) => action.kind === "RESEND_QR");
  return (
    <section className="digital-payment-detail" aria-labelledby="digital-detail-title">
      <button className="btn ghost digital-back" type="button" onClick={onBack}><IconArrowLeft size={16} aria-hidden="true" /> Volver a pagos</button>
      <header className="digital-detail-header">
        <div><span className="digital-eyebrow">Intento de pago</span><h2 id="digital-detail-title">{row.intentId}</h2></div>
        <span className={`digital-status status-${row.status.toLowerCase()}`}>{row.status}</span>
      </header>
      {detail.errorSummary && <div className="digital-error-summary" role="alert"><IconInfoCircle size={20} aria-hidden="true" /><div><strong>Resumen del error</strong><p>{detail.errorSummary}</p></div></div>}
      <dl className="digital-detail-facts">
        <div><dt>Importe</dt><dd>{formatCents(row.amountCents)}</dd></div>
        <div><dt>Solicitud</dt><dd>{row.requestId}</dd></div>
        <div><dt>Paciente (ID)</dt><dd>{row.patientId}</dd></div>
        <div><dt>Intento</dt><dd>{row.attemptNumber}</dd></div>
        <div><dt>Canal</dt><dd>{row.channel}</dd></div>
        <div><dt>Referencia de cobro</dt><dd>{detail.maskedChargeRef ?? "Sin referencia disponible"}</dd></div>
        <div><dt>Creado</dt><dd>{new Date(row.createdAt).toLocaleString("es-MX", { timeZone: "UTC" })} UTC</dd></div>
        <div><dt>Actualizado</dt><dd>{new Date(row.updatedAt).toLocaleString("es-MX", { timeZone: "UTC" })} UTC</dd></div>
      </dl>
      <section className="digital-detail-section"><h3>Línea de tiempo</h3><PaymentTimeline entries={detail.timeline} /></section>
      <section className="digital-detail-section">
        <h3>Acciones</h3>
        {resendAction?.enabled && clinicId
          ? <button className="btn primary" type="button" onClick={() => setResendOpen(true)}>Reenviar QR</button>
          : resendAction
            ? <p role="status">{actionReasonLabels[resendAction.reason] ?? "No se puede reenviar este QR en este momento."}</p>
            : <p>No hay acciones disponibles para este intento.</p>}
        {detail.allowedActions.filter((action) => action.kind !== "RESEND_QR").map((action) => (
          <p className="digital-action-unavailable" key={action.kind}>{action.kind}: Aún no disponible.</p>
        ))}
      </section>
      <p className="digital-message-availability">{detail.messagesAvailable ? "Mensajes relacionados disponibles." : "No hay mensajes relacionados disponibles."}</p>
      {resendOpen && <PaymentActionDialog clinicId={clinicId} intentId={row.intentId} amountCents={row.amountCents} onClose={() => setResendOpen(false)} />}
    </section>
  );
}
