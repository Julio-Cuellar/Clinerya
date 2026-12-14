import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { InvoiceHistory } from "./InvoiceHistory";
import { PlanCard, priceFormat } from "./PlanCard";
import { buildAssignPlanRequest } from "../assignPlan";
import { billingReturnState, newIdempotencyKey } from "../billingReturn";
import { formatStorage, quotaLevel, quotaPercent, quotaWarnings } from "../planQuota";
import { canCheckout, planPhase, statusLabel, statusTone, type PlanPhase } from "../planView";
import { noPlanIntro, planButtonLabel } from "../trialCopy";
import type { ClinicPlan, PlanCatalog, PlanCode, PlanStatus, PlanUsage } from "../types";
import { useTrialAvailable } from "../useTrialAvailable";

function UsageMeter({ label, used, limit, display }: { label: string; used: number; limit: number | null; display: (value: number) => string }) {
  const percent = quotaPercent(used, limit);
  const level = quotaLevel(used, limit);
  return (
    <div className="usage-meter" data-level={level}>
      <span className="usage-meter-label">{label}</span>
      <p className="usage-meter-value">
        <strong>{display(used)}</strong> <span>de {limit === null ? "ilimitado" : display(limit)}</span>
      </p>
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

function StatusBadge({ phase }: { phase: PlanPhase }) {
  return <span className="plan-badge" data-tone={statusTone(phase)}>{statusLabel(phase)}</span>;
}

/** Línea de precio del plan vigente: "$599 al mes, sin IVA · 2 usuarios extra". */
function priceLine(plan: ClinicPlan, catalog: PlanCatalog | null): string {
  const base = catalog?.plans.find((item) => item.code === plan.planCode);
  const parts: string[] = [];
  if (base) parts.push(`${priceFormat.format(base.monthlyPriceMxn)} al mes, sin IVA`);
  if (plan.extraUsers) parts.push(`${plan.extraUsers} usuario(s) extra`);
  if (plan.extraStorageBytes) parts.push(`${formatStorage(plan.extraStorageBytes)} de almacenamiento extra`);
  return parts.join(" · ");
}

function PlanSkeleton() {
  return (
    <div className="plan-skeleton" role="status" aria-label="Cargando plan" aria-busy="true">
      <div className="plan-skeleton-block tall" />
      <div className="plan-skeleton-row">
        <div className="plan-skeleton-block" />
        <div className="plan-skeleton-block" />
        <div className="plan-skeleton-block" />
      </div>
    </div>
  );
}

// Los permisos efectivos viven en la sesion del AppShell: recargar es lo mas simple y fiable.
const reloadPermissions = () => window.setTimeout(() => window.location.reload(), 600);

/**
 * Plan y facturación de la clínica: resumen del plan, uso frente a los límites, comparación de planes
 * e historial de facturas. Con una suscripción vigente solo se ofrece el portal de Stripe; el Checkout
 * queda para clínicas sin plan o con el plan vencido.
 */
export function PlanSettingsPanel({ clinicId, platformAdmin }: { clinicId?: string; platformAdmin?: boolean }) {
  const [plan, setPlan] = useState<ClinicPlan | null>(null);
  const [usage, setUsage] = useState<PlanUsage | null>(null);
  const [catalog, setCatalog] = useState<PlanCatalog | null>(null);
  const [error, setError] = useState("");
  const [actionError, setActionError] = useState("");
  const [loading, setLoading] = useState(true);
  const [canAssign, setCanAssign] = useState(false);
  const [busy, setBusy] = useState<PlanCode | "portal" | null>(null);
  const [returnState] = useState(() => billingReturnState(window.location.search));
  const [reloadTick, setReloadTick] = useState(0);
  const trial = useTrialAvailable(clinicId);

  useEffect(() => {
    if (!clinicId || platformAdmin !== true) {
      setCanAssign(false);
      return;
    }
    // 403 (no es admin de plataforma) o 404 (flag apagado): el selector simplemente no aparece.
    let cancelled = false;
    planApi.manualAssignmentAvailable(clinicId)
      .then(() => { if (!cancelled) setCanAssign(true); })
      .catch(() => { if (!cancelled) setCanAssign(false); });
    return () => { cancelled = true; };
  }, [clinicId, platformAdmin]);

  useEffect(() => {
    planApi.publicCatalog().then(setCatalog).catch(() => setCatalog(null));
  }, []);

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
  if (loading) return <PlanSkeleton />;
  if (error) return <p className="form-error" role="alert">{error}</p>;

  const phase = planPhase(plan);
  const live = phase === "active" || phase === "grace";

  const go = async (key: PlanCode | "portal", open: () => Promise<{ url: string }>) => {
    setActionError("");
    setBusy(key);
    try {
      const { url } = await open();
      window.location.assign(url);
    } catch (caught) {
      setActionError(getFriendlyError(caught));
      setBusy(null);
    }
  };
  const openPortal = () => go("portal", () => planApi.openBillingPortal(clinicId));
  // El almacenamiento extra se ofrecerá más adelante: por ahora el Checkout nunca lo incluye.
  const subscribe = (planCode: PlanCode) =>
    go(planCode, () => planApi.startCheckout(clinicId, { planCode, extraUsers: 0, storageGib: 0 }, newIdempotencyKey()));

  const returnBanner = returnState === "success"
    ? (plan?.hasPlan
      ? <p className="plan-notice" data-tone="success" role="status">Pago confirmado. Tu plan ya está activo.</p>
      : <p className="plan-notice" data-tone="info" role="status">Estamos confirmando tu pago con Stripe. Tu plan se activa en cuanto se confirme; no cierres esta pantalla.</p>)
    : returnState === "cancelled"
      ? <p className="plan-notice" data-tone="info" role="status">Cancelaste el pago. No se hizo ningún cargo ni cambio en tu plan.</p>
      : null;

  const warnings = usage && live ? quotaWarnings(usage) : [];

  const plans = catalog?.plans ?? [];
  const checkoutAllowed = canCheckout(phase);

  return (
    <section className="plan-settings-panel">
      {returnBanner}

      {phase === "none" && <p className="plan-notice" data-tone="info">{noPlanIntro(trial)}</p>}

      {plan?.hasPlan && (
        <div className="plan-summary">
          <div className="plan-summary-main">
            <div className="plan-summary-title">
              <h4>Plan {plan.planName}</h4>
              <StatusBadge phase={phase} />
            </div>
            {priceLine(plan, catalog) && <p className="description">{priceLine(plan, catalog)}</p>}
          </div>
          {live && (
            <div className="plan-summary-actions">
              <button className="btn primary" type="button" disabled={busy !== null} onClick={openPortal}>
                {busy === "portal" ? "Abriendo Stripe..." : "Administrar suscripción"}
              </button>
              <small>Cambio de plan, tarjeta y cancelación en Stripe.</small>
            </div>
          )}
        </div>
      )}

      {phase === "grace" && (
        <p className="plan-notice" data-tone="warning" role="status">
          No pudimos cobrar tu suscripción. Actualiza tu método de pago en Administrar suscripción para no perder el acceso.
        </p>
      )}
      {phase === "lapsed" && (
        <p className="plan-notice" data-tone="danger" role="status">
          Tu plan venció y la clínica está en modo solo lectura. Suscríbete de nuevo para volver a trabajar.
        </p>
      )}
      {warnings.map((warning) => (
        <p className="plan-notice" data-tone={warning.level === "exceeded" ? "danger" : "warning"} role="status" key={warning.type}>
          {warning.level === "exceeded"
            ? `${warning.label}: alcanzaste el límite de tu plan. No podrás agregar más hasta ampliarlo.`
            : `${warning.label}: estás cerca del límite de tu plan (${warning.percent}%).`}
        </p>
      ))}

      {plan?.hasPlan && usage && (
        <div className="usage-meters">
          <UsageMeter label="Usuarios" used={usage.collaborators} limit={usage.userLimit} display={String} />
          <UsageMeter label="Consultorios" used={usage.activeRooms} limit={usage.roomLimit} display={String} />
          <UsageMeter label="Almacenamiento" used={usage.storageBytes} limit={usage.storageLimitBytes} display={formatStorage} />
        </div>
      )}

      {actionError && <p className="form-error" role="alert">{actionError}</p>}

      {plans.length > 0 && (
        <section className="plan-compare" aria-labelledby="plan-compare-title">
          <h4 id="plan-compare-title">{live ? "Compara los planes" : "Elige un plan"}</h4>
          {live && <p className="description">Para cambiar de plan usa Administrar suscripción.</p>}
          <div className="plan-card-grid">
            {plans.map((item) => (
              <PlanCard
                key={item.code}
                plan={item}
                current={live && item.code === plan?.planCode}
                action={checkoutAllowed
                  ? {
                    label: busy === item.code ? "Abriendo Stripe..." : planButtonLabel(trial, item.name),
                    onClick: () => subscribe(item.code),
                    busy: busy !== null
                  }
                  : undefined}
              />
            ))}
          </div>
        </section>
      )}

      {plan?.hasPlan && <InvoiceHistory clinicId={clinicId} />}
      {canAssign && <PlanAdminSelector clinicId={clinicId} current={plan} onChanged={reloadPermissions} />}
    </section>
  );
}
