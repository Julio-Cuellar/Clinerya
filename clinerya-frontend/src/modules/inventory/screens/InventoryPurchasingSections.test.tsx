// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { MaterialResponse, PurchaseOrderResponse, SupplierResponse } from "@modules/inventory/types";
import { InventoryPurchasesSection, InventorySuppliersSection } from "./InventoryPurchasingSections";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    purchaseOrdersApi: {
      ...actual.purchaseOrdersApi,
      list: vi.fn(), create: vi.fn(), markOrdered: vi.fn(), cancel: vi.fn(), listReceipts: vi.fn(), receive: vi.fn()
    },
    inventorySuppliersApi: {
      ...actual.inventorySuppliersApi,
      list: vi.fn(), create: vi.fn(), update: vi.fn(), listMaterials: vi.fn(), addMaterial: vi.fn(), removeMaterial: vi.fn()
    },
    accountingApi: { ...actual.accountingApi, listBankAccounts: vi.fn() }
  };
});

const material: MaterialResponse = {
  id: "material-1", clinicId: "clinic-1", name: "Resina", unitOfMeasure: "jeringa", unitCost: 125,
  currentStock: 8, belowMinimumStock: false, saleEnabled: false, tracksBatches: true, active: true,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
};
const supplier: SupplierResponse = {
  id: "supplier-1", clinicId: "clinic-1", name: "Dental Pro", contactName: "Luis Pérez", phone: "555-0101",
  email: "ventas@example.test", taxId: "DPR010101AAA", active: true, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
};
const order: PurchaseOrderResponse = {
  id: "order-1", clinicId: "clinic-1", supplierId: supplier.id, supplierName: supplier.name, folio: "OC-001",
  status: "ORDERED", orderDate: "2026-01-01", expectedDate: "2026-01-10", total: 500,
  lines: [{ id: "line-1", materialId: material.id, materialName: material.name, unitOfMeasure: material.unitOfMeasure,
    orderedQuantity: 4, receivedQuantity: 0, remainingQuantity: 4, unitCost: 125, subtotal: 500 }],
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
};

describe("InventoryPurchasesSection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.purchaseOrdersApi.list).mockResolvedValue([]);
    vi.mocked(api.inventorySuppliersApi.list).mockResolvedValue([supplier]);
    vi.mocked(api.inventorySuppliersApi.listMaterials).mockResolvedValue([]);
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([] as never);
  });
  afterEach(cleanup);

  it("creates an order using the supplier's preferred catalog price", async () => {
    const user = userEvent.setup();
    vi.mocked(api.inventorySuppliersApi.listMaterials).mockResolvedValue([{
      id: "supplier-material-1", clinicId: "clinic-1", supplierId: supplier.id, materialId: material.id,
      materialName: material.name, unitOfMeasure: material.unitOfMeasure, supplierUnitCost: 110,
      receiptCount: 2, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
    }]);
    vi.mocked(api.purchaseOrdersApi.create).mockResolvedValue(order);
    render(<InventoryPurchasesSection clinicId="clinic-1" hasClinic materials={[material]} onInventoryChanged={vi.fn()} />);

    await user.click(await screen.findByRole("button", { name: "Nueva orden" }));
    await screen.findByText("1 materiales asociados a este proveedor");
    await user.selectOptions(screen.getByLabelText("Material"), material.id);
    expect((screen.getByLabelText("Costo unitario") as HTMLInputElement).value).toBe("110");
    await user.type(screen.getByLabelText("Cantidad"), "3");
    await user.type(screen.getByLabelText("Notas"), "Reposición semanal");
    expect(screen.getByText("$330.00")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Crear orden" }));

    await waitFor(() => expect(api.purchaseOrdersApi.create).toHaveBeenCalledWith("clinic-1", expect.objectContaining({
      supplierId: supplier.id, notes: "Reposición semanal", lines: [{ materialId: material.id, quantity: 3, unitCost: 110 }]
    })));
    expect(await screen.findByText("Orden de compra creada como borrador.")).toBeTruthy();
  });

  it("reviews and receives an order, requiring batch details for tracked materials", async () => {
    const user = userEvent.setup();
    const onInventoryChanged = vi.fn();
    vi.mocked(api.purchaseOrdersApi.list).mockResolvedValue([order]);
    vi.mocked(api.purchaseOrdersApi.listReceipts).mockResolvedValue([]);
    vi.mocked(api.purchaseOrdersApi.receive).mockResolvedValue({} as never);
    render(<InventoryPurchasesSection clinicId="clinic-1" hasClinic materials={[material]} onInventoryChanged={onInventoryChanged} />);

    await user.click(await screen.findByText("OC-001"));
    expect(await screen.findByText("Aún no se han registrado recepciones.")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Recibir materiales" }));
    await user.type(screen.getByLabelText("Cantidad recibida"), "2");
    await user.clear(screen.getByLabelText("Costo unitario real"));
    await user.type(screen.getByLabelText("Costo unitario real"), "130");
    await user.type(screen.getByLabelText("Lote"), "L-2026");
    await user.type(screen.getByLabelText("Caducidad"), "2026-12-31");
    await user.type(screen.getByLabelText("Notas de recepción"), "Llegó completa");
    await user.click(screen.getByRole("button", { name: "Registrar recepción" }));

    await waitFor(() => expect(api.purchaseOrdersApi.receive).toHaveBeenCalledWith("clinic-1", order.id, expect.objectContaining({
      notes: "Llegó completa", lines: [{ purchaseOrderLineId: "line-1", quantity: 2, unitCost: 130, lotNumber: "L-2026", expirationDate: "2026-12-31" }]
    })));
    expect(onInventoryChanged).toHaveBeenCalledOnce();
    expect(await screen.findByText("Recepción registrada. El stock y los lotes ya fueron actualizados.")).toBeTruthy();
  });

  it("confirms before sending or cancelling a draft order", async () => {
    const draft = { ...order, status: "DRAFT" as const };
    vi.mocked(api.purchaseOrdersApi.list).mockResolvedValue([draft]);
    vi.mocked(api.purchaseOrdersApi.markOrdered).mockResolvedValue({ ...draft, status: "ORDERED" } as never);
    vi.mocked(api.purchaseOrdersApi.cancel).mockResolvedValue({ ...draft, status: "CANCELLED" } as never);
    const confirm = vi.fn().mockReturnValueOnce(false).mockReturnValue(true);
    vi.stubGlobal("confirm", confirm);
    render(<InventoryPurchasesSection clinicId="clinic-1" hasClinic materials={[material]} onInventoryChanged={vi.fn()} />);

    await screen.findByText("OC-001");
    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    expect(api.purchaseOrdersApi.markOrdered).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    expect(await screen.findByText("La orden quedó lista para recepción.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cancelar orden" }));
    expect(await screen.findByText("Orden cancelada.")).toBeTruthy();

    expect(api.purchaseOrdersApi.markOrdered).toHaveBeenCalledWith("clinic-1", order.id);
    expect(api.purchaseOrdersApi.cancel).toHaveBeenCalledWith("clinic-1", order.id);
    expect(confirm).toHaveBeenCalledTimes(3);
  });
});

