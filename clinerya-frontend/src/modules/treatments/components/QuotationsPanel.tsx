import { useEffect, useState } from "react";
import { IconArrowLeft, IconCalendar, IconFileText, IconPlus } from "@tabler/icons-react";
import { getFriendlyError, quotationsApi, treatmentCatalogApi } from "@shared/api/api";
import {
  QUOTATION_STATUS_BADGES,
  QUOTATION_STATUS_LABELS,
  type QuotationResponse
} from "@modules/treatments/quotationTypes";
import type { TreatmentCatalogItemResponse } from "@modules/treatments/types";
import type { ClinicResponse } from "@modules/clinics/types";
import { getClinicProfileFor } from "@shared/utils/clinicProfile";
import type { PatientResponse } from "@modules/patients/types";
import { QuotationEditorScreen } from "@modules/treatments/components/QuotationEditorScreen";
import { QuotationDetailModal } from "@modules/treatments/components/QuotationDetailModal";
import "./treatmentsViews.css";

const currencyFormatter = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN" });

export function QuotationsPanel({
  clinicId,
  clinic,
  patient,
  onChangePatient
}: {
  clinicId: string;
  clinic?: ClinicResponse;
  patient: PatientResponse;
  onChangePatient: () => void;
}) {
  const [quotations, setQuotations] = useState<QuotationResponse[]>([]);
  const [catalogItems, setCatalogItems] = useState<TreatmentCatalogItemResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [creating, setCreating] = useState(false);
  const [viewing, setViewing] = useState<QuotationResponse | null>(null);
  const [editing, setEditing] = useState<QuotationResponse | null>(null);

  const load = () => {
    setLoading(true);
    setError("");
    Promise.all([quotationsApi.listByPatient(patient.id, clinicId), treatmentCatalogApi.list(clinicId)])
      .then(([quotationList, catalogList]) => {
        setQuotations(quotationList);
        setCatalogItems(catalogList.filter((item) => item.active));
      })
      .catch((caught) => setError(getFriendlyError(caught)))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clinicId, patient.id]);

  if (creating || editing) {
    return (
      <QuotationEditorScreen
        patientId={patient.id}
        clinicId={clinicId}
        patient={patient}
        quotation={editing ?? undefined}
        catalogItems={catalogItems}
        profile={getClinicProfileFor(clinic)}
        onClose={() => {
          setCreating(false);
          setEditing(null);
        }}
        onSaved={() => {
          setCreating(false);
          setEditing(null);
          load();
        }}
      />
    );
  }

  return (
    <article className="panel full treatments-quotations-panel">
      <div className="treatment-quotation-heading">
        <div>
          <span className="treatment-eyebrow">Expediente del paciente</span>
          <h2>{patient.firstName} {patient.lastNamePaterno} {patient.lastNameMaterno}</h2>
          <p>Cotizaciones de tratamiento y seguimiento de propuestas.</p>
        </div>
        <div className="treatment-quotation-heading-actions">
          <button className="btn primary" type="button" onClick={() => setCreating(true)}>
            <IconPlus size={16} aria-hidden="true" />
            Nueva cotización
          </button>
          <button className="btn secondary" type="button" onClick={onChangePatient}>
            <IconArrowLeft size={16} aria-hidden="true" />
            Cambiar paciente
          </button>
        </div>
      </div>

      {!loading && quotations.length > 0 && (
        <div className="treatment-quotation-summary" aria-label="Resumen de cotizaciones">
          <span><IconFileText size={16} aria-hidden="true" /> {quotations.length} {quotations.length === 1 ? "cotización" : "cotizaciones"}</span>
          <span>{quotations.filter((quotation) => quotation.status === "DRAFT").length} en borrador</span>
        </div>
      )}

      {loading && (
        <div className="clinic-list">
          <div className="clinic-row">
            <strong>Cargando cotizaciones...</strong>
          </div>
        </div>
      )}

      {!loading && quotations.length === 0 && (
        <div className="treatment-quotation-empty">
          <div className="treatment-empty-icon"><IconFileText size={22} aria-hidden="true" /></div>
          <div>
            <strong>Sin cotizaciones registradas</strong>
            <span>Crea la primera cotización de tratamiento para este paciente</span>
          </div>
          <button className="btn secondary" type="button" onClick={() => setCreating(true)}>
            <IconPlus size={16} aria-hidden="true" /> Crear cotización
          </button>
        </div>
      )}

      {!loading && quotations.length > 0 && (
        <div className="treatment-quotation-grid">
          {quotations.map((quotation) => {
            const statusBadge = QUOTATION_STATUS_BADGES[quotation.status];
            return (
              <article className="treatment-quotation-card" key={quotation.id}>
                <div className="treatment-quotation-card-head">
                  <span className="treatment-quotation-date"><IconCalendar size={15} aria-hidden="true" /> {quotation.quotationDate}</span>
                  <span className={`badge ${statusBadge}`}>{QUOTATION_STATUS_LABELS[quotation.status]}</span>
                </div>
                {quotation.validUntil && <span className="treatment-quotation-validity">Válida hasta {quotation.validUntil}</span>}
                <div className="treatment-quotation-total">
                  <small>Total cotizado</small>
                  <strong>{currencyFormatter.format(quotation.grandTotal)}</strong>
                </div>
                {quotation.notes && <p className="treatment-quotation-note">{quotation.notes}</p>}
                <div className="treatment-quotation-card-actions">
                  <button className="btn secondary" type="button" onClick={() => setViewing(quotation)}>Ver detalle</button>
                  {quotation.status === "DRAFT" && (
                    <button className="btn ghost" type="button" onClick={() => setEditing(quotation)}>Editar borrador</button>
                  )}
                </div>
              </article>
            );
          })}
        </div>
      )}

      {error && <p className="alert error">{error}</p>}

      {viewing && (
        <QuotationDetailModal
          patientId={patient.id}
          clinicId={clinicId}
          patient={patient}
          clinic={clinic}
          quotation={viewing}
          onClose={() => setViewing(null)}
          onChanged={(updated) => {
            setQuotations((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
            setViewing(updated);
          }}
          onEdit={() => {
            setEditing(viewing);
            setViewing(null);
          }}
        />
      )}
    </article>
  );
}
