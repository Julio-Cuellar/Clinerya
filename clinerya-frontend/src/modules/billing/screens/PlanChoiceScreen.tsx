import { useEffect, useRef, useState } from "react";
import { ApiClientError, getFriendlyError, planApi } from "@shared/api/api";
import { newIdempotencyKey, type BillingReturnState } from "../billingReturn";
import { checkoutStorageFor, storageOptionLabel } from "../checkoutExtras";
import { formatStorage } from "../planQuota";
import type { PlanCatalog, PlanCode } from "../types";

const priceFormat = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN", maximumFractionDigits: 0 });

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
  const [storageGib, setStorageGib] = useState(0);

  useEffect(() => {
    planApi.publicCatalog().then(setCatalog).catch((caught) => setError(getFriendlyError(caught)));
  }, []);

  const choose = async (planCode: PlanCode) => {
    setError("");
    setBusyCode(planCode);
    try {
      const plan = catalog?.plans.find((item) => item.code === planCode);
      const storage = checkoutStorageFor(plan, storageGib, catalog?.storagePackages ?? []);
      const { url } = await planApi.startCheckout(clinicId, { planCode, extraUsers: 0, storageGib: storage }, newIdempotencyKey());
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
      <p className="description">
        Incluye 14 días de prueba. Registras tu tarjeta ahora y no se te cobra hasta que termine la prueba; puedes cancelar antes.
        Precios en MXN por mes, sin IVA.
      </p>
      {returnState === "cancelled" && <p role="status">Cancelaste el pago. No se hizo ningún cargo. Puedes elegir un plan cuando quieras.</p>}
      {error && <p className="form-error" role="alert">{error}</p>}
      {!catalog && !error && <p className="description">Cargando planes...</p>}
      {catalog && catalog.storagePackages.length > 0 && (
        <label className="plan-storage-choice">
          Almacenamiento extra (opcional)
          <select value={storageGib} onChange={(event) => setStorageGib(Number(event.target.value))} aria-label="Almacenamiento extra">
            <option value={0}>Sin almacenamiento extra</option>
            {catalog.storagePackages.map((pack) => (
              <option key={pack.gib} value={pack.gib}>{storageOptionLabel(pack)}</option>
            ))}
          </select>
          <small>Se suma al plan Plus o Pro. El plan Max ya incluye almacenamiento ilimitado.</small>
        </label>
      )}
      {catalog && (
        <div className="public-plans-grid">
          {catalog.plans.map((plan) => (
            <article className="public-plan-card" key={plan.code}>
              <h2>{plan.name}</h2>
              <p className="public-plan-price">{priceFormat.format(plan.monthlyPriceMxn)} / mes</p>
              <ul>
                <li>{plan.includedUsers === null ? "Usuarios ilimitados" : `${plan.includedUsers} usuarios incluidos`}</li>
                <li>{plan.maxRooms === null ? "Consultorios ilimitados" : `${plan.maxRooms} consultorio(s)`}</li>
                <li>{plan.includedStorageBytes === null ? "Almacenamiento ilimitado" : `${formatStorage(plan.includedStorageBytes)} de almacenamiento`}</li>
                {plan.modules.map((module) => <li key={module}>{module}</li>)}
              </ul>
              <button className="btn primary" type="button" disabled={busyCode !== null} onClick={() => choose(plan.code)}>
                {busyCode === plan.code ? "Abriendo Stripe..." : `Empezar prueba de 14 días con ${plan.name}`}
              </button>
            </article>
          ))}
        </div>
      )}
      {testTools}
    </main>
  );
}
