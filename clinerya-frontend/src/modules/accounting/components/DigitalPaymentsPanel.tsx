import { useEffect, useMemo, useState } from "react";
import { IconAlertTriangle, IconReceipt, IconRefresh, IconSearch, IconX } from "@tabler/icons-react";
import { codiQrAttemptsApi, getFriendlyError, patientsApi } from "@shared/api/api";
import type { CodiPaymentAttemptResponse, CodiPaymentAttemptStatus } from "@modules/accounting/types";
import type { PatientResponse } from "@modules/patients/types";
import "./DigitalPaymentsPanel.css";

type StatusFilter = "ALL" | CodiPaymentAttemptStatus;

const statusLabels: Record<CodiPaymentAttemptStatus, string> = {
  ISSUED: "Esperando pago",
  PAID: "Pagado",
  REVIEW_REQUIRED: "Requiere revisión",
  EXPIRED: "Vencido"
};

const statusDescriptions: Record<CodiPaymentAttemptStatus, string> = {
  ISSUED: "El código QR sigue vigente.",
  PAID: "Pey confirmó el pago.",
  REVIEW_REQUIRED: "El resultado requiere revisión antes de considerarse pagado.",
  EXPIRED: "El plazo del código QR terminó sin confirmación de pago."
};

const statusClass: Record<CodiPaymentAttemptStatus, string> = {
  ISSUED: "issued",
  PAID: "paid",
  REVIEW_REQUIRED: "review",
  EXPIRED: "expired"
};

const currency = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN" });

function patientDisplayName(patient?: PatientResponse) {
  if (!patient) return "Paciente no disponible";
  return [patient.firstName, patient.lastNamePaterno, patient.lastNameMaterno].filter(Boolean).join(" ") || "Paciente no disponible";
}

function dateValue(value: string | null | undefined) {
  if (!value) return "Hora no disponible";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "Hora no disponible";
  return date.toLocaleString("es-MX", { dateStyle: "medium", timeStyle: "short" });
}

function dateOnly(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 10);
}

function attemptKey(attempt: CodiPaymentAttemptResponse) {
  return `${attempt.ticketId}:${attempt.createdAt}:${attempt.peyTransactionId ?? ""}`;
}

function timelineItems(attempt: CodiPaymentAttemptResponse) {
  const items = [{
    key: "issued",
    title: "QR emitido",
    time: attempt.createdAt,
    description: "Se generó un código de pago para este cargo.",
    state: "complete"
  }];

  if (attempt.status === "PAID") {
    items.push({
      key: "paid",
      title: "Pago confirmado",
      time: attempt.paidAt ?? "",
      description: "Pey confirmó la transacción como pagada.",
      state: "complete"
    });
  }

  if (attempt.status === "EXPIRED") {
    items.push({
      key: "expired",
      title: "QR vencido",
      time: attempt.expiresAt,
      description: "El QR venció sin confirmación de pago.",
      state: "attention"
    });
  } else {
    items.push({
      key: "expires",
      title: "Vigencia del QR",
      time: attempt.expiresAt,
      description: attempt.status === "PAID" ? "El QR dejó de estar disponible al concluir su vigencia." : "Límite de vigencia para completar el pago.",
      state: "upcoming"
    });
  }

  return items.sort((left, right) => {
    const leftTime = left.time ? new Date(left.time).getTime() : Number.MAX_SAFE_INTEGER;
    const rightTime = right.time ? new Date(right.time).getTime() : Number.MAX_SAFE_INTEGER;
    return leftTime - rightTime;
  });
}

