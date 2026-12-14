import { useEffect, useState, type FormEvent } from "react";
import { ApiClientError, depositPolicyApi } from "@shared/api/api";
import type { DepositPolicyView } from "../types";
import { basisPointsToPercent, centsToFixedAmount, fixedAmountToCents, percentExample, percentToBasisPoints,
  validateDepositDraft, type DepositDraft } from "../logic/depositPolicy";

export function DepositPolicyForm({ clinicId, canManage, peyAccountActive }: {
  clinicId: string; canManage: boolean; peyAccountActive: boolean;
}) {
  const [view, setView] = useState<DepositPolicyView | null>(null);
  const [draft, setDraft] = useState<DepositDraft>({ enabled: false, mode: "FIXED", value: "", qrMinutes: "15" });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const fixedPreviewCents = fixedAmountToCents(draft.value);

  useEffect(() => {
    let live = true;
    depositPolicyApi.get(clinicId).then((next) => {
      if (!live) return;
      setView(next);
      setDraft({ enabled: next.enabled, mode: next.mode,
        value: next.mode === "FIXED" ? (next.fixedAmountCents == null ? "" : centsToFixedAmount(next.fixedAmountCents))
          : next.percentBasisPoints == null ? "" : basisPointsToPercent(next.percentBasisPoints),
        qrMinutes: String(next.qrTtlSeconds / 60) });
    }).catch((caught) => { if (live) setError(caught instanceof ApiClientError ? caught.message : "No se pudo cargar la política de anticipo."); });
    return () => { live = false; };
  }, [clinicId]);

  async function save(event: FormEvent) {
    event.preventDefault();
    if (!canManage || busy || !view) return;
    const valid = validateDepositDraft(draft, view);
    if ("error" in valid) { setError(valid.error); setNotice(""); return; }
    setBusy(true); setError(""); setNotice("");
    try {
      const next = await depositPolicyApi.save(clinicId, valid.body);
      setView(next); setNotice("Anticipo guardado.");
    } catch (caught) {
      setError(caught instanceof ApiClientError ? caught.message : "No se pudo guardar el anticipo.");
    } finally { setBusy(false); }
  }

  return <form className="pey-settings-section" onSubmit={save}>
    <h4>Anticipo de la cita</h4>
    <p className="wa-help">El anticipo genera cobros reales con tu cuenta de Pey.</p>
    {!view ? <p role="status">Cargando la política de anticipo…</p> : <>
      {!peyAccountActive && <p className="wa-help">Guarda y activa la cuenta bancaria CoDi de la clínica para habilitar el anticipo.</p>}
      <div className="wa-actions">
        <label className="wa-switch">
          <input type="checkbox" role="switch" checked={draft.enabled} disabled={!canManage || busy || !peyAccountActive}
            onChange={(e) => setDraft({ ...draft, enabled: e.target.checked })} />
          <span className="wa-switch-track" aria-hidden="true" /> Exigir anticipo
        </label>
      </div>
      <div className="wa-grid">
        <label className="field"><span>Modo</span><select value={draft.mode} disabled={!canManage || busy}
          onChange={(e) => setDraft({ ...draft, mode: e.target.value as DepositDraft["mode"], value: "" })}>
          <option value="FIXED">Monto fijo (MXN)</option><option value="PERCENT">Porcentaje del servicio</option>
        </select></label>
        <label className="field"><span>{draft.mode === "FIXED" ? "Monto (MXN)" : "Porcentaje (%)"}</span>
          <input inputMode="decimal" value={draft.value} disabled={!canManage || busy}
            onChange={(e) => setDraft({ ...draft, value: e.target.value })} /></label>
        <label className="field"><span>Vigencia del QR (minutos)</span>
          <input inputMode="numeric" value={draft.qrMinutes} disabled={!canManage || busy}
            onChange={(e) => setDraft({ ...draft, qrMinutes: e.target.value })} /></label>
      </div>
      {draft.mode === "PERCENT" ? <p className="wa-help">
        Se calcula sobre el precio fijo del servicio de la cita, tomado del catálogo de la clínica. El cálculo se redondea
        a centavos (mitad hacia arriba). Ejemplo: {percentExample(percentToBasisPoints(draft.value)) ?? "30.00 % de $800.00 = $240.00"}.
      </p> : <p className="wa-help">
        Se cobra el monto fijo configurado: {fixedPreviewCents == null ? "—" : `$${centsToFixedAmount(fixedPreviewCents)}`}.
      </p>}
      {canManage && <div className="wa-actions"><button className="btn primary" type="submit" disabled={busy}>Guardar anticipo</button></div>}
    </>}
    {error && <p className="alert error" role="alert">{error}</p>}
    {notice && <p role="status">{notice}</p>}
  </form>;
}
