import { useEffect, useRef, useState } from "react";
import { ApiClientError, getFriendlyError, planApi } from "@shared/api/api";
import { newIdempotencyKey, type BillingReturnState } from "../billingReturn";
import { PlanCard } from "./PlanCard";
import { planButtonLabel, trialIntro } from "../trialCopy";
import type { PlanCatalog, PlanCode } from "../types";
import { useTrialAvailable } from "../useTrialAvailable";

/**
 * Primera pantalla después del registro: se elige y se paga el plan antes de configurar la clínica.
 * Al pagar se sale a Stripe y se regresa a la misma sesión (el token vive en el navegador).
 */
export function PlanChoiceScreen({
  clinicId,
  returnState,
  testTools,
  onBack,
  autoPlan,
  onAutoStart
}: {
  clinicId: string;
  returnState: BillingReturnState | null;
  /** Plan elegido en el enlace de registro: se va directo a Checkout, una sola vez y nunca al volver cancelado. */
  autoPlan?: PlanCode;
  /** Se llama justo antes de iniciar el pago automático, para que el plan pendiente no se reutilice. */
  onAutoStart?: () => void;
  /** Solo al reactivar con la clínica en solo lectura: permite volver sin pagar. */
  onBack?: () => void;
  /** Selector de pruebas para administradores de plataforma; no aparece para clientes. */
  testTools?: React.ReactNode;
}) {
  const [catalog, setCatalog] = useState<PlanCatalog | null>(null);
  const [error, setError] = useState("");
  const [busyCode, setBusyCode] = useState<PlanCode | null>(null);
  const trial = useTrialAvailable(clinicId);

  useEffect(() => {
    planApi.publicCatalog().then(setCatalog).catch((caught) => setError(getFriendlyError(caught)));
  }, []);

  const choose = async (planCode: PlanCode) => {
    setError("");
    setBusyCode(planCode);
    try {
      // El almacenamiento extra se ofrecerá más adelante: por ahora el Checkout nunca lo incluye.
      const { url } = await planApi.startCheckout(clinicId, { planCode, extraUsers: 0, storageGib: 0 }, newIdempotencyKey());
      window.location.assign(url);
    } catch (caught) {
      setBusyCode(null);
      setError(
        caught instanceof ApiClientError && caught.status === 403
          ? "Solo el titular de la clínica puede contratar el plan. Pídele que inicie sesión y lo elija."
          : getFriendlyError(caught)
      );
    }
  };

  const autoStarted = useRef(false);
  useEffect(() => {
    // Un solo intento, y nunca al volver de Stripe cancelado: ahí el titular decide a mano.
    if (!autoPlan || returnState !== null || autoStarted.current) return;
    autoStarted.current = true;
    onAutoStart?.();
    void choose(autoPlan);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [autoPlan, returnState]);

  return (
    <main className="plan-choice">
      <div className="brand-row">
        <span className="brand-dot" />
        <span className="brand-word">Clinerya</span>
      </div>
      {onBack && <button className="btn secondary" type="button" onClick={onBack}>Volver a mi clínica</button>}
      <h1>{onBack ? "Reactiva tu suscripción" : "Elige tu plan para comenzar"}</h1>
      <p className="description">{trialIntro(trial)}</p>
      {returnState === "cancelled" && <p role="status">Cancelaste el pago. No se hizo ningún cargo. Puedes elegir un plan cuando quieras.</p>}
      {error && <p className="form-error" role="alert">{error}</p>}
      {!catalog && !error && <p className="description">Cargando planes...</p>}
      {catalog && (
        <div className="plan-card-grid">
          {catalog.plans.map((plan) => (
            <PlanCard
              key={plan.code}
              plan={plan}
              headingLevel={2}
              action={{
                label: busyCode === plan.code ? "Abriendo Stripe..." : planButtonLabel(trial, plan.name),
                onClick: () => choose(plan.code),
                busy: busyCode !== null
              }}
            />
          ))}
        </div>
      )}
      {testTools}
    </main>
  );
}
