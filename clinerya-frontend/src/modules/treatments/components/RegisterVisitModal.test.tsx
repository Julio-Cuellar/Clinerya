// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { RegisterVisitModal } from "./RegisterVisitModal";
import type { QuotationResponse } from "@modules/treatments/quotationTypes";
import type { MaterialResponse } from "@modules/inventory/types";

const { visitsCreate, materialsList, getFriendlyError } = vi.hoisted(() => ({ visitsCreate: vi.fn(), materialsList: vi.fn(), getFriendlyError: vi.fn(() => "No se pudo registrar") }));
vi.mock("@shared/api/api", () => ({ visitsApi: { create: visitsCreate }, materialsApi: { list: materialsList }, getFriendlyError }));
const mat = (id: string, name: string): MaterialResponse => ({ id, clinicId: "clinic-1", name, unitOfMeasure: "pieza", unitCost: 10, currentStock: 10, belowMinimumStock: false, saleEnabled: false, tracksBatches: false, active: true, createdAt: "2025-01-01", updatedAt: "2025-01-01" });
const quotation = (materials: QuotationResponse["items"][number]["materials"] = [{ id: "line-1", materialId: "mat-1", materialName: "Guantes", estimatedQuantity: 2, unitCostAtQuote: 10, estimatedCost: 20 }]): QuotationResponse => ({
  id: "quote-1", clinicId: "clinic-1", patientId: "patient-1", createdByUserId: "doctor-1", quotationDate: "2025-01-01", status: "ACCEPTED", items: [
    { id: "item-1", description: "Limpieza dental", toothNumber: 11, laborCharge: 500, materials, materialsTotal: 20, progressStatus: "PENDING", subtotal: 520 }
  ], grandTotal: 520, createdAt: "2025-01-01", updatedAt: "2025-01-01"
});
const renderModal = (quote = quotation(), onSaved = vi.fn(), onClose = vi.fn()) => {
  render(<RegisterVisitModal patientId="patient-1" clinicId="clinic-1" quotation={quote} onSaved={onSaved} onClose={onClose} />);
  return { onSaved, onClose };
};
beforeEach(() => { vi.clearAllMocks(); materialsList.mockResolvedValue([mat("mat-1", "Guantes"), mat("mat-2", "Gasas")]); });
afterEach(cleanup);

describe("RegisterVisitModal", () => {
  it("requires an attended treatment and validates positive numeric material quantities", async () => {
    const user = userEvent.setup(); renderModal();
    await user.click(screen.getByRole("button", { name: "Guardar sesión" }));
    expect(screen.getByText("Debes marcar al menos un tratamiento como atendido en esta visita.")).toBeTruthy();
    await user.click(screen.getByLabelText(/Limpieza dental/));
    fireEvent.change(screen.getByDisplayValue("2"), { target: { value: "0" } });
    await user.click(screen.getByRole("button", { name: "Guardar sesión" }));
    expect(screen.getByText(/La cantidad de 'Guantes'.*número mayor a cero/)).toBeTruthy();
    expect(visitsCreate).not.toHaveBeenCalled();
  });

  it("adds inventory and custom materials, edits quantities and saves attended items only", async () => {
    const user = userEvent.setup(); const { onSaved } = renderModal();
    await user.click(screen.getByLabelText(/Limpieza dental/));
    await screen.findByRole("option", { name: /Gasas/ });
    const inventorySelect = screen.getByRole("combobox");
    await user.selectOptions(inventorySelect, "mat-2");
    expect(screen.getByText("Gasas")).toBeTruthy();
    expect((inventorySelect as HTMLSelectElement).querySelector('option[value="mat-2"]')).toBeNull();
    await user.click(screen.getByRole("button", { name: /Personalizado/ }));
    const custom = screen.getByPlaceholderText("Nombre de material personalizado");
    await user.clear(custom); await user.type(custom, "Lidocaína");
    fireEvent.change(screen.getByDisplayValue("2"), { target: { value: "2.5" } });
    fireEvent.change(screen.getByLabelText("Fecha de la sesión"), { target: { value: "2026-12-03" } });
    await user.type(screen.getByPlaceholderText(/Describa la evolución/), "  Evolución favorable  ");
    await user.click(screen.getByRole("button", { name: "Guardar sesión" }));
    await waitFor(() => expect(visitsCreate).toHaveBeenCalledWith("patient-1", "quote-1", {
      clinicId: "clinic-1", visitDate: "2026-12-03", notes: "Evolución favorable", items: [{
        quotationItemId: "item-1", materialsUsed: [
          { materialId: "mat-1", materialName: "Guantes", actualQuantity: 2.5 },
          { materialId: "mat-2", materialName: "Gasas", actualQuantity: 1 },
          { materialName: "Lidocaína", actualQuantity: 1 }
        ]
      }]
    }));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("allows a treatment without budgeted materials and displays the locator for dental profiles", async () => {
    const user = userEvent.setup(); const quote = quotation([]);
    render(<RegisterVisitModal patientId="patient-1" clinicId="clinic-1" quotation={quote} onSaved={vi.fn()} onClose={vi.fn()} />);
    await user.click(screen.getByLabelText(/Limpieza dental/));
    expect(screen.getByText("No hay materiales registrados para este tratamiento.")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: /Personalizado/ }));
    expect(screen.getByPlaceholderText("Nombre de material personalizado")).toBeTruthy();
  });

  it("shows friendly API errors and closes from controls or backdrop", async () => {
    const user = userEvent.setup(); visitsCreate.mockRejectedValue(new Error("offline"));
    const { onClose } = renderModal();
    await user.click(screen.getByLabelText(/Limpieza dental/));
    await user.click(screen.getByRole("button", { name: "Guardar sesión" }));
    expect(await screen.findByText("No se pudo registrar")).toBeTruthy(); expect(getFriendlyError).toHaveBeenCalled();
    await user.click(screen.getByRole("button", { name: "Cerrar" }));
    fireEvent.click(document.querySelector(".modal-overlay")!);
    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
