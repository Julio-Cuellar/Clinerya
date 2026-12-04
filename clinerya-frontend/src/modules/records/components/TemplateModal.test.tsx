// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { exportPagesToPdf } from "@modules/records/lib/pdfExport";
import { TemplateModal } from "./TemplateModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    historyTemplatesApi: { ...actual.historyTemplatesApi, create: vi.fn(), update: vi.fn() }
  };
});
vi.mock("@modules/records/lib/pdfExport", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@modules/records/lib/pdfExport")>();
  return { ...actual, exportPagesToPdf: vi.fn() };
});
vi.mock("@modules/agenda/components/ComplianceOverrideModal", () => ({
  ComplianceOverrideModal: ({ missingSections, onCancel, onConfirm }: { missingSections: string[]; onCancel: () => void; onConfirm: () => void }) => (
    <div role="dialog" aria-label="Omitir cumplimiento">
      <span>{missingSections.join(", ")}</span>
      <button type="button" onClick={onCancel}>Volver al editor</button>
      <button type="button" onClick={onConfirm}>Guardar con excepción</button>
    </div>
  )
}));
vi.mock("@shared/ui/ExportPdfModal", () => ({
  ExportPdfModal: ({ totalPages, currentPage, onCancel, onConfirm }: { totalPages: number; currentPage: number; onCancel: () => void; onConfirm: (range: { type: string }) => void }) => (
    <div role="dialog" aria-label="Exportar PDF">
      <span>{totalPages}:{currentPage}</span>
      <button type="button" onClick={onCancel}>Cancelar exportación</button>
      <button type="button" onClick={() => onConfirm({ type: "all" })}>Exportar todas</button>
    </div>
  )
}));
vi.mock("@modules/records/components/canvas/TemplatePalette", () => ({ TemplatePalette: () => <div>Paleta</div> }));
vi.mock("@modules/records/components/canvas/TemplateCanvas", () => ({
  TemplateCanvas: ({ elements, selectedIds, onSelectionChange, onElementsChange }: {
    elements: Array<{ id: string; label: string; x: number; y: number; width: number; height: number }>;
    selectedIds: string[];
    onSelectionChange: (ids: string[]) => void;
    onElementsChange: (elements: never[]) => void;
  }) => (
    <div>
      <button type="button" onClick={() => onElementsChange([...elements, { id: "field-1", label: "Nombre", x: 10, y: 10, width: 100, height: 30 }] as never[])}>Agregar campo de prueba</button>
      {elements.map((element) => <button key={element.id} type="button" onClick={() => onSelectionChange([element.id])}>{element.label}</button>)}
      <span data-testid="selection">{selectedIds.join(",")}</span>
    </div>
  )
}));
vi.mock("@modules/records/components/canvas/TypographyToolbar", () => ({
  TypographyToolbar: ({ element, onChange }: { element: Record<string, unknown>; onChange: (element: Record<string, unknown>) => void }) => (
    <button type="button" onClick={() => onChange({ ...element, fontSize: 18 })}>Cambiar tipografía</button>
  )
}));
vi.mock("@modules/records/components/canvas/ClinicalMappingToolbar", () => ({
  ClinicalMappingToolbar: ({ element, onChange }: { element: Record<string, unknown>; onChange: (element: Record<string, unknown>) => void }) => (
    <button type="button" onClick={() => onChange({ ...element, clinicalField: "chiefComplaint" })}>Mapear campo clínico</button>
  )
}));

const savedTemplate = (overrides: Record<string, unknown> = {}) => ({
  id: "template-1", clinicId: "clinic-1", name: "Plantilla base", description: "Descripción inicial", active: true,
  schemaJson: JSON.stringify({ kind: "complementario", pages: [{ id: "page-1", canvasHeight: 400, elements: [{
    id: "field-1", label: "Nombre", type: "text", x: 10, y: 10, width: 100, height: 30
  }] }] }), ...overrides
});

const renderModal = (props: Partial<React.ComponentProps<typeof TemplateModal>> = {}) => {
  const onClose = vi.fn();
  const onSaved = vi.fn();
  const view = render(<TemplateModal clinicId="clinic-1" onClose={onClose} onSaved={onSaved} {...props} />);
  return { ...view, onClose, onSaved };
};

