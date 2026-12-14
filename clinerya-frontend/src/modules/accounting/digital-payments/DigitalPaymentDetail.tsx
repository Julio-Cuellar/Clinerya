import { IconArrowLeft, IconInfoCircle } from "@tabler/icons-react";
import { formatCents } from "./logic";
import { PaymentTimeline } from "./PaymentTimeline";
import type { DigitalPaymentDetail as DigitalPaymentDetailData } from "./types";

const labels: Record<string, string> = {
  RESEND_QR: "Reenviar QR", REISSUE_QR: "Solicitar QR nuevo", CLOSE_CASE: "Cerrar caso"
};

export function DigitalPaymentDetail({ detail, onBack }: { detail: DigitalPaymentDetailData; onBack: () => void }) {
  const { row } = detail;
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
        <h3>Acciones</h3><p>Acciones disponibles en otra fase. Esta pantalla es de solo lectura.</p>
        {detail.allowedActions.length > 0 && <ul className="digital-allowed-actions">{detail.allowedActions.map((action) => <li key={action.kind}>{labels[action.kind] ?? action.kind}: {action.enabled ? "Disponible" : action.reason === "NOT_AVAILABLE_YET" ? "Aún no disponible" : action.reason}</li>)}</ul>}
      </section>
      <p className="digital-message-availability">{detail.messagesAvailable ? "Mensajes relacionados disponibles." : "No hay mensajes relacionados disponibles."}</p>
    </section>
  );
}
