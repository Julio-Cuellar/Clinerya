// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { QuotationResponse } from "@modules/treatments/quotationTypes";
import type { TreatmentCatalogItemResponse } from "@modules/treatments/types";
import type { PatientResponse } from "@modules/patients/types";
import { QuotationsPanel } from "./QuotationsPanel";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    quotationsApi: { ...actual.quotationsApi, listByPatient: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, list: vi.fn() }
  };
});
vi.mock("@modules/treatments/components/QuotationEditorScreen", () => ({
  QuotationEditorScreen: ({ quotation, catalogItems, onClose, onSaved }: {
    quotation?: QuotationResponse; catalogItems: TreatmentCatalogItemResponse[]; onClose: () => void; onSaved: () => void;
  }) => (
    <div role="dialog" aria-label="Editor de cotización">
      <span>{quotation ? `Editando ${quotation.id}` : "Cotización nueva"}</span>
      <span>Catálogo activo: {catalogItems.length}</span>
      <button type="button" onClick={onClose}>Cancelar editor</button>
      <button type="button" onClick={onSaved}>Guardar editor</button>
    </div>
  )
}));
vi.mock("@modules/treatments/components/QuotationDetailModal", () => ({
  QuotationDetailModal: ({ quotation, onClose, onChanged, onEdit }: {
    quotation: QuotationResponse; onClose: () => void; onChanged: (updated: QuotationResponse) => void; onEdit: () => void;
  }) => (
    <div role="dialog" aria-label="Detalle de cotización">
      <span>Detalle {quotation.id}</span>
      <button type="button" onClick={() => onChanged({ ...quotation, grandTotal: 1250 })}>Actualizar detalle</button>
      <button type="button" onClick={onEdit}>Editar desde detalle</button>
      <button type="button" onClick={onClose}>Cerrar detalle</button>
    </div>
  )
}));

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" } as PatientResponse;
const draft = {
  id: "q-draft", clinicId: "c1", patientId: "p1", createdByUserId: "u1", quotationDate: "2026-01-10", status: "DRAFT",
  grandTotal: 900, createdAt: "2026-01-10T00:00:00", updatedAt: "2026-01-10T00:00:00", items: []
} as QuotationResponse;
const accepted = { ...draft, id: "q-accepted", status: "ACCEPTED" as const, grandTotal: 1200 };
const activeCatalog = { id: "s1", clinicId: "c1", name: "Limpieza", defaultPrice: 500, active: true, materials: [], pricingType: "FIXED" as const, availableInAssistant: false, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00" } as TreatmentCatalogItemResponse;
const inactiveCatalog = { id: "s2", clinicId: "c1", name: "Archivado", defaultPrice: 400, active: false, materials: [], pricingType: "FIXED" as const, availableInAssistant: false, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00" } as TreatmentCatalogItemResponse;

describe("QuotationsPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([draft, accepted]);
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([activeCatalog, inactiveCatalog]);
  });
  afterEach(cleanup);

  it("loads quotations, creates an editor with only active services and reloads after save", async () => {
    render(<QuotationsPanel clinicId="c1" patient={patient} onChangePatient={vi.fn()} />);
    expect(await screen.findByText("Borrador")).toBeTruthy();
    expect(screen.getByText("Aceptada")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Nueva cotización" }));
    expect(screen.getByRole("dialog", { name: "Editor de cotización" })).toBeTruthy();
    expect(screen.getByText("Catálogo activo: 1")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar editor" }));
    await waitFor(() => expect(api.quotationsApi.listByPatient).toHaveBeenCalledTimes(2));
    expect(screen.getByText("Aceptada")).toBeTruthy();
  });

  it("opens, edits and updates a quotation detail and supports switching patients", async () => {
    const onChangePatient = vi.fn();
    render(<QuotationsPanel clinicId="c1" patient={patient} onChangePatient={onChangePatient} />);
    await screen.findByText("Aceptada");
    await userEvent.click(within(screen.getByText("$1,200.00").closest("article")!).getByRole("button", { name: "Ver detalle" }));
    expect(screen.getByRole("dialog", { name: "Detalle de cotización" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Actualizar detalle" }));
    expect(screen.getByText("$1,250.00")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Editar desde detalle" }));
    expect(screen.getByText("Editando q-accepted")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cancelar editor" }));
    await userEvent.click(screen.getByRole("button", { name: "Cambiar paciente" }));
    expect(onChangePatient).toHaveBeenCalledOnce();
  });

  it("supports editing drafts, shows empty and error states, and clears detail dialogs", async () => {
    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([]);
    const { rerender } = render(<QuotationsPanel clinicId="c1" patient={patient} onChangePatient={vi.fn()} />);
    expect(await screen.findByText("Sin cotizaciones registradas")).toBeTruthy();

    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([draft]);
    rerender(<QuotationsPanel clinicId="c2" patient={patient} onChangePatient={vi.fn()} />);
    await screen.findByText("Borrador");
    await userEvent.click(screen.getByRole("button", { name: "Editar borrador" }));
    expect(screen.getByText("Editando q-draft")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cancelar editor" }));
    await userEvent.click(screen.getByRole("button", { name: "Ver detalle" }));
    await userEvent.click(screen.getByRole("button", { name: "Cerrar detalle" }));
    expect(screen.queryByRole("dialog", { name: "Detalle de cotización" })).toBeNull();

    vi.mocked(api.quotationsApi.listByPatient).mockRejectedValue(new Error("API no disponible"));
    rerender(<QuotationsPanel clinicId="c3" patient={patient} onChangePatient={vi.fn()} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
