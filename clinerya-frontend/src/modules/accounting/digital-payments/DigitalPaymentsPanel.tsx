import { useEffect, useMemo, useState } from "react";
import { IconChevronLeft, IconChevronRight, IconSearch } from "@tabler/icons-react";
import { digitalPaymentsApi, getFriendlyError, patientsApi } from "@shared/api/api";
import { DigitalPaymentDetail } from "./DigitalPaymentDetail";
import { DigitalPaymentsSummaryCards } from "./DigitalPaymentsSummaryCards";
import { buildDigitalPaymentsQuery, formatCents, isDigitalPaymentError } from "./logic";
import { digitalPaymentStatuses, type DigitalPaymentDetail as DetailData, type DigitalPaymentRow, type DigitalPaymentsFilters, type DigitalPaymentsPage, type DigitalPaymentsSummary } from "./types";
import type { PatientResponse } from "@modules/patients/types";
import "./digital-payments.css";

const initialFilters: DigitalPaymentsFilters = {
  statuses: [], from: "", to: "", minAmount: "", maxAmount: "", patientId: "", requestId: "", onlyErrors: false, page: 0, size: 20
};

export function DigitalPaymentsPanel({ clinicId, intentId, onOpenIntent }: { clinicId?: string; intentId: string | null; onOpenIntent: (intentId: string | null) => void }) {
  const [filters, setFilters] = useState(initialFilters);
  const [data, setData] = useState<DigitalPaymentsPage | null>(null);
  const [summary, setSummary] = useState<DigitalPaymentsSummary | null>(null);
  const [patients, setPatients] = useState<PatientResponse[]>([]);
  const [detail, setDetail] = useState<DetailData | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [detailLoading, setDetailLoading] = useState(false);

  useEffect(() => {
    if (!clinicId) return;
    let active = true;
    setLoading(true);
    setError("");
    Promise.all([digitalPaymentsApi.list(clinicId, buildDigitalPaymentsQuery(filters)), digitalPaymentsApi.summary(clinicId)])
      .then(([page, counts]) => { if (active) { setData(page); setSummary(counts); } })
      .catch((reason) => { if (active) setError(getFriendlyError(reason)); })
      .finally(() => { if (active) setLoading(false); });
    patientsApi.listByClinic(clinicId).then((items) => { if (active) setPatients(items); }).catch(() => { if (active) setPatients([]); });
    return () => { active = false; };
  }, [clinicId, filters]);

  useEffect(() => {
    if (!clinicId || !intentId) { setDetail(null); return; }
    let active = true;
    setDetailLoading(true);
    setError("");
    digitalPaymentsApi.detail(clinicId, intentId)
      .then((result) => { if (active) setDetail(result); })
      .catch((reason) => { if (active) { setDetail(null); setError(getFriendlyError(reason)); } })
      .finally(() => { if (active) setDetailLoading(false); });
    return () => { active = false; };
  }, [clinicId, intentId]);

  const statuses = useMemo(() => digitalPaymentStatuses, []);
  const patientNames = useMemo(() => new Map(patients.map((patient) => [patient.id, [patient.firstName, patient.lastNamePaterno, patient.lastNameMaterno].filter(Boolean).join(" ")])), [patients]);
  const updateFilter = <K extends keyof DigitalPaymentsFilters>(key: K, value: DigitalPaymentsFilters[K]) => {
    setFilters((current) => ({ ...current, [key]: value, page: key === "page" ? value as number : 0 }));
  };
  const toggleStatus = (status: string) => {
    updateFilter("statuses", filters.statuses.includes(status) ? filters.statuses.filter((item) => item !== status) : [...filters.statuses, status]);
  };
  const nextPage = (page: number) => updateFilter("page", Math.max(0, page));

  if (intentId) {
    if (detailLoading) return <section className="digital-payments-panel" aria-busy="true"><p role="status">Cargando detalle del pago…</p></section>;
    if (error && !detail) return <section className="digital-payments-panel"><div className="digital-api-error" role="alert">{error}</div><button className="btn ghost" onClick={() => onOpenIntent(null)} type="button">Volver a pagos</button></section>;
    if (detail) return <DigitalPaymentDetail detail={detail} clinicId={clinicId ?? ""} onBack={() => onOpenIntent(null)} />;
  }

  return (
    <section className="digital-payments-panel" aria-labelledby="digital-payments-title">
      <header className="digital-panel-heading"><div><span className="digital-eyebrow">Contabilidad</span><h2 id="digital-payments-title">Pagos digitales</h2><p>Consulta los intentos de cobro y la evidencia registrada.</p></div></header>
      {summary && <DigitalPaymentsSummaryCards summary={summary} />}
      <form className="digital-filters" aria-label="Filtros de pagos digitales" onSubmit={(event) => event.preventDefault()}>
        <fieldset className="digital-status-filter"><legend>Estado</legend><div>{statuses.map((status) => <label key={status}><input type="checkbox" checked={filters.statuses.includes(status)} onChange={() => toggleStatus(status)} />{status}</label>)}</div></fieldset>
        <label>Desde<input type="date" value={filters.from} onChange={(event) => updateFilter("from", event.target.value)} /></label>
        <label>Hasta<input type="date" value={filters.to} onChange={(event) => updateFilter("to", event.target.value)} /></label>
        <label>Monto mínimo (MXN)<input type="number" min="0" step="0.01" value={filters.minAmount} onChange={(event) => updateFilter("minAmount", event.target.value)} /></label>
        <label>Monto máximo (MXN)<input type="number" min="0" step="0.01" value={filters.maxAmount} onChange={(event) => updateFilter("maxAmount", event.target.value)} /></label>
        <label>Paciente<input aria-label="Paciente por ID" placeholder="ID del paciente" value={filters.patientId} onChange={(event) => updateFilter("patientId", event.target.value)} /></label>
        <label>Solicitud<input value={filters.requestId} onChange={(event) => updateFilter("requestId", event.target.value)} /></label>
        <label className="digital-only-errors"><input type="checkbox" checked={filters.onlyErrors} onChange={(event) => updateFilter("onlyErrors", event.target.checked)} />Solo con error</label>
      </form>
      {error && <div className="digital-api-error" role="alert">{error}</div>}
      {loading && <p role="status" className="digital-loading">Cargando pagos digitales…</p>}
      {data && !loading && data.rows.length === 0 && <p className="digital-empty-state">No hay pagos digitales para estos filtros.</p>}
      {data && data.rows.length > 0 && (
        <>
          <div className="digital-table-wrap"><table className="digital-payments-table">
            <caption>Intentos de pago digital ({data.total})</caption>
            <thead><tr><th>Estado</th><th>Importe</th><th>Paciente</th><th>Solicitud</th><th>Intento</th><th>Última actualización</th><th>Error</th><th><span className="sr-only">Detalle</span></th></tr></thead>
            <tbody>{data.rows.map((row: DigitalPaymentRow) => <tr key={row.intentId}>
              <td><span className={`digital-status status-${row.status.toLowerCase()}`}>{row.status}</span></td>
              <td>{formatCents(row.amountCents)}</td><td>{patientNames.get(row.patientId) || "Paciente no disponible"}</td><td>{row.requestId}</td><td>{row.attemptNumber}</td>
              <td>{new Date(row.updatedAt).toLocaleString("es-MX", { timeZone: "UTC" })} UTC</td>
              <td>{isDigitalPaymentError(row) ? <span className="digital-error-chip">{row.failureReason || row.lastCauseCode || `HTTP ${row.lastHttpStatus ?? ""}`}</span> : "—"}</td>
              <td><button type="button" className="btn ghost digital-open-detail" aria-label={`Ver detalle de ${row.intentId}`} onClick={() => onOpenIntent(row.intentId)}><IconSearch size={15} aria-hidden="true" /> Ver detalle</button></td>
            </tr>)}</tbody>
          </table></div>
          <nav className="digital-pagination" aria-label="Paginación de pagos digitales"><span>Página {data.page + 1} · {data.total} resultados</span>
            <button type="button" className="btn ghost" aria-label="Página anterior" disabled={data.page <= 0} onClick={() => nextPage(data.page - 1)}><IconChevronLeft size={16} aria-hidden="true" />Anterior</button>
            <button type="button" className="btn ghost" aria-label="Página siguiente" disabled={(data.page + 1) * data.size >= data.total} onClick={() => nextPage(data.page + 1)}>Siguiente<IconChevronRight size={16} aria-hidden="true" /></button>
          </nav>
        </>
      )}
    </section>
  );
}
