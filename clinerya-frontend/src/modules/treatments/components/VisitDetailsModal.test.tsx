// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { QuotationResponse, VisitResponse } from "@modules/treatments/quotationTypes";
import { VisitDetailsModal } from "./VisitDetailsModal";

const quotation = {
  id: "q1", clinicId: "c1", patientId: "p1", createdByUserId: "u1", quotationDate: "2026-01-01", status: "ACCEPTED",
  grandTotal: 1000, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00",
  items: [{ id: "qi1", description: "Resina", toothNumber: 12, laborCharge: 500, materialsTotal: 100, progressStatus: "COMPLETED", subtotal: 600,
    materials: [{ id: "qm1", materialId: "m1", materialName: "Resina compuesta", estimatedQuantity: 2, unitCostAtQuote: 50, estimatedCost: 100 }] }]
} as QuotationResponse;

describe("VisitDetailsModal", () => {
  afterEach(cleanup);

  it("compares expected and consumed quantities and closes from the footer", () => {
    const onClose = vi.fn();
    const visit = {
      id: "v1", clinicId: "c1", patientId: "p1", quotationId: "q1", visitDate: "2026-01-15", notes: "Anestesia local", items: [
        { id: "vi1", quotationItemId: "qi1", materialsUsed: [
          { id: "mu1", materialId: "m1", materialName: "Resina compuesta", actualQuantity: 3 },
          { id: "mu2", materialId: "other", materialName: "Material extra", actualQuantity: 1 },
          { id: "mu3", materialId: "m1", materialName: "Resina remanente", actualQuantity: 1 },
          { id: "mu4", materialId: "m1", materialName: "Resina exacta", actualQuantity: 2 }
        ] },
        { id: "vi2", quotationItemId: "missing-item", materialsUsed: [] }
      ], createdAt: "2026-01-15T00:00:00", updatedAt: "2026-01-15T00:00:00"
    } as VisitResponse;
    render(<VisitDetailsModal quotation={quotation} visit={visit} onClose={onClose} />);

    expect(screen.getByText("Anestesia local")).toBeTruthy();
    expect(screen.getByText("Resina (Pieza 12)")).toBeTruthy();
    expect(screen.getAllByText("+1.00")).toHaveLength(2);
    expect(screen.getByText("-1.00")).toBeTruthy();
    expect(screen.getByText("0.00 (Ok)")).toBeTruthy();
    expect(screen.getByText("0.00")).toBeTruthy();
    expect(screen.getByText("No se registraron materiales para este tratamiento en esta sesión.")).toBeTruthy();
    fireEvent.click(screen.getAllByRole("button", { name: "Cerrar" })[1]);
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("shows the empty notes fallback and closes when the overlay is clicked", () => {
    const onClose = vi.fn();
    const visit = {
      id: "v2", clinicId: "c1", patientId: "p1", quotationId: "q1", visitDate: "2026-01-15", notes: "", items: [],
      createdAt: "2026-01-15T00:00:00", updatedAt: "2026-01-15T00:00:00"
    } as VisitResponse;
    const { container } = render(<VisitDetailsModal quotation={quotation} visit={visit} onClose={onClose} />);
    expect(screen.getByText("Sin observaciones adicionales.")).toBeTruthy();
    expect(screen.queryByText("Tratamiento realizado")).toBeNull();
    fireEvent.click(container.querySelector(".modal-overlay")!);
    expect(onClose).toHaveBeenCalledOnce();
  });
});
