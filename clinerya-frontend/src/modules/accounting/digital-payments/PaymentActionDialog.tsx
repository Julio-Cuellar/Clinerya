import { useEffect, useState } from "react";
import { digitalPaymentsApi } from "@shared/api/api";
import { formatCents } from "./logic";
import type { PaymentStaffActionView } from "./types";

const resendReasons: Record<string, string> = {
  INTENT_NOT_ISSUED: "Este intento ya no tiene un QR emitido.",
  QR_EXPIRING: "El QR está por vencer o ya venció.",
  ALREADY_PAID: "Este intento ya tiene un pago registrado.",
  IDEMPOTENCY_KEY_REUSED: "La solicitud cambió durante el reintento. Cierra este diálogo y vuelve a abrirlo.",
  RESEND_RATE_LIMITED: "Se alcanzó el límite de reenvíos. Inténtalo más tarde.",
  REQUEST_NOT_AWAITING: "La solicitud ya no está esperando el pago.",
  NOT_ADOPTED: "La solicitud ya no está vinculada a este intento de pago.",
  QR_NOT_FOUND: "No se encontró el QR vigente para reenviar."
};

function reasonFor(error: unknown): string {
  if (error && typeof error === "object") {
    const record = error as { details?: { reason?: unknown }; reason?: unknown };
    const reason = typeof record.details?.reason === "string" ? record.details.reason : record.reason;
    if (typeof reason === "string" && resendReasons[reason]) return resendReasons[reason];
  }
  return "No se pudo confirmar el reenvío. Puedes intentarlo de nuevo.";
}

function parseConfirmedCents(value: string): number | null {
  const normalized = value.trim().replace(",", ".");
  if (!/^\d+(?:\.\d{1,2})?$/.test(normalized)) return null;
  const [whole, fraction = ""] = normalized.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
}

function actionOutcomeText(action: PaymentStaffActionView): { status: "sent" | "rejected"; message: string } | null {
  if (action.status === "COMPLETED") return { status: "sent", message: "Reenvío enviado a la cola de entrega." };
  if (action.status === "REJECTED") {
    return { status: "rejected", message: resendReasons[action.outcomeCode ?? ""] ?? "No fue posible reenviar el QR vigente." };
  }
  return null;
}

export function PaymentActionDialog({ clinicId, intentId, amountCents, onClose }: {
  clinicId: string; intentId: string; amountCents: number; onClose: () => void;
}) {
  const [idempotencyKey] = useState(() => crypto.randomUUID());
  const [confirmation, setConfirmation] = useState("");
  const [status, setStatus] = useState<"ready" | "sending" | "queued" | "sent" | "rejected">("ready");
  const [message, setMessage] = useState("");
  const [actionId, setActionId] = useState<string | null>(null);
  const confirmationCents = parseConfirmedCents(confirmation);

  useEffect(() => {
    if (!actionId || status !== "queued") return;
    let active = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const startedAt = Date.now();
    const poll = async () => {
      if (!active) return;
      if (Date.now() - startedAt >= 60_000) {
        setMessage("El reenvío sigue en cola. Puedes cerrar este aviso y consultar el detalle más tarde.");
        return;
      }
      try {
        const action = await digitalPaymentsApi.actionStatus(clinicId, intentId, actionId);
        if (!active) return;
        const outcome = actionOutcomeText(action);
        if (outcome) {
          setStatus(outcome.status);
          setMessage(outcome.message);
          return;
        }
      } catch {
        // Un error temporal de consulta no cambia el resultado de la acción; se vuelve a consultar.
      }
      if (active && Date.now() - startedAt < 60_000) timer = setTimeout(poll, 5_000);
      else if (active) setMessage("El reenvío sigue en cola. Puedes cerrar este aviso y consultar el detalle más tarde.");
    };
    timer = setTimeout(poll, 5_000);
    return () => { active = false; if (timer) clearTimeout(timer); };
  }, [actionId, clinicId, intentId, status]);

  const submit = async () => {
    if (status === "sending" || confirmationCents !== amountCents) return;
    setStatus("sending");
    setMessage("Enviando solicitud de reenvío…");
    try {
      const response = await digitalPaymentsApi.resendQr(clinicId, intentId, { confirmedAmountCents: confirmationCents }, idempotencyKey);
      setActionId(response.actionId);
      setStatus(response.status === "REQUESTED" ? "queued" : response.status === "COMPLETED" ? "sent" : "rejected");
      setMessage(response.status === "REQUESTED" ? "Reenvío en cola." : response.status === "COMPLETED" ? "Reenvío enviado a la cola de entrega." : "No fue posible reenviar el QR vigente.");
    } catch (error) {
      setStatus("rejected");
      setMessage(reasonFor(error));
    }
  };

  return (
    <div className="digital-dialog-backdrop">
      <section className="digital-action-dialog" role="dialog" aria-modal="true" aria-labelledby="resend-dialog-title">
        <header><span className="digital-eyebrow">Acción de pago</span><h2 id="resend-dialog-title">Reenviar QR vigente</h2></header>
        <p>Se reenviará el QR vigente al paciente. No se creará un nuevo cobro.</p>
        <div className="digital-confirm-amount" aria-label={`Importe a confirmar: ${formatCents(amountCents)}`}>{formatCents(amountCents)}</div>
        <label className="digital-confirm-input">Confirma el importe en pesos
          <input
            autoFocus
            inputMode="decimal"
            value={confirmation}
            onChange={(event) => setConfirmation(event.target.value)}
            aria-describedby="resend-amount-hint"
            disabled={status === "sending" || status === "queued" || status === "sent"}
          />
        </label>
        <small id="resend-amount-hint">Escribe el importe sin signo de pesos; por ejemplo, 125.50.</small>
        {message && <p className={`digital-action-message status-${status}`} role="status">{message}</p>}
        <footer>
          <button className="btn ghost" type="button" onClick={onClose}>Cerrar</button>
          {status !== "queued" && status !== "sent" && <button className="btn primary" type="button" onClick={submit} disabled={status === "sending" || confirmationCents !== amountCents}>
            {status === "sending" ? "Enviando…" : status === "rejected" ? "Reintentar" : "Reenviar QR"}
          </button>}
        </footer>
      </section>
    </div>
  );
}
