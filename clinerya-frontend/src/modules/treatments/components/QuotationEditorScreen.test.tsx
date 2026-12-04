// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { QuotationEditorScreen } from "./QuotationEditorScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    attachmentsApi: { ...actual.attachmentsApi, list: vi.fn() },
    clinicsApi: { ...actual.clinicsApi, get: vi.fn() },
    historyTemplatesApi: { ...actual.historyTemplatesApi, list: vi.fn() },
    materialsApi: { ...actual.materialsApi, list: vi.fn() },
    medicalHistoryApi: { ...actual.medicalHistoryApi, listByPatient: vi.fn() },
    quotationsApi: { ...actual.quotationsApi, create: vi.fn(), updateHeader: vi.fn(), replaceItems: vi.fn() }
  };
});
vi.mock("@shared/ui/FileFieldEditor", () => ({ FileFieldEditor: () => <div>Files</div> }));
vi.mock("@modules/clinics/components/ClinicHeaderPreview", () => ({ ClinicHeaderPreview: () => <div>Clinic header</div> }));

const patient = { id: "p1", clinicId: "c1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" } as never;
const material = { id: "m1", clinicId: "c1", name: "Resina", unitOfMeasure: "g", unitCost: 50, currentStock: 20, belowMinimumStock: false, saleEnabled: false, tracksBatches: false, active: true, createdAt: "2026-01-01", updatedAt: "2026-01-01" };
const catalog = { id: "service-1", clinicId: "c1", name: "Restauración", defaultPrice: 250, materials: [{ id: "catalog-material-1", materialId: "m1", materialName: "Resina", typicalQuantity: 2 }], active: true, createdAt: "2026-01-01", updatedAt: "2026-01-01" };
const response = { id: "quote-1", clinicId: "c1", patientId: "p1", createdByUserId: "u1", quotationDate: "2026-12-03", status: "DRAFT", items: [], grandTotal: 0, createdAt: "2026-12-03", updatedAt: "2026-12-03" };

function renderEditor(props: Partial<React.ComponentProps<typeof QuotationEditorScreen>> = {}) {
  const onClose = vi.fn();
  const onSaved = vi.fn();
  render(<QuotationEditorScreen patientId="p1" clinicId="c1" patient={patient} catalogItems={[catalog] as never} onClose={onClose} onSaved={onSaved} {...props} />);
  return { onClose, onSaved };
}

describe("QuotationEditorScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.attachmentsApi.list).mockResolvedValue([]);
    vi.mocked(api.clinicsApi.get).mockResolvedValue({ id: "c1", ownerUserId: "u1", name: "Clínica", active: true, createdAt: "2026-01-01", updatedAt: "2026-01-01" } as never);
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([]);
    vi.mocked(api.materialsApi.list).mockResolvedValue([material] as never);
    vi.mocked(api.medicalHistoryApi.listByPatient).mockResolvedValue([]);
    vi.mocked(api.quotationsApi.create).mockResolvedValue(response as never);
    vi.mocked(api.quotationsApi.updateHeader).mockResolvedValue({} as never);
    vi.mocked(api.quotationsApi.replaceItems).mockResolvedValue(response as never);
  });
  afterEach(() => cleanup());

  it("creates a catalog quotation with locator, discount and material estimates", async () => {
    const { onSaved } = renderEditor();
    expect(await screen.findByRole("heading", { name: "Nueva cotización" })).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Servicio del catálogo"), "service-1");
    await userEvent.type(screen.getByLabelText("Diente (opcional, FDI)"), "12");
    await userEvent.type(screen.getByLabelText("Descuento %"), "10");
    await userEvent.type(screen.getByLabelText("Notas"), "Plan de tratamiento inicial");
    expect(screen.getAllByText("$315.00").length).toBeGreaterThanOrEqual(1);
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.quotationsApi.create).toHaveBeenCalledWith("p1", expect.objectContaining({
      clinicId: "c1", notes: "Plan de tratamiento inicial", items: [{
        catalogItemId: "service-1", description: "Restauración", toothNumber: 12, laborCharge: 250,
        discountPercentage: 10, materials: [{ materialId: "m1", estimatedQuantity: 2, manualUnitCost: undefined }]
      }]
    })));
    expect(onSaved).toHaveBeenCalledWith(response);
    expect(screen.getAllByText("$315.00").length).toBeGreaterThanOrEqual(1);
  });

  it("adds a manual service and manual material line, then removes the line", async () => {
    renderEditor({ catalogItems: [] });
    expect(await screen.findByText("Sin materiales estimados en esta partida.")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Descripción"), "Consulta de urgencia");
    await userEvent.clear(screen.getByLabelText("Mano de obra"));
    await userEvent.type(screen.getByLabelText("Mano de obra"), "600");
    await userEvent.click(screen.getByRole("button", { name: "Agregar material" }));
    await userEvent.type(screen.getByPlaceholderText("Nombre del material"), "Guantes");
    const quantities = screen.getAllByDisplayValue("1");
    fireEvent.change(quantities[quantities.length - 1], { target: { value: "3" } });
    const costs = screen.getAllByDisplayValue("0");
    fireEvent.change(costs[costs.length - 1], { target: { value: "8" } });
    expect(screen.getAllByText("$624.00").length).toBeGreaterThanOrEqual(1);
    await userEvent.click(screen.getByRole("button", { name: "Quitar material" }));
    expect(screen.getByText("Sin materiales estimados en esta partida.")).toBeTruthy();
  });

  it("updates an existing quotation and suppresses tooth locator for a generic clinic", async () => {
    const quotation = { ...response, id: "quote-existing", notes: "Anterior", items: [{
      id: "item-1", catalogItemId: "service-1", description: "Restauración", toothNumber: 21, laborCharge: 300,
      materials: [], materialsTotal: 0, progressStatus: "PENDING", subtotal: 300
    }] };
    const genericProfile = { specialty: "MEDICINA_GENERAL", label: "Medicina general", showsClinicalLocator: false, locatorFieldLabel: "", locatorColumnLabel: "", locatorItemPrefix: "", laborLabel: "Honorarios", laborShortLabel: "Honorarios", laborPriceLabel: "Precio", recommendedHistoryTemplate: "NOM_004", hasSuggestedCatalog: true };
    renderEditor({ quotation: quotation as never, profile: genericProfile as never });
    expect(await screen.findByRole("heading", { name: "Editar cotización" })).toBeTruthy();
    expect(screen.queryByLabelText("Diente (opcional, FDI)")).toBeNull();
    await userEvent.clear(screen.getByLabelText("Descripción"));
    await userEvent.type(screen.getByLabelText("Descripción"), "Restauración dental");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.quotationsApi.updateHeader).toHaveBeenCalledWith("p1", "quote-existing", expect.objectContaining({ clinicId: "c1", notes: "Anterior" })));
    expect(api.quotationsApi.replaceItems).toHaveBeenCalledWith("p1", "quote-existing", expect.objectContaining({
      clinicId: "c1", items: [expect.objectContaining({ description: "Restauración dental", toothNumber: undefined })]
    }));
  });

  it("returns a backend error without invoking the save callback", async () => {
    vi.mocked(api.quotationsApi.create).mockRejectedValue(new Error("offline"));
    const { onSaved, onClose } = renderEditor({ catalogItems: [] });
    await screen.findByRole("heading", { name: "Nueva cotización" });
    await userEvent.type(screen.getByLabelText("Descripción"), "Consulta");
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(onSaved).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Volver" }));
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
