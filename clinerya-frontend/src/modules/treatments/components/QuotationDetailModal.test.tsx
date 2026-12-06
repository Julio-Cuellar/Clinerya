// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { QuotationDetailModal } from "./QuotationDetailModal";
import type { QuotationResponse, VisitResponse } from "@modules/treatments/quotationTypes";
import type { PatientResponse } from "@modules/patients/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual,
    quotationsApi: { ...actual.quotationsApi, transitionStatus: vi.fn(), updateItemProgress: vi.fn() },
    visitsApi: { ...actual.visitsApi, listByQuotation: vi.fn() }
  };
});
vi.mock("@modules/treatments/lib/quotationPdfExport", () => ({ clinicToHeaderInfo: vi.fn(), exportQuotationToPdf: vi.fn() }));
vi.mock("@modules/treatments/components/RegisterVisitModal", () => ({
  RegisterVisitModal: ({ onClose, onSaved }: { onClose: () => void; onSaved: () => void }) => (
    <div><button onClick={onClose}>Cerrar registro</button><button onClick={onSaved}>Guardar sesión</button></div>
  )
}));
vi.mock("@modules/treatments/components/VisitDetailsModal", () => ({
  VisitDetailsModal: ({ visit, onClose }: { visit: VisitResponse; onClose: () => void }) => (
    <div role="dialog"><span>Detalle: {visit.notes}</span><button onClick={onClose}>Cerrar detalle</button></div>
  )
}));

const quotation = {
  id: "q1", clinicId: "c1", patientId: "p1", createdByUserId: "u1", quotationDate: "2026-12-01", status: "DRAFT",
  notes: "Plan dental", validUntil: "2027-01-01", grandTotal: 1250, createdAt: "2026-12-01", updatedAt: "2026-12-01",
  items: [{ id: "item-1", description: "Limpieza", toothNumber: 12, laborCharge: 1000, materials: [{ id: "mat-1", materialName: "Pasta", estimatedQuantity: 2, unitCostAtQuote: 125, estimatedCost: 250 }], materialsTotal: 250, discountPercentage: 0, progressStatus: "PENDING", subtotal: 1250 }]
} as QuotationResponse;
const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz" } as PatientResponse;
const visit = { id: "v1", clinicId: "c1", patientId: "p1", quotationId: "q1", visitDate: "2026-12-02", notes: "Primera sesión", items: [], createdAt: "2026-12-02", updatedAt: "2026-12-02" } as VisitResponse;

function renderModal(status: QuotationResponse["status"] = "DRAFT") {
  const onClose = vi.fn();
  const onChanged = vi.fn();
  const onEdit = vi.fn();
  render(<QuotationDetailModal patientId="p1" clinicId="c1" patient={patient} quotation={{ ...quotation, status }} onClose={onClose} onChanged={onChanged} onEdit={onEdit} />);
  return { onClose, onChanged, onEdit };
}

describe("QuotationDetailModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.visitsApi.listByQuotation).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("shows quotation details and transitions a draft to sent", async () => {
    const updated = { ...quotation, status: "SENT" } as QuotationResponse;
    vi.mocked(api.quotationsApi.transitionStatus).mockResolvedValue(updated);
    const { onClose, onChanged, onEdit } = renderModal();
    expect(screen.getByText("Plan dental")).toBeTruthy();
    expect(screen.getByText("Pasta · 2 × $125.00")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Editar" }));
    expect(onEdit).toHaveBeenCalledOnce();
    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    await waitFor(() => expect(api.quotationsApi.transitionStatus).toHaveBeenCalledWith("p1", "q1", "c1", "SENT"));
    expect(onChanged).toHaveBeenCalledWith(updated);
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("updates item progress and reports a failed transition", async () => {
    vi.mocked(api.quotationsApi.updateItemProgress).mockRejectedValue(new Error("fallo"));
    const { onChanged } = renderModal("SENT");
    await userEvent.selectOptions(screen.getByRole("combobox"), "IN_PROGRESS");
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.quotationsApi.updateItemProgress).toHaveBeenCalledWith("p1", "q1", "item-1", "c1", "IN_PROGRESS");
    expect(onChanged).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Marcar aceptada" }));
    await waitFor(() => expect(api.quotationsApi.transitionStatus).toHaveBeenCalledWith("p1", "q1", "c1", "ACCEPTED"));
  });

  it("loads accepted quotation visits, opens details and refreshes after recording a session", async () => {
    vi.mocked(api.visitsApi.listByQuotation).mockResolvedValueOnce([visit]).mockResolvedValueOnce([]);
    renderModal("ACCEPTED");
    expect(await screen.findByText("Primera sesión")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Ver detalle" }));
    expect(screen.getByText("Detalle: Primera sesión")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar detalle" }));
    await userEvent.click(screen.getByRole("button", { name: "Registrar Sesión" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar sesión" }));
    await waitFor(() => expect(api.visitsApi.listByQuotation).toHaveBeenCalledTimes(2));
    expect(screen.getByText("No se han registrado sesiones de tratamiento para esta cotización aún.")).toBeTruthy();
  });
});