describe("TemplateModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.historyTemplatesApi.create).mockResolvedValue(savedTemplate() as never);
    vi.mocked(api.historyTemplatesApi.update).mockResolvedValue(savedTemplate() as never);
  });
  afterEach(cleanup);

  it("validates a new custom template and saves its page schema", async () => {
    const { onSaved } = renderModal();
    await userEvent.click(screen.getByRole("button", { name: /Historia clínica personalizada/ }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(screen.getByText("El nombre de la plantilla es obligatorio.")).toBeTruthy();

    await userEvent.type(screen.getByPlaceholderText("Nombre de la plantilla"), "Nutrición");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(screen.getByText("Agrega al menos un elemento al lienzo.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Agregar campo de prueba" }));
    await userEvent.type(screen.getByPlaceholderText("Descripción (opcional)"), "Seguimiento nutricional");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.historyTemplatesApi.create).toHaveBeenCalledWith("clinic-1", expect.objectContaining({
      name: "Nutrición", description: "Seguimiento nutricional",
      schemaJson: expect.stringContaining("complementario")
    })));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("adds, changes and removes pages, and applies keyboard actions to selected fields", async () => {
    renderModal({ template: savedTemplate() as never });
    expect(screen.getByRole("button", { name: "Nombre" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Nombre" }));
    await userEvent.click(screen.getByRole("button", { name: "Cambiar tipografía" }));
    await userEvent.click(screen.getByRole("button", { name: "Mapear campo clínico" }));

    fireEvent.keyDown(window, { key: "ArrowRight" });
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.getByTestId("selection").textContent).toBe("");
    fireEvent.keyDown(window, { key: "a", ctrlKey: true });
    expect(screen.getByTestId("selection").textContent).toContain("field-1");
    fireEvent.keyDown(window, { key: "d", ctrlKey: true });
    expect(screen.getAllByText("Nombre")).toHaveLength(2);
    fireEvent.keyDown(window, { key: "Delete" });
    expect(screen.getAllByRole("button", { name: "Nombre" })).toHaveLength(1);

    await userEvent.click(screen.getByRole("button", { name: "Página" }));
    expect(screen.getByRole("button", { name: "Página 2" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Eliminar página 2" }));
    expect(screen.queryByRole("button", { name: "Página 2" })).toBeNull();
  });

  it("requires a compliance override for incomplete NOM history and can cancel or confirm it", async () => {
    const incompleteNomTemplate = savedTemplate({
      name: "Historia personalizada",
      schemaJson: JSON.stringify({ kind: "historia_clinica", pages: [{ id: "page-1", canvasHeight: 1000, elements: [
        { id: "field-1", label: "Motivo", type: "text", sectionId: "datos_paciente", x: 10, y: 10, width: 100, height: 30 }
      ] }] })
    });
    const { onSaved } = renderModal({ template: incompleteNomTemplate as never });
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findByRole("dialog", { name: "Omitir cumplimiento" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Volver al editor" }));
    expect(screen.queryByRole("dialog", { name: "Omitir cumplimiento" })).toBeNull();

    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    await userEvent.click(await screen.findByRole("button", { name: "Guardar con excepción" }));
    await waitFor(() => expect(api.historyTemplatesApi.update).toHaveBeenCalledWith("clinic-1", "template-1", expect.objectContaining({
      name: "Historia personalizada", schemaJson: expect.stringContaining('"overridden":true')
    })));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("updates an existing template and exports the selected page range", async () => {
    renderModal({ template: savedTemplate() as never });
    fireEvent.change(screen.getByPlaceholderText("Nombre de la plantilla"), { target: { value: "Historia actualizada" } });
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    await waitFor(() => expect(api.historyTemplatesApi.update).toHaveBeenCalledWith("clinic-1", "template-1", expect.objectContaining({
      name: "Historia actualizada", active: true
    })));

    await userEvent.click(screen.getByRole("button", { name: "Exportar PDF" }));
    expect(await screen.findByRole("dialog", { name: "Exportar PDF" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Exportar todas" }));
    expect(exportPagesToPdf).toHaveBeenCalledWith(expect.objectContaining({
      title: "Historia actualizada", range: { type: "all" }
    }));
  });
});
