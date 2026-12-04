// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { TemplatesPanel } from "./TemplatesPanel";
import type { HistoryTemplateResponse } from "@modules/records/types";

const { api, getFriendlyError } = vi.hoisted(() => ({
  api: { list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
  getFriendlyError: vi.fn(() => "Error de plantillas")
}));
vi.mock("@shared/api/api", () => ({ historyTemplatesApi: api, getFriendlyError }));
vi.mock("@modules/records/components/TemplateModal", () => ({
  TemplateModal: ({ template, onClose, onSaved }: { template?: HistoryTemplateResponse; onClose: () => void; onSaved: (value: HistoryTemplateResponse) => void }) => (
    <div role="dialog" aria-label={template ? "Editar plantilla" : "Nueva plantilla"}>
      <button onClick={() => onSaved(template ? { ...template, name: "Actualizada" } : item({ id: "new", name: "Nueva" }))}>Guardar</button>
      <button onClick={onClose}>Cerrar modal</button>
    </div>
  )
}));
const item = (overrides: Partial<HistoryTemplateResponse> = {}): HistoryTemplateResponse => ({
  id: "template-1", clinicId: "clinic-1", name: "Historia general", description: "Descripción", schemaJson: JSON.stringify({ kind: "historia_clinica", pages: [] }),
  active: true, createdAt: "2025-01-01", updatedAt: "2025-01-01", ...overrides
});
beforeEach(() => vi.clearAllMocks());
afterEach(cleanup);

describe("TemplatesPanel", () => {
  it("explains clinic requirement and disables creation when clinic is missing", async () => {
    render(<TemplatesPanel hasClinic={false} />);
    expect(screen.getByText("Completa los datos de tu clínica")).toBeTruthy();
    expect((screen.getByRole("button", { name: "Nueva plantilla" }) as HTMLButtonElement).disabled).toBe(true);
    expect(api.list).not.toHaveBeenCalled();
  });

  it("loads, searches, edits, creates and toggles active templates", async () => {
    const user = userEvent.setup();
    const first = item(); const second = item({ id: "template-2", name: "Consentimiento", active: false, schemaJson: "{}" });
    api.list.mockResolvedValue([first, second]); api.remove.mockResolvedValue(undefined);
    api.update.mockResolvedValue({ ...second, active: true });
    render(<TemplatesPanel clinicId="clinic-1" hasClinic />);
    await screen.findByText("Historia general");
    expect(screen.getByText("Cumple NOM-004")).toBeTruthy();
    await user.type(screen.getByPlaceholderText("Buscar plantilla"), "consent");
    expect(screen.queryByText("Historia general")).toBeNull();
    expect(screen.getByText("Consentimiento")).toBeTruthy();
    await user.clear(screen.getByPlaceholderText("Buscar plantilla"));

    await user.click(screen.getAllByRole("button", { name: "Editar" })[0]);
    expect(screen.getByRole("dialog", { name: "Editar plantilla" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findByText("Actualizada")).toBeTruthy();

    await user.click(screen.getByRole("button", { name: "Desactivar" }));
    await waitFor(() => expect(api.remove).toHaveBeenCalledWith("clinic-1", "template-1"));
    await user.click(screen.getAllByRole("button", { name: "Activar" })[1]);
    await waitFor(() => expect(api.update).toHaveBeenCalledWith("clinic-1", "template-2", {
      name: "Consentimiento", description: "Descripción", schemaJson: "{}", active: true
    }));
    await user.click(screen.getByRole("button", { name: "Nueva plantilla" }));
    await user.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findByText("Nueva")).toBeTruthy();
  });

  it("uses NOM recommendations, reflects profile preference, and surfaces API errors", async () => {
    const user = userEvent.setup();
    api.list.mockResolvedValue([]);
    api.create.mockRejectedValue(new Error("offline"));
    const profile = { specialty: "MEDICINA_GENERAL", label: "Medicina general", showsClinicalLocator: false, locatorFieldLabel: "", locatorColumnLabel: "", locatorItemPrefix: "", laborLabel: "Honorarios", laborShortLabel: "Honorarios", laborPriceLabel: "Precio", recommendedHistoryTemplate: "NOM_004", hasSuggestedCatalog: false } as const;
    render(<TemplatesPanel clinicId="clinic-1" hasClinic profile={profile} />);
    await screen.findByText("Sin plantillas registradas");
    expect(screen.getByRole("button", { name: "Usar plantilla NOM-004 recomendada" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Usar plantilla NOM-004 recomendada" }));
    await waitFor(() => expect(api.create).toHaveBeenCalledWith("clinic-1", expect.objectContaining({ name: expect.any(String) })));
    expect(await screen.findByText("Error de plantillas")).toBeTruthy();
    expect(getFriendlyError).toHaveBeenCalled();
  });
});
