import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { InvoiceHistory } from "./InvoiceHistory";
import { buildAssignPlanRequest } from "../assignPlan";
import { billingReturnState, newIdempotencyKey } from "../billingReturn";
import { checkoutStorageFor, storageOptionLabel } from "../checkoutExtras";
import { formatStorage, quotaLevel, quotaPercent, quotaWarnings } from "../planQuota";
import { noPlanIntro, payButtonLabel, type TrialAvailability } from "../trialCopy";
import type { ClinicPlan, PlanCatalog, PlanCode, PlanStatus, PlanUsage } from "../types";
import { useTrialAvailable } from "../useTrialAvailable";

function QuotaRow({ label, used, limit, display }: { label: string; used: number; limit: number | null; display: (value: number) => string }) {
  const percent = quotaPercent(used, limit);
  const level = quotaLevel(used, limit);
  return (
    <div className="plan-quota-row" data-level={level}>
      <div className="plan-quota-head">
        <strong>{label}</strong>
        <span>{display(used)} de {limit === null ? "ilimitado" : display(limit)}</span>
      </div>
      {percent !== null && (
        <progress value={percent} max={100} aria-label={`Uso de ${label}`} />
      )}
    </div>
  );
}

const PLAN_OPTIONS: PlanCode[] = ["PLUS", "PRO", "MAX"];
const STATUS_OPTIONS: PlanStatus[] = ["ACTIVE", "GRACE", "LAPSED"];

/** Selector de pruebas: cambia el plan de la clinica sin Stripe (solo admin de plataforma, flag encendido). */
export function PlanAdminSelector({ clinicId, current, onChanged }: { clinicId: string; current: ClinicPlan | null; onChanged: () => void }) {
  const [planCode, setPlanCode] = useState<PlanCode>(current?.planCode ?? "PLUS");
  const [status, setStatus] = useState<PlanStatus>("ACTIVE");
  const [extraUsers, setExtraUsers] = useState(0);
  const [extraStorageGib, setExtraStorageGib] = useState(0);
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");

  const apply = async () => {
    setMessage("");
    setError("");
    const built = buildAssignPlanRequest({ planCode, status, extraUsers, extraStorageGib, reason: "" });
    if (!built.ok) {
      setError(built.error);
      return;
    }
    setSaving(true);
    try {
      await planApi.assignPlan(clinicId, built.request);
      setMessage("Plan actualizado. Recargando permisos...");
      onChanged();
    } catch (caught) {
      setError(getFriendlyError(caught));
    } finally {
      setSaving(false);
    }
  };

  return (
    <section className="plan-admin-selector">
      <h4>Asignar plan (prueba, sin Stripe)</h4>
      <p className="description">Visible solo para administradores de plataforma con la asignación manual activada.</p>
      <label>
        Plan
        <select value={planCode} onChange={(event) => setPlanCode(event.target.value as PlanCode)} aria-label="Plan a asignar">
          {PLAN_OPTIONS.map((code) => <option key={code} value={code}>{code}</option>)}
        </select>
      </label>
      <label>
        Estado
        <select value={status} onChange={(event) => setStatus(event.target.value as PlanStatus)} aria-label="Estado del plan">
          {STATUS_OPTIONS.map((value) => <option key={value} value={value}>{value}</option>)}
        </select>
      </label>
      <label>
        Usuarios extra
        <input type="number" min={0} value={extraUsers} onChange={(event) => setExtraUsers(Number(event.target.value))} />
      </label>
      <label>
        Almacenamiento extra (GB)
        <input type="number" min={0} value={extraStorageGib} onChange={(event) => setExtraStorageGib(Number(event.target.value))} />
      </label>
      <button className="btn primary" type="button" disabled={saving} onClick={apply}>Aplicar plan</button>
      {message && <p role="status">{message}</p>}
      {error && <p className="form-error" role="alert">{error}</p>}
    </section>
  );
}

/** Pago con Stripe: abre Checkout (con prueba de 14 días solo en la primera suscripción) o el portal del cliente. */
function PlanPaymentActions({ clinicId, hasPlan, trial }: { clinicId: string; hasPlan: boolean; trial: TrialAvailability }) {
  const [planCode, setPlanCode] = useState<PlanCode>("PRO");
  const [extraUsers, setExtraUsers] = useState(0);
  const [storageGib, setStorageGib] = useState(0);
  const [catalog, setCatalog] = useState<PlanCatalog | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    planApi.publicCatalog().then(setCatalog).catch(() => setCatalog(null));
  }, []);

  const selectedPlan = catalog?.plans.find((item) => item.code === planCode);
  const storage = checkoutStorageFor(selectedPlan, storageGib, catalog?.storagePackages ?? []);

  const go = async (open: () => Promise<{ url: string }>) => {
    setError("");
    setBusy(true);
    try {
      const { url } = await open();
      window.location.assign(url);
    } catch (caught) {
      setError(getFriendlyError(caught));
      setBusy(false);
    }
  };

  return (
    <section className="plan-payment-actions">
      <h4>Pago de la suscripción</h4>
      <label>
        Plan
        <select value={planCode} onChange={(event) => setPlanCode(event.target.value as PlanCode)} aria-label="Plan a contratar">
          {PLAN_OPTIONS.map((code) => <option key={code} value={code}>{code}</option>)}
        </select>
      </label>
      <label>
        Usuarios extra
        <input type="number" min={0} value={extraUsers} onChange={(event) => setExtraUsers(Math.max(0, Math.trunc(Number(event.target.value) || 0)))} />
      </label>
      {catalog && catalog.storagePackages.length > 0 && (
        <label>
          Almacenamiento extra
          <select
            value={storage}
            disabled={selectedPlan?.includedStorageBytes === null}
            onChange={(event) => setStorageGib(Number(event.target.value))}
            aria-label="Almacenamiento extra"
          >
            <option value={0}>{selectedPlan?.includedStorageBytes === null ? "Incluido (ilimitado)" : "Sin almacenamiento extra"}</option>
            {catalog.storagePackages.map((pack) => (
              <option key={pack.gib} value={pack.gib}>{storageOptionLabel(pack)}</option>
            ))}
          </select>
        </label>
      )}
      <button
        className="btn primary"
        type="button"
        disabled={busy}
        onClick={() => go(() => planApi.startCheckout(clinicId, { planCode, extraUsers, storageGib: storage }, newIdempotencyKey()))}
      >
        {payButtonLabel(trial)}
      </button>
      {hasPlan && (
        <button className="btn secondary" type="button" disabled={busy} onClick={() => go(() => planApi.openBillingPortal(clinicId))}>
          Administrar suscripción
        </button>
      )}
      {error && <p className="form-error" role="alert">{error}</p>}
    </section>
  );
}

