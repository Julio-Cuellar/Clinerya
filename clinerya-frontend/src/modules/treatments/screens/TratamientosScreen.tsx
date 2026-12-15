import { useMemo, useState } from "react";
import { IconSearch } from "@tabler/icons-react";
import { QuotationsPanel } from "@modules/treatments/components/QuotationsPanel";
import { TreatmentCatalogPanel } from "@modules/treatments/components/TreatmentCatalogPanel";
import type { ClinicResponse } from "@modules/clinics/types";
import type { PatientResponse } from "@modules/patients/types";
import { getClinicProfileFor } from "@shared/utils/clinicProfile";
import "@modules/treatments/components/treatmentsViews.css";

type Tab = "catalogo" | "cotizaciones";

export function TratamientosScreen({
  clinicId,
  clinic,
  hasClinic,
  patients,
  canSeeQuotations
}: {
  clinicId?: string;
  clinic?: ClinicResponse;
  hasClinic: boolean;
  patients: PatientResponse[];
  /**
   * Los presupuestos son parte del expediente (el backend exige VIEW_MEDICAL_RECORDS). Quien no
   * atiende pacientes, como un administrador que solo gestiona, trabaja únicamente el catálogo.
   */
  canSeeQuotations: boolean;
}) {
  const profile = getClinicProfileFor(clinic);
  const [tab, setTab] = useState<Tab>("catalogo");
  const [selectedPatient, setSelectedPatient] = useState<PatientResponse | null>(null);
  const [search, setSearch] = useState("");

  const filteredPatients = useMemo(() => {
    const term = search.trim().toLowerCase();
    if (!term) return patients;
    return patients.filter((patient) =>
      [patient.firstName, patient.lastNamePaterno, patient.lastNameMaterno, patient.curp]
        .filter(Boolean)
        .join(" ")
        .toLowerCase()
        .includes(term)
    );
  }, [patients, search]);

  return (
    <section className="dashboard-grid treatments-page">
      {canSeeQuotations && (
        <div className="tab-switch treatments-page-tabs" role="group" aria-label="Catálogo y cotizaciones">
          <button className={tab === "catalogo" ? "active" : ""} aria-pressed={tab === "catalogo"} type="button" onClick={() => setTab("catalogo")}>
            Catálogo
          </button>
          <button className={tab === "cotizaciones" ? "active" : ""} aria-pressed={tab === "cotizaciones"} type="button" onClick={() => setTab("cotizaciones")}>
            Cotizaciones
          </button>
        </div>
      )}

      {tab === "catalogo" && <TreatmentCatalogPanel clinicId={clinicId} hasClinic={hasClinic} profile={profile} />}

      {tab === "cotizaciones" && canSeeQuotations &&
        (selectedPatient && clinicId ? (
          <QuotationsPanel
            clinicId={clinicId}
            clinic={clinic}
            patient={selectedPatient}
            onChangePatient={() => setSelectedPatient(null)}
          />
        ) : (
          <article className="panel full treatment-patient-picker">
            <div className="treatment-picker-heading">
              <div>
                <span className="treatment-eyebrow">Cotizaciones</span>
                <h2>Elige un paciente</h2>
                <p>Busca por nombre o CURP para ver sus propuestas de tratamiento.</p>
              </div>
              <span className="treatment-count-pill">{patients.length} pacientes</span>
            </div>

            {!hasClinic && (
              <div className="clinic-list">
                <div className="clinic-row">
                  <strong>Completa los datos de tu clínica</strong>
                  <span>Necesitas una clínica activa para ver cotizaciones</span>
                </div>
              </div>
            )}

            {hasClinic && patients.length > 0 && (
              <div className="treatment-catalog-toolbar treatment-patient-search">
                <label className="search-field">
                  <IconSearch size={16} aria-hidden="true" />
                  <input
                    type="search"
                    placeholder="Nombre o CURP"
                    aria-label="Buscar paciente por nombre o CURP"
                    value={search}
                    onChange={(event) => setSearch(event.target.value)}
                  />
                </label>
              </div>
            )}

            {hasClinic && patients.length === 0 && (
              <div className="clinic-list">
                <div className="clinic-row">
                  <strong>Sin pacientes registrados</strong>
                  <span>Registra pacientes en el módulo Pacientes para poder cotizar tratamientos</span>
                </div>
              </div>
            )}

            {hasClinic && patients.length > 0 && (
              <div className="treatment-patient-grid">
                {filteredPatients.map((patient) => (
                  <button className="treatment-patient-card" type="button" key={patient.id} onClick={() => setSelectedPatient(patient)}>
                    <span className="treatment-patient-avatar" aria-hidden="true">{patient.firstName.slice(0, 1)}{patient.lastNamePaterno.slice(0, 1)}</span>
                    <span className="treatment-patient-card-copy">
                      <strong>{patient.firstName} {patient.lastNamePaterno} {patient.lastNameMaterno}</strong>
                      <small>{patient.curp || "CURP sin registrar"}</small>
                      <small>{patient.phone || patient.email || "Sin contacto registrado"}</small>
                    </span>
                    <span className="treatment-patient-card-cta">Ver cotizaciones →</span>
                  </button>
                ))}
                {filteredPatients.length === 0 && (
                  <div className="treatment-filter-empty">
                    <strong>Sin resultados para “{search}”</strong>
                    <span>Prueba con otro nombre o CURP.</span>
                  </div>
                )}
              </div>
            )}
          </article>
        ))}
    </section>
  );
}
