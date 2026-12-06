// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { BatchResponse, GeneralLedgerEntryResponse, MaterialReservationResponse, MaterialResponse } from "@modules/inventory/types";
import { InventarioScreen } from "./InventarioScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    materialsApi: { ...actual.materialsApi, list: vi.fn(), get: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
    inventoryBatchesApi: { ...actual.inventoryBatchesApi, list: vi.fn(), regularizeExpired: vi.fn() },
    inventoryLedgerApi: { ...actual.inventoryLedgerApi, list: vi.fn() },
    inventoryMovementsApi: { ...actual.inventoryMovementsApi, list: vi.fn(), register: vi.fn() },
    inventoryReservationsApi: { ...actual.inventoryReservationsApi, listActive: vi.fn() }
  };
});

const material: MaterialResponse = {
  id: "material-1", clinicId: "clinic-1", name: "Resina", category: "Restauradores", internalCode: "RES-1",
  brand: "Dental", description: "Resina universal", unitOfMeasure: "jeringa", presentationName: "Caja",
  quantityPerPresentation: 4, unitCost: 125, currentStock: 8, reservedQuantity: 2, availableQuantity: 6,
  minimumStock: 10, belowMinimumStock: true, saleEnabled: false, tracksBatches: true, active: true,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
};

const batch: BatchResponse = {
  id: "batch-1", materialId: material.id, lotNumber: "LOTE-1", expirationDate: "2026-12-20",
  initialQuantity: 8, remainingQuantity: 5, unitCostAtEntry: 125, depleted: false, expired: false,
  createdAt: "2026-01-01T00:00:00"
};

