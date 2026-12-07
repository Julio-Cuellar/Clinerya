import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { formatStorage, quotaLevel, quotaPercent, quotaWarnings } from "../planQuota";
import type { ClinicPlan, PlanUsage } from "../types";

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

export function PlanSettingsPanel({ clinicId }: { clinicId?: string }) {
  const [plan, setPlan] = useState<ClinicPlan | null>(null);
  const [usage, setUsage] = useState<PlanUsage | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (!clinicId) {
      setLoading(false);
      return;
    }
    let cancelled = false;
    setLoading(true);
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
  }, [clinicId]);

  if (!clinicId) return <p className="description">Selecciona una clínica para ver su plan.</p>;
  if (loading) return <p className="description">Cargando plan...</p>;
  if (error) return <p className="form-error" role="alert">{error}</p>;
  if (!plan?.hasPlan || !usage) {
    return (
      <p className="description">
        Esta clínica todavía no tiene un plan asignado. Contacta a soporte para activarlo.
      </p>
    );
  }

  const warnings = quotaWarnings(usage);
  return (
    <section className="plan-settings-panel">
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
    </section>
  );
}
