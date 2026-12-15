// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { TreatmentCatalogItemResponse } from "@modules/treatments/types";
import { TreatmentCatalogPanel } from "./TreatmentCatalogPanel";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, treatmentCatalogApi: { ...actual.treatmentCatalogApi, list: vi.fn(), seed: vi.fn(), remove: vi.fn(), update: vi.fn() } };
});
vi.mock("@modules/treatments/components/TreatmentCatalogModal", () => ({
  TreatmentCatalogModal: ({ item, onClose, onSaved }: { item?: TreatmentCatalogItemResponse; onClose: () => void; onSaved: (value: TreatmentCatalogItemResponse) => void }) => (
    <div role="dialog" aria-label="Servicio editor">
      <span>{item ? `Editando ${item.name}` : "Nuevo servicio editor"}</span>
      <button type="button" onClick={onClose}>Cerrar modal</button>
      <button type="button" onClick={() => onSaved({ ...service, id: "service-new", name: "Nuevo tratamiento" })}>Guardar servicio modal</button>
    </div>
  )
}));

const service = {
  id: "service-1", clinicId: "c1", name: "Profilaxis", category: "Preventiva", description: "Limpieza dental",
  defaultPrice: 800, estimatedDurationMinutes: 30, active: true, materials: [], pricingType: "FIXED" as const, availableInAssistant: false, createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
} as TreatmentCatalogItemResponse;
const inactiveService = { ...service, id: "service-2", name: "Resina", category: "Restaurativa", active: false };

describe("TreatmentCatalogPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([service, inactiveService]);
  });
  afterEach(cleanup);

  it("filters the catalog and handles deactivate and reactivate API actions", async () => {
    vi.mocked(api.treatmentCatalogApi.remove).mockResolvedValue(undefined as never);
    vi.mocked(api.treatmentCatalogApi.update).mockResolvedValue({ ...inactiveService, active: true });
    render(<TreatmentCatalogPanel clinicId="c1" hasClinic />);
    await screen.findByText("Profilaxis");
    await userEvent.type(screen.getByRole("searchbox", { name: "Buscar servicios" }), "restaurativa");
    expect(screen.getByRole("heading", { name: "Resina" })).toBeTruthy();
    expect(screen.queryByRole("heading", { name: "Profilaxis" })).toBeNull();

    await userEvent.clear(screen.getByRole("searchbox", { name: "Buscar servicios" }));
    await userEvent.click(screen.getAllByRole("button", { name: "Desactivar" })[0]);
    await waitFor(() => expect(api.treatmentCatalogApi.remove).toHaveBeenCalledWith("c1", service.id));
    await userEvent.click(within(screen.getByRole("heading", { name: "Resina" }).closest("article")!).getByRole("button", { name: "Activar" }));
    await waitFor(() => expect(api.treatmentCatalogApi.update).toHaveBeenCalledWith("c1", inactiveService.id, expect.objectContaining({ active: true, name: "Resina" })));
  });

  it("seeds a suggested catalog and opens the editor to add a service", async () => {
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([]);
    vi.mocked(api.treatmentCatalogApi.seed).mockResolvedValue({ items: [service], createdCount: 1, skippedCount: 0, seeded: true } as never);
    render(<TreatmentCatalogPanel clinicId="c1" hasClinic />);
    await screen.findByText("Empieza tu catálogo de servicios");
    await userEvent.click(screen.getByRole("button", { name: /Usar catálogo de/ }));
    expect(await screen.findByText("Profilaxis")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Nuevo servicio" }));
    expect(screen.getByRole("dialog", { name: "Servicio editor" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar servicio modal" }));
    expect(screen.getByText("Nuevo tratamiento")).toBeTruthy();
  });

  it("shows clinic and search empty states and reports catalog API errors", async () => {
    const { rerender } = render(<TreatmentCatalogPanel hasClinic={false} />);
    expect(screen.getByText("Necesitas una clínica activa para crear el catálogo de tratamientos")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Nuevo servicio" }).hasAttribute("disabled")).toBe(true);

    vi.mocked(api.treatmentCatalogApi.list).mockRejectedValue(new Error("Catalog unavailable"));
    rerender(<TreatmentCatalogPanel clinicId="c1" hasClinic />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
