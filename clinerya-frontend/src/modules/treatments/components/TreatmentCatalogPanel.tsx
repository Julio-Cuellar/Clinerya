import { useEffect, useMemo, useState } from "react";
import { assistantStatus, catalogWarning, priceLabel } from "../logic/catalogRules";
import { IconClock, IconInfoCircle, IconPencil, IconPlus, IconSearch, IconWand } from "@tabler/icons-react";
import { getFriendlyError, treatmentCatalogApi } from "@shared/api/api";
import type { TreatmentCatalogItemResponse } from "@modules/treatments/types";
import { TreatmentCatalogModal } from "@modules/treatments/components/TreatmentCatalogModal";
import { DEFAULT_CLINIC_PROFILE, type ClinicProfile } from "@shared/utils/clinicProfile";
import "./treatmentsViews.css";

const currencyFormatter = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN" });

export function TreatmentCatalogPanel({
  clinicId,
  hasClinic,
  profile = DEFAULT_CLINIC_PROFILE
}: {
  clinicId?: string;
  hasClinic: boolean;
  profile?: ClinicProfile;
}) {
  const [items, setItems] = useState<TreatmentCatalogItemResponse[]>([]);
  const [loading, setLoading] = useState(false);
  const [search, setSearch] = useState("");
  const [categoryFilter, setCategoryFilter] = useState("all");
  const [statusFilter, setStatusFilter] = useState<"all" | "active" | "inactive">("all");
  const [error, setError] = useState("");
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<TreatmentCatalogItemResponse | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [seeding, setSeeding] = useState(false);

  const handleSeed = async () => {
    if (!clinicId) return;
    setSeeding(true);
    setError("");
    try {
      const result = await treatmentCatalogApi.seed(clinicId);
      setItems(result.items);
    } catch (caught) {
      setError(getFriendlyError(caught));
    } finally {
      setSeeding(false);
    }
  };

  const load = () => {
    if (!clinicId) return;
    setLoading(true);
    treatmentCatalogApi
      .list(clinicId, true)
      .then(setItems)
      .catch((caught) => setError(getFriendlyError(caught)))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clinicId]);

  const filteredItems = useMemo(() => {
    const term = search.trim().toLowerCase();
    return items.filter((item) => {
      const matchesSearch = !term || item.name.toLowerCase().includes(term) || (item.category ?? "").toLowerCase().includes(term) || (item.description ?? "").toLowerCase().includes(term);
      const matchesCategory = categoryFilter === "all" || item.category === categoryFilter;
      const matchesStatus = statusFilter === "all" || (statusFilter === "active" ? item.active : !item.active);
      return matchesSearch && matchesCategory && matchesStatus;
    });
  }, [items, search, categoryFilter, statusFilter]);

  const categories = useMemo(() => [...new Set(items.map((item) => item.category).filter((category): category is string => Boolean(category)))].sort((a, b) => a.localeCompare(b, "es")), [items]);

  const handleToggleActive = async (item: TreatmentCatalogItemResponse) => {
    setBusyId(item.id);
    setError("");
    try {
      if (item.active) {
        await treatmentCatalogApi.remove(clinicId!, item.id);
        setItems((prev) => prev.map((current) => (current.id === item.id ? { ...current, active: false } : current)));
      } else {
        const updated = await treatmentCatalogApi.update(clinicId!, item.id, {
          name: item.name,
          category: item.category,
          description: item.description,
          defaultPrice: item.defaultPrice,
          estimatedDurationMinutes: item.estimatedDurationMinutes,
          materials: item.materials.map((material) => ({
            materialId: material.materialId,
            typicalQuantity: material.typicalQuantity
          })),
          active: true,
          pricingType: item.pricingType,
          availableInAssistant: item.availableInAssistant
        });
        setItems((prev) => prev.map((current) => (current.id === item.id ? updated : current)));
      }
    } catch (caught) {
      setError(getFriendlyError(caught));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <article className="panel full treatment-catalog-panel">
      <div className="treatment-catalog-heading">
        <div>
          <span className="treatment-eyebrow">Servicios de la clínica</span>
          <h2>Catálogo de tratamientos</h2>
          <p>Organiza servicios, precios y disponibilidad para cotizar con consistencia.</p>
        </div>
        <div className="treatment-catalog-heading-actions">
          <span className="treatment-count-pill">{items.length} {items.length === 1 ? "servicio" : "servicios"}</span>
          <button className="btn primary" type="button" disabled={!hasClinic} onClick={() => setCreating(true)}>
            <IconPlus size={16} aria-hidden="true" />
            Nuevo servicio
          </button>
        </div>
      </div>

      {hasClinic && items.length > 0 && (
        <div className="treatment-catalog-toolbar">
          <label className="search-field treatment-catalog-search">
            <IconSearch size={16} aria-hidden="true" />
            <input
              type="search"
              placeholder="Buscar servicio, categoría o descripción"
              aria-label="Buscar servicios"
              value={search}
              onChange={(event) => setSearch(event.target.value)}
            />
          </label>
          <label className="field treatment-filter">
            <span>Categoría</span>
            <select value={categoryFilter} onChange={(event) => setCategoryFilter(event.target.value)}>
              <option value="all">Todas</option>
              {categories.map((category) => <option key={category} value={category}>{category}</option>)}
            </select>
          </label>
          <label className="field treatment-filter">
            <span>Estado</span>
            <select value={statusFilter} onChange={(event) => setStatusFilter(event.target.value as typeof statusFilter)}>
              <option value="all">Todos</option>
              <option value="active">Activos</option>
              <option value="inactive">Inactivos</option>
            </select>
          </label>
        </div>
      )}

      {!hasClinic && (
        <div className="clinic-list">
          <div className="clinic-row">
            <strong>Completa los datos de tu clínica</strong>
            <span>Necesitas una clínica activa para crear el catálogo de tratamientos</span>
          </div>
        </div>
      )}
      {hasClinic && loading && (
        <div className="clinic-list">
          <div className="clinic-row">
            <strong>Cargando catálogo...</strong>
          </div>
        </div>
      )}
      {hasClinic && !loading && items.length === 0 && (
        <div className="catalog-empty-state">
          <strong>Empieza tu catálogo de servicios</strong>
          {profile.hasSuggestedCatalog ? (
            <>
              <p>
                Podemos crear el catálogo sugerido para {profile.label.toLowerCase()} y lo ajustas desde
                aquí, o lo armas tú desde cero.
              </p>
              <p className="catalog-empty-note">
                <IconInfoCircle size={16} aria-hidden="true" />
                Los precios son de referencia. Ajústalos a tu clínica antes de cotizar.
              </p>
              <div className="catalog-empty-actions">
                <button className="btn primary" type="button" disabled={seeding} onClick={handleSeed}>
                  <IconWand size={16} aria-hidden="true" />
                  {seeding ? "Creando..." : `Usar catálogo de ${profile.label.toLowerCase()}`}
                </button>
                <button className="btn" type="button" onClick={() => setCreating(true)}>
                  Empezar en blanco
                </button>
              </div>
            </>
          ) : (
            <p>
              Crea el primer servicio o tratamiento de tu catálogo. Si eliges una especialidad en la
              configuración de la clínica, podemos sugerirte un catálogo de arranque.
            </p>
          )}
        </div>
      )}

      {hasClinic && !loading && catalogWarning(items) && (
        <p className="alert warning catalog-warning" role="status">
          <strong>{catalogWarning(items)}</strong> Ábrelos con "Editar" para completarlos.
        </p>
      )}

      {hasClinic && !loading && items.length > 0 && (
        <div className="treatment-service-grid">
          {filteredItems.map((item) => {
            const assistant = assistantStatus(item);
            const assistantTone = assistant.tone === "ok" ? "success" : assistant.tone === "warn" ? "warning" : "neutral";
            return (
              <article className={`treatment-service-card ${item.active ? "is-active" : "is-inactive"}`} key={item.id}>
                <div className="treatment-service-card-top">
                  <div className="treatment-service-title">
                    <h3>{item.name}</h3>
                    <span className="treatment-service-category">{item.category || "Sin categoría"}</span>
                  </div>
                  <span className={`badge ${item.active ? "success" : "neutral"}`}>{item.active ? "Activo" : "Inactivo"}</span>
                </div>
                {item.description && <p className="treatment-service-description">{item.description}</p>}
                <div className="treatment-service-facts">
                  <div>
                    <small>Precio</small>
                    <strong>{priceLabel(item)}</strong>
                    <span>{item.pricingType === "VARIES_BY_PATIENT" ? "Variable" : "Precio fijo"}</span>
                  </div>
                  <div>
                    <small>Duración</small>
                    <strong>{item.estimatedDurationMinutes ? `${item.estimatedDurationMinutes} min` : "—"}</strong>
                    <span><IconClock size={14} aria-hidden="true" /> Tiempo estimado</span>
                  </div>
                </div>
                <div className="treatment-service-card-footer">
                  <span className={`badge ${assistantTone}`}>Asistente · {assistant.label}</span>
                  <div className="treatment-service-actions">
                    <button className="btn ghost" type="button" onClick={() => setEditing(item)}>
                      <IconPencil size={15} aria-hidden="true" /> Editar
                    </button>
                    <button className={item.active ? "btn destructive" : "btn secondary"} type="button" disabled={busyId === item.id} onClick={() => handleToggleActive(item)}>
                      {busyId === item.id ? "Guardando…" : item.active ? "Desactivar" : "Activar"}
                    </button>
                  </div>
                </div>
              </article>
            );
          })}
          {filteredItems.length === 0 && (
            <div className="treatment-filter-empty">
              <strong>No encontramos servicios</strong>
              <span>Ajusta la búsqueda o cambia los filtros.</span>
              <button className="btn ghost" type="button" onClick={() => { setSearch(""); setCategoryFilter("all"); setStatusFilter("all"); }}>Limpiar filtros</button>
            </div>
          )}
        </div>
      )}

      {error && <p className="alert error">{error}</p>}

      {creating && clinicId && (
        <TreatmentCatalogModal
          clinicId={clinicId}
          profile={profile}
          onClose={() => setCreating(false)}
          onSaved={(created) => {
            setItems((prev) => [...prev, created]);
            setCreating(false);
          }}
        />
      )}

      {editing && clinicId && (
        <TreatmentCatalogModal
          clinicId={clinicId}
          item={editing}
          profile={profile}
          onClose={() => setEditing(null)}
          onSaved={(updated) => {
            setItems((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
            setEditing(null);
          }}
        />
      )}
    </article>
  );
}