describe("InventarioScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.materialsApi.list).mockResolvedValue([material]);
    vi.mocked(api.inventoryMovementsApi.list).mockResolvedValue([]);
    vi.mocked(api.inventoryBatchesApi.list).mockResolvedValue([batch]);
    vi.mocked(api.inventoryLedgerApi.list).mockResolvedValue([]);
    vi.mocked(api.inventoryReservationsApi.listActive).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("shows the clinic prerequisite and disables material creation without a clinic", async () => {
    render(<InventarioScreen hasClinic={false} />);

    expect(await screen.findByText("Necesitas una clínica activa para administrar inventario.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Nuevo material" }).hasAttribute("disabled")).toBe(true);
    expect(api.materialsApi.list).not.toHaveBeenCalled();
  });

  it("filters materials, creates a material, and toggles its active state", async () => {
    const user = userEvent.setup();
    vi.mocked(api.materialsApi.create).mockResolvedValue({ ...material, id: "material-2", name: "Guantes" });
    render(<InventarioScreen clinicId="clinic-1" hasClinic />);

    expect(await screen.findByText("Resina")).toBeTruthy();
    await user.type(screen.getByPlaceholderText("Buscar material, categoría, marca o código"), "RES-1");
    expect(screen.getByText("Resina")).toBeTruthy();
    await user.clear(screen.getByPlaceholderText("Buscar material, categoría, marca o código"));
    await user.type(screen.getByPlaceholderText("Buscar material, categoría, marca o código"), "sin coincidencias");
    expect(screen.getByText('Sin resultados para "sin coincidencias"')).toBeTruthy();
    await user.clear(screen.getByPlaceholderText("Buscar material, categoría, marca o código"));

    await user.click(screen.getByRole("button", { name: "Nuevo material" }));
    const modal = screen.getByRole("heading", { name: "Nuevo material" }).closest(".modal-card") as HTMLElement;
    await user.type(within(modal).getByLabelText("Nombre"), "Guantes");
    await user.clear(within(modal).getByLabelText("Unidad base"));
    await user.type(within(modal).getByLabelText("Unidad base"), "caja");
    await user.clear(within(modal).getByLabelText("Costo unitario"));
    await user.type(within(modal).getByLabelText("Costo unitario"), "85.5");
    await user.click(within(modal).getByLabelText("Requiere control de lotes y caducidad"));
    await user.click(within(modal).getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.materialsApi.create).toHaveBeenCalledWith("clinic-1", expect.objectContaining({
      name: "Guantes", unitOfMeasure: "caja", unitCost: 85.5, tracksBatches: true
    })));
    expect(await screen.findByText("Material creado. Registra una compra para cargar stock.")).toBeTruthy();
    expect(screen.getByText("Guantes")).toBeTruthy();

    await user.click(screen.getAllByRole("button", { name: "Desactivar" })[0]);
    await waitFor(() => expect(api.materialsApi.remove).toHaveBeenCalledWith("clinic-1", material.id));
    expect(await screen.findByText("Material desactivado.")).toBeTruthy();
  });

  it("loads movements, batches, reservations, and alert summaries from their sections", async () => {
    const user = userEvent.setup();
    const ledger: GeneralLedgerEntryResponse = {
      id: "ledger-1", materialId: material.id, materialName: material.name, materialUnitOfMeasure: "jeringa",
      type: "PURCHASE_ENTRY", quantity: 8, unitCostAtMovement: 125, movementDate: "2026-01-05T10:00:00",
      notes: "Recepción", createdAt: "2026-01-05T10:00:00"
    };
    const reservation: MaterialReservationResponse = {
      id: "reservation-1", appointmentId: "appointment-1", patientName: "Ana Díaz", treatmentName: "Restauración",
      scheduledStart: "2026-12-10T10:00:00", materialId: material.id, materialName: material.name,
      unitOfMeasure: "jeringa", quantity: 2, currentStock: 8, totalReservedQuantity: 2, availableQuantity: 6,
      status: "RESERVED", createdAt: "2026-01-01T00:00:00"
    };
    vi.mocked(api.inventoryLedgerApi.list).mockResolvedValue([ledger]);
    vi.mocked(api.inventoryReservationsApi.listActive).mockResolvedValue([reservation]);
    render(<InventarioScreen clinicId="clinic-1" hasClinic />);
    await screen.findByText("Resina");

    await user.click(screen.getByRole("button", { name: "Movimientos" }));
    expect(await screen.findByText("Recepción")).toBeTruthy();
    expect(api.inventoryLedgerApi.list).toHaveBeenCalledWith("clinic-1");

    await user.click(screen.getByRole("button", { name: "Lotes y caducidades" }));
    expect(await screen.findByText("LOTE-1")).toBeTruthy();
    expect(screen.getByText("Resina", { selector: "td" })).toBeTruthy();

    await user.click(screen.getByRole("button", { name: "Reservas" }));
    expect(await screen.findByText("Ana Díaz")).toBeTruthy();
    expect(screen.getByText("Apartado")).toBeTruthy();

    await user.click(screen.getByRole("button", { name: "Alertas" }));
    expect(await screen.findByText("Alertas de inventario")).toBeTruthy();
    expect(screen.getByText("Stock mínimo")).toBeTruthy();
  });

  it("updates a material and converts presentation quantities into batch entries", async () => {
    const updated = { ...material, name: "Resina restauradora" };
    vi.mocked(api.materialsApi.update).mockResolvedValue(updated);
    vi.mocked(api.inventoryMovementsApi.register).mockResolvedValue({} as never);
    vi.mocked(api.materialsApi.get).mockResolvedValue(updated);
    render(<InventarioScreen clinicId="clinic-1" hasClinic />);

    await screen.findByText("Resina");
    await userEvent.click(screen.getAllByRole("button", { name: "Editar" })[0]);
    const modal = screen.getByRole("heading", { name: "Editar material" }).closest(".modal-card") as HTMLElement;
    await userEvent.clear(within(modal).getByLabelText("Nombre"));
    await userEvent.type(within(modal).getByLabelText("Nombre"), "Resina restauradora");
    await userEvent.click(within(modal).getByRole("button", { name: "Guardar" }));
    expect(await screen.findByText("Material actualizado.")).toBeTruthy();
    await waitFor(() => expect(api.materialsApi.update).toHaveBeenCalledWith("clinic-1", material.id, expect.objectContaining({ name: "Resina restauradora", active: true })));

    await userEvent.click(screen.getByRole("button", { name: "Kárdex" }));
    await userEvent.selectOptions(screen.getByLabelText("Capturar en"), "PRESENTATION");
    await userEvent.type(screen.getByLabelText("Cantidad (Caja)"), "2");
    await userEvent.type(screen.getByLabelText("Número de lote (opcional)"), "NUEVO-LOTE");
    await userEvent.type(screen.getByLabelText("Fecha de caducidad (opcional)"), "2027-05-01");
    await userEvent.type(screen.getByLabelText("Notas"), "Recepción proveedor");
    await userEvent.click(screen.getByRole("button", { name: "Registrar movimiento" }));

    await waitFor(() => expect(api.inventoryMovementsApi.register).toHaveBeenCalledWith("clinic-1", material.id, expect.objectContaining({
      type: "PURCHASE_ENTRY", quantity: undefined, presentationQuantity: 2, lotNumber: "NUEVO-LOTE", expirationDate: "2027-05-01", notes: "Recepción proveedor"
    })));
    expect(await screen.findByText("Movimiento registrado y stock actualizado.")).toBeTruthy();
  });

  it("reactivates an inactive material and displays API errors", async () => {
    const inactive = { ...material, active: false };
    vi.mocked(api.materialsApi.list).mockResolvedValue([inactive]);
    vi.mocked(api.materialsApi.update).mockRejectedValue(new Error("No se pudo reactivar"));
    render(<InventarioScreen clinicId="clinic-1" hasClinic />);

    await screen.findByText("Resina");
    await userEvent.click(screen.getByRole("button", { name: "Activar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.materialsApi.update).toHaveBeenCalledWith("clinic-1", material.id, expect.objectContaining({ active: true }));
  });
});
