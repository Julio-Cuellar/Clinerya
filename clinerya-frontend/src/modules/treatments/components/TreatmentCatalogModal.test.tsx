// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { MaterialResponse } from "@modules/inventory/types";
import type { TreatmentCatalogItemResponse } from "@modules/treatments/types";
import { TreatmentCatalogModal } from "./TreatmentCatalogModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    materialsApi: { ...actual.materialsApi, list: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, create: vi.fn(), update: vi.fn() }
  };
});

const material = { id: "m1", name: "Guantes" } as MaterialResponse;
const catalogItem = {
  id: "service-1", clinicId: "c1", name: "Limpieza", category: "Preventiva", description: "Profilaxis",
  defaultPrice: 800, estimatedDurationMinutes: 45, active: true,
  materials: [{ id: "line-1", materialId: "m1", materialName: "Guantes", typicalQuantity: 2 }]
} as TreatmentCatalogItemResponse;

describe("TreatmentCatalogModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.materialsApi.list).mockResolvedValue([material]);
  });
  afterEach(cleanup);

  it("creates a service with an optional material checklist", async () => {
    vi.mocked(api.treatmentCatalogApi.create).mockResolvedValue({ ...catalogItem, id: "new-service" });
    const onSaved = vi.fn();
    render(<TreatmentCatalogModal clinicId="c1" onClose={vi.fn()} onSaved={onSaved} />);

    await userEvent.click(screen.getByRole("button", { name: "Agregar material" }));
    await screen.findByRole("option", { name: "Guantes" });
    await userEvent.type(screen.getByLabelText("Nombre del servicio"), "Limpieza dental");
    await userEvent.type(screen.getByLabelText("Categoría"), "Preventiva");
    await userEvent.type(screen.getAllByRole("spinbutton")[0], "950");
    await userEvent.type(screen.getAllByRole("spinbutton")[1], "40");
    await userEvent.type(screen.getByLabelText("Descripción"), "Profilaxis y pulido");
    await userEvent.selectOptions(screen.getByRole("combobox"), "m1");
    await userEvent.type(screen.getByPlaceholderText("Opcional"), "1.5");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.treatmentCatalogApi.create).toHaveBeenCalledWith("c1", {
      name: "Limpieza dental", category: "Preventiva", description: "Profilaxis y pulido", defaultPrice: 950,
      estimatedDurationMinutes: 40, materials: [{ materialId: "m1", typicalQuantity: 1.5 }],
      pricingType: "FIXED", availableInAssistant: false
    }));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("edits an existing service and removes an unused checklist row", async () => {
    vi.mocked(api.treatmentCatalogApi.update).mockResolvedValue({ ...catalogItem, name: "Limpieza actualizada" });
    const onSaved = vi.fn();
    render(<TreatmentCatalogModal clinicId="c1" item={catalogItem} onClose={vi.fn()} onSaved={onSaved} />);
    await screen.findByRole("option", { name: "Guantes" });
    await userEvent.click(screen.getByRole("button", { name: "Agregar material" }));
    const materialRows = screen.getAllByRole("row").slice(1);
    await userEvent.click(within(materialRows[1]).getByRole("button", { name: "Quitar material" }));
    await userEvent.clear(screen.getByLabelText("Nombre del servicio"));
    await userEvent.type(screen.getByLabelText("Nombre del servicio"), "Limpieza actualizada");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.treatmentCatalogApi.update).toHaveBeenCalledWith("c1", "service-1", expect.objectContaining({
      name: "Limpieza actualizada", defaultPrice: 800, active: true,
      materials: [{ materialId: "m1", typicalQuantity: 2 }]
    })));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("shows material loading and save errors and lets the user close the editor", async () => {
    vi.mocked(api.materialsApi.list).mockRejectedValue(new Error("No se pudo cargar el catálogo"));
    vi.mocked(api.treatmentCatalogApi.create).mockRejectedValue(new Error("No se pudo guardar"));
    const onClose = vi.fn();
    render(<TreatmentCatalogModal clinicId="c1" onClose={onClose} onSaved={vi.fn()} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Nombre del servicio"), "Consulta");
    await userEvent.type(screen.getAllByRole("spinbutton")[0], "500");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findAllByText("Ocurrió un error inesperado.")).toHaveLength(1);
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    expect(onClose).toHaveBeenCalledOnce();
  });
});