// Los permisos efectivos viven en la sesion del AppShell: recargar es lo mas simple y fiable.
const reloadPermissions = () => window.setTimeout(() => window.location.reload(), 600);

export function PlanSettingsPanel({ clinicId }: { clinicId?: string }) {
  const [plan, setPlan] = useState<ClinicPlan | null>(null);
  const [usage, setUsage] = useState<PlanUsage | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [canAssign, setCanAssign] = useState(false);
  const [returnState] = useState(() => billingReturnState(window.location.search));
  const [reloadTick, setReloadTick] = useState(0);
  const trial = useTrialAvailable(clinicId);

  useEffect(() => {
    if (!clinicId) return;
    // 403 (no es admin de plataforma) o 404 (flag apagado): el selector simplemente no aparece.
    planApi.manualAssignmentAvailable(clinicId).then(() => setCanAssign(true)).catch(() => setCanAssign(false));
  }, [clinicId]);

  useEffect(() => {
    if (!clinicId) {
      setLoading(false);
      return;
    }
    let cancelled = false;
    if (reloadTick === 0) setLoading(true);
    setError("");
    Promise.all([planApi.clinicPlan(clinicId), planApi.clinicUsage(clinicId)])
      .then(([loadedPlan, loadedUsage]) => {
        if (cancelled) return;
        setPlan(loadedPlan);
        setUsage(loadedUsage);
      })
      .catch((caught) => {
        if (!cancelled) setError(getFriendlyError(caught));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [clinicId, reloadTick]);

  // Al volver de Checkout el plan aun puede no estar activo: solo el webhook lo activa, asi que
  // se consulta de nuevo hasta que llegue invoice.paid (maximo ~1 minuto).
  useEffect(() => {
    if (returnState !== "success" || plan?.hasPlan) return;
    let attempts = 0;
    const timer = window.setInterval(() => {
      attempts += 1;
      setReloadTick((tick) => tick + 1);
      if (attempts >= 20) window.clearInterval(timer);
    }, 3000);
    return () => window.clearInterval(timer);
  }, [returnState, plan?.hasPlan]);

  if (!clinicId) return <p className="description">Selecciona una clínica para ver su plan.</p>;
  if (loading) return <p className="description">Cargando plan...</p>;
  if (error) return <p className="form-error" role="alert">{error}</p>;
  const returnBanner = returnState === "success"
    ? (plan?.hasPlan
      ? <p role="status">Pago confirmado. Tu plan ya está activo.</p>
      : <p role="status">Estamos confirmando tu pago con Stripe. Tu plan se activa en cuanto se confirme; no cierres esta pantalla.</p>)
    : returnState === "cancelled"
      ? <p role="status">Cancelaste el pago. No se hizo ningún cargo ni cambio en tu plan.</p>
      : null;

  if (!plan?.hasPlan || !usage) {
    return (
      <>
        {returnBanner}
        <p className="description">{noPlanIntro(trial)}</p>
        {clinicId && <PlanPaymentActions clinicId={clinicId} hasPlan={false} trial={trial} />}
        {canAssign && clinicId && <PlanAdminSelector clinicId={clinicId} current={plan} onChanged={reloadPermissions} />}
      </>
    );
  }

  const warnings = quotaWarnings(usage);
  return (
    <section className="plan-settings-panel">
      {returnBanner}
      <h3>Plan {plan.planName}</h3>
      <p className="description">Estado: {plan.status}</p>
      {warnings.map((warning) => (
        <p className={`plan-quota-warning ${warning.level}`} role="status" key={warning.type}>
          {warning.level === "exceeded"
            ? `${warning.label}: alcanzaste el límite de tu plan. No podrás agregar más hasta ampliarlo.`
            : `${warning.label}: estás cerca del límite de tu plan (${warning.percent}%).`}
        </p>
      ))}
      <QuotaRow label="Usuarios" used={usage.collaborators} limit={usage.userLimit} display={String} />
      <QuotaRow label="Consultorios" used={usage.activeRooms} limit={usage.roomLimit} display={String} />
      <QuotaRow label="Almacenamiento" used={usage.storageBytes} limit={usage.storageLimitBytes} display={formatStorage} />
      <PlanPaymentActions clinicId={clinicId} hasPlan trial={trial} />
      <InvoiceHistory clinicId={clinicId} />
      {canAssign && <PlanAdminSelector clinicId={clinicId} current={plan} onChanged={reloadPermissions} />}
    </section>
  );
}