export function DigitalPaymentsPanel({ clinicId }: { clinicId?: string }) {
  const [attempts, setAttempts] = useState<CodiPaymentAttemptResponse[]>([]);
  const [patients, setPatients] = useState<PatientResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState("");
  const [patientLookupUnavailable, setPatientLookupUnavailable] = useState(false);
  const [statusFilter, setStatusFilter] = useState<StatusFilter>("ALL");
  const [fromDate, setFromDate] = useState("");
  const [toDate, setToDate] = useState("");
  const [selectedKey, setSelectedKey] = useState<string | null>(null);

  const load = async (quiet = false) => {
    if (!clinicId) {
      setAttempts([]);
      setPatients([]);
      setLoading(false);
      return;
    }
    if (quiet) setRefreshing(true);
    else setLoading(true);
    setError("");
    const [attemptResult, patientResult] = await Promise.allSettled([
      codiQrAttemptsApi.listCodiAttempts(clinicId),
      patientsApi.listByClinic(clinicId)
    ]);
    if (attemptResult.status === "fulfilled") {
      const sorted = [...attemptResult.value].sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime());
      setAttempts(sorted);
    } else {
      setError(getFriendlyError(attemptResult.reason));
    }
    if (patientResult.status === "fulfilled") {
      setPatients(patientResult.value);
      setPatientLookupUnavailable(false);
    } else {
      setPatients([]);
      setPatientLookupUnavailable(true);
    }
    if (!quiet) setLoading(false);
    setRefreshing(false);
  };

  useEffect(() => {
    void load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clinicId]);

  const patientById = useMemo(() => new Map(patients.map((patient) => [patient.id, patient])), [patients]);
  const filteredAttempts = useMemo(() => attempts.filter((attempt) => {
    if (statusFilter !== "ALL" && attempt.status !== statusFilter) return false;
    const created = dateOnly(attempt.createdAt);
    if (fromDate && created < fromDate) return false;
    if (toDate && created > toDate) return false;
    return true;
  }), [attempts, fromDate, statusFilter, toDate]);
  const selectedAttempt = selectedKey ? filteredAttempts.find((attempt) => attemptKey(attempt) === selectedKey) : undefined;
  const counts = useMemo(() => attempts.reduce((result, attempt) => {
    result[attempt.status] += 1;
    return result;
  }, { ISSUED: 0, PAID: 0, REVIEW_REQUIRED: 0, EXPIRED: 0 }), [attempts]);

  const clearFilters = () => {
    setStatusFilter("ALL");
    setFromDate("");
    setToDate("");
  };

  return (
    <section className="digital-payments" aria-labelledby="digital-payments-title">
      <header className="digital-payments-header">
        <div>
          <span className="digital-payments-eyebrow">Cobros CoDi</span>
          <h2 id="digital-payments-title">Pagos digitales</h2>
          <p>Consulta el estado de los cargos y las confirmaciones recibidas.</p>
        </div>
        <button className="btn secondary digital-payments-refresh" type="button" onClick={() => void load(true)} disabled={loading || refreshing}>
          <IconRefresh size={16} className={refreshing ? "digital-payments-spinning" : ""} />
          Actualizar
        </button>
      </header>

      {error && <div className="digital-payments-error" role="alert"><IconAlertTriangle size={17} /><span>{error}</span><button type="button" onClick={() => void load()} aria-label="Reintentar carga"><IconRefresh size={15} /></button></div>}
      {patientLookupUnavailable && !error && <p className="digital-payments-note" role="status">No se pudieron cargar los nombres de pacientes. Los cargos siguen visibles sin exponer identificadores.</p>}

      <div className="digital-payments-summary" aria-label="Resumen de pagos digitales">
        <div className="digital-payments-summary-card is-issued"><span>Esperando pago</span><strong>{counts.ISSUED}</strong></div>
        <div className="digital-payments-summary-card is-paid"><span>Pagados</span><strong>{counts.PAID}</strong></div>
        <div className="digital-payments-summary-card is-review"><span>Requieren revisión</span><strong>{counts.REVIEW_REQUIRED}</strong></div>
        <div className="digital-payments-summary-card is-expired"><span>Vencidos</span><strong>{counts.EXPIRED}</strong></div>
      </div>

      <div className="digital-payments-filters" aria-label="Filtros de pagos digitales">
        <label>
          <span>Estado</span>
          <select value={statusFilter} onChange={(event) => setStatusFilter(event.target.value as StatusFilter)}>
            <option value="ALL">Todos</option>
            {(Object.keys(statusLabels) as CodiPaymentAttemptStatus[]).map((status) => <option key={status} value={status}>{statusLabels[status]}</option>)}
          </select>
        </label>
        <label>
          <span>Desde</span>
          <input type="date" value={fromDate} max={toDate || undefined} onChange={(event) => setFromDate(event.target.value)} />
        </label>
        <label>
          <span>Hasta</span>
          <input type="date" value={toDate} min={fromDate || undefined} onChange={(event) => setToDate(event.target.value)} />
        </label>
        <button className="digital-payments-clear" type="button" onClick={clearFilters} disabled={statusFilter === "ALL" && !fromDate && !toDate}>
          <IconX size={15} /> Limpiar filtros
        </button>
      </div>

      <div className="digital-payments-table-wrap">
        <table className="digital-payments-table">
          <thead><tr><th>Estado</th><th>Importe</th><th>Paciente</th><th>Creado</th><th>Vigencia</th><th aria-label="Acciones" /></tr></thead>
          <tbody>
            {loading ? (
              <tr><td colSpan={6}><div className="digital-payments-empty"><span className="digital-payments-loader" />Cargando pagos digitales…</div></td></tr>
            ) : filteredAttempts.length === 0 ? (
              <tr><td colSpan={6}><div className="digital-payments-empty"><IconSearch size={22} /><span>{error ? "No se pudo cargar la lista de pagos. Actualiza para volver a intentar." : attempts.length ? "No hay pagos que coincidan con estos filtros." : "Aún no hay intentos de pago digital."}</span></div></td></tr>
            ) : filteredAttempts.map((attempt) => {
              const key = attemptKey(attempt);
              return (
                <tr key={key} className={selectedKey === key ? "is-selected" : ""}>
                  <td><span className={`digital-payments-status is-${statusClass[attempt.status]}`}><i aria-hidden="true" />{statusLabels[attempt.status]}</span></td>
                  <td className="digital-payments-amount">{currency.format(attempt.amount)}</td>
                  <td className="digital-payments-patient">{patientDisplayName(patientById.get(attempt.patientId))}</td>
                  <td><span className="digital-payments-date">{dateValue(attempt.createdAt)}</span></td>
                  <td><span className="digital-payments-date">{dateValue(attempt.expiresAt)}</span></td>
                  <td><button className="digital-payments-detail-button" type="button" aria-expanded={selectedKey === key} onClick={() => setSelectedKey((current) => current === key ? null : key)}>{selectedKey === key ? "Cerrar" : "Ver detalle"}</button></td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      {selectedAttempt && (
        <article className="digital-payment-detail" aria-label="Detalle del pago digital">
          <header className="digital-payment-detail-header">
            <div>
              <span className={`digital-payments-status is-${statusClass[selectedAttempt.status]}`}><i aria-hidden="true" />{statusLabels[selectedAttempt.status]}</span>
              <h3>{patientDisplayName(patientById.get(selectedAttempt.patientId))}</h3>
              <p>{currency.format(selectedAttempt.amount)} · {statusDescriptions[selectedAttempt.status]}</p>
            </div>
            <button className="digital-payment-detail-close" type="button" onClick={() => setSelectedKey(null)} aria-label="Cerrar detalle"><IconX size={18} /></button>
          </header>
          <div className="digital-payment-timeline" aria-label="Línea del tiempo del pago">
            {timelineItems(selectedAttempt).map((item) => (
              <div className={`digital-payment-timeline-item is-${item.state}`} key={item.key}>
                <span className="digital-payment-timeline-marker" aria-hidden="true" />
                <div><div className="digital-payment-timeline-meta"><strong>{item.title}</strong><time>{dateValue(item.time)}</time></div><p>{item.description}</p></div>
              </div>
            ))}
          </div>
          <details className="digital-payment-technical">
            <summary>Referencias técnicas</summary>
            <dl>
              <div><dt>Ticket</dt><dd>{selectedAttempt.ticketId}</dd></div>
              {(selectedAttempt.peyTransactionIds?.length ? selectedAttempt.peyTransactionIds : selectedAttempt.peyTransactionId ? [selectedAttempt.peyTransactionId] : []).map((transactionId, index) => (
                <div key={`${transactionId}-${index}`}><dt>Transacción Pey{selectedAttempt.peyTransactionIds?.length ? ` ${index + 1}` : ""}</dt><dd>{transactionId}</dd></div>
              ))}
              {selectedAttempt.reviewReason && <div><dt>Motivo de revisión</dt><dd>{selectedAttempt.reviewReason}</dd></div>}
            </dl>
          </details>
        </article>
      )}

      {!loading && filteredAttempts.length > 0 && <footer className="digital-payments-footer">Mostrando {filteredAttempts.length} de {attempts.length} intentos</footer>}
      {!clinicId && <div className="digital-payments-empty"><IconReceipt size={22} /><span>Selecciona una clínica para consultar los pagos.</span></div>}
    </section>
  );
}