describe("InventorySuppliersSection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.inventorySuppliersApi.list).mockResolvedValue([supplier]);
    vi.mocked(api.inventorySuppliersApi.listMaterials).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("creates suppliers and associates a material with a supplier-specific price", async () => {
    const user = userEvent.setup();
    vi.mocked(api.inventorySuppliersApi.create).mockResolvedValue(supplier);
    vi.mocked(api.inventorySuppliersApi.addMaterial).mockResolvedValue({} as never);
    render(<InventorySuppliersSection clinicId="clinic-1" hasClinic materials={[material]} />);

    await user.click(await screen.findByRole("button", { name: "Nuevo proveedor" }));
    await user.type(screen.getByLabelText("Nombre comercial"), "Dental Pro");
    await user.type(screen.getByLabelText("Correo"), "ventas@example.test");
    await user.click(screen.getByRole("button", { name: "Guardar proveedor" }));
    await waitFor(() => expect(api.inventorySuppliersApi.create).toHaveBeenCalledWith("clinic-1", expect.objectContaining({
      name: "Dental Pro", email: "ventas@example.test", active: true
    })));

    await user.click(await screen.findByRole("button", { name: "Materiales" }));
    await user.selectOptions(screen.getByLabelText("Material"), material.id);
    expect((screen.getByLabelText("Costo conocido") as HTMLInputElement).value).toBe("125");
    await user.clear(screen.getByLabelText("Costo conocido"));
    await user.type(screen.getByLabelText("Costo conocido"), "110");
    await user.click(screen.getByRole("button", { name: "Agregar" }));
    await waitFor(() => expect(api.inventorySuppliersApi.addMaterial).toHaveBeenCalledWith("clinic-1", supplier.id, {
      materialId: material.id, supplierUnitCost: 110
    }));
  });

  it("edits a supplier and toggles its active state", async () => {
    vi.mocked(api.inventorySuppliersApi.update).mockResolvedValue({ ...supplier, name: "Dental Pro actualizado" });
    render(<InventorySuppliersSection clinicId="clinic-1" hasClinic materials={[material]} />);

    await screen.findByText("Dental Pro");
    await userEvent.click(screen.getByRole("button", { name: "Editar" }));
    await userEvent.clear(screen.getByLabelText("Nombre comercial"));
    await userEvent.type(screen.getByLabelText("Nombre comercial"), "Dental Pro actualizado");
    await userEvent.click(screen.getByRole("button", { name: "Guardar proveedor" }));
    await waitFor(() => expect(api.inventorySuppliersApi.update).toHaveBeenCalledWith("clinic-1", supplier.id, expect.objectContaining({ name: "Dental Pro actualizado", active: true })));

    await userEvent.click(screen.getByRole("button", { name: "Desactivar proveedor" }));
    await waitFor(() => expect(api.inventorySuppliersApi.update).toHaveBeenLastCalledWith("clinic-1", supplier.id, expect.objectContaining({ active: false })));
  });
});
