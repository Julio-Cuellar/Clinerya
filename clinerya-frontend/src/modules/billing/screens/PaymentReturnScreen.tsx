import { useState } from "react";
import { InvoiceHistory } from "./InvoiceHistory";
import type { ClinicPlan } from "../types";

/**
 * Pantalla a la que vuelve el titular desde Stripe. Mientras el webhook no confirma `invoice.paid`
 * solo informa; cuando el plan ya está activo muestra la confirmación animada y el historial de
 * facturación, y la sesión sigue abierta sin volver a iniciar sesión.
 */
export function PaymentReturnScreen({
  clinicId,
  plan,
  confirmed,
  onContinue
}: {
  clinicId: string;
  plan: ClinicPlan | null;
  confirmed: boolean;
  onContinue: () => void;
}) {
  const [continuing, setContinuing] = useState(false);

  if (!confirmed) {
    return (
      <main className="payment-return" aria-live="polite">
        <div className="payment-spinner" aria-hidden="true" />
        <h1>Confirmando tu pago…</h1>
        <p className="description">Stripe está confirmando tu suscripción. Tarda unos segundos; no cierres esta pantalla.</p>
      </main>
    );
  }

  return (
    <main className="payment-return" aria-live="polite">
      <svg className="payment-check" viewBox="0 0 52 52" role="img" aria-label="Pago realizado">
        <circle className="payment-check-circle" cx="26" cy="26" r="24" fill="none" />
        <path className="payment-check-mark" fill="none" d="M14 27l8 8 16-17" />
      </svg>
      <h1>¡Pago realizado!</h1>
      <p className="description">
        Tu plan {plan?.planName ?? ""} ya está activo
        {plan?.status === "ACTIVE" ? ". Disfruta tus 14 días de prueba." : "."}
      </p>
      <InvoiceHistory clinicId={clinicId} />
      <button
        className="btn primary"
        type="button"
        disabled={continuing}
        onClick={() => {
          setContinuing(true);
          onContinue();
        }}
      >
        Continuar
      </button>
    </main>
  );
}
