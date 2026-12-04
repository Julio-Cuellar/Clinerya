// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { HistoryFormModal } from "./HistoryFormModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    clinicsApi: { ...actual.clinicsApi, get: vi.fn() },
    medicalHistoryApi: { ...actual.medicalHistoryApi, getByTemplate: vi.fn(), listVersions: vi.fn(), save: vi.fn() }
  };
});
vi.mock("@modules/records/lib/pdfExport", () => ({ exportPagesToPdf: vi.fn() }));
vi.mock("@modules/clinics/components/ClinicHeaderPreview", () => ({ ClinicHeaderPreview: () => <div>Clinic header</div> }));
vi.mock("@modules/records/components/HistoryVersionsModal", () => ({
  HistoryVersionsModal: ({ onViewVersion, onCompareVersions, onClose }: { onViewVersion: (answers: Record<string, string>, version: number) => void; onCompareVersions: (a: Record<string, string>, b: Record<string, string>, vA: number, vB: number) => void; onClose: () => void }) => <div onClick={(event) => event.stopPropagation()}>
    <button onClick={() => onViewVersion({ reason: "Versión anterior" }, 1)}>Ver versión mock</button>
    <button onClick={() => onCompareVersions({ reason: "Anterior" }, { reason: "Actual" }, 1, 2)}>Comparar versiones mock</button>
    <button onClick={onClose}>Cerrar versiones mock</button>
  </div>
}));

const patient = {
  id: "patient-1", clinicId: "clinic-1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna",
  gender: "FEMALE", dateOfBirth: "1990-04-15", phone: "5550001234", maritalStatus: "SINGLE", occupation: "Diseñadora",
  address: { street: "Av. Reforma", outdoorNumber: "10", colonia: "Centro", municipality: "Puebla", state: "Puebla", zipCode: "72000" },
  createdAt: "2025-01-01", updatedAt: "2025-01-01"
} as never;
const elements = [
  { id: "nombre", label: "Nombre completo", type: "text", x: 20, y: 0, width: 300, height: 40 },
  { id: "telefono", label: "Teléfono", type: "text", x: 20, y: 10, width: 300, height: 40 },
  { id: "reason", label: "Motivo", type: "text", x: 20, y: 20, width: 300, height: 40 },
  { id: "observations", label: "Observaciones", type: "textarea", x: 20, y: 80, width: 400, height: 80 },
  { id: "choice", label: "Opción", type: "select", options: ["Sí", "No"], x: 20, y: 180, width: 200, height: 40 }
];
const secondPage = [{ id: "painScore", label: "Nivel de dolor", type: "number", x: 20, y: 20, width: 200, height: 40 }];
const template = {
  id: "template-1", clinicId: "clinic-1", name: "Historia complementaria", schemaJson: JSON.stringify({
    kind: "complementario", pages: [{ id: "page-1", elements, canvasHeight: 400 }, { id: "page-2", elements: secondPage, canvasHeight: 300 }]
  }), active: true, createdAt: "2025-01-01", updatedAt: "2025-01-01"
} as never;
const clinic = { id: "clinic-1", ownerUserId: "user-1", name: "Clínica Central", active: true, createdAt: "2025-01-01", updatedAt: "2025-01-01" };
const history = { id: "history-1", patientId: "patient-1", clinicId: "clinic-1", templateId: "template-1", answersJson: JSON.stringify({ reason: "Consulta anual", choice: "Sí" }), createdAt: "2025-01-01", updatedAt: "2025-01-02" };
const versions = [{ id: "version-1", versionNumber: 1, patientId: "patient-1", templateId: "template-1", clinicId: "clinic-1", answersJson: JSON.stringify({ reason: "Consulta previa" }), createdAt: "2025-01-01" }];

function renderForm(props: Partial<React.ComponentProps<typeof HistoryFormModal>> = {}) {
  const onClose = vi.fn();
  const onSaved = vi.fn();
  render(<HistoryFormModal patient={patient} clinicId="clinic-1" template={template} onClose={onClose} onSaved={onSaved} {...props} />);
  return { onClose, onSaved };
}

describe("HistoryFormModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.clinicsApi.get).mockResolvedValue(clinic as never);
    vi.mocked(api.medicalHistoryApi.getByTemplate).mockResolvedValue(history as never);
    vi.mocked(api.medicalHistoryApi.listVersions).mockResolvedValue([]);
    vi.mocked(api.medicalHistoryApi.save).mockResolvedValue({} as never);
  });
  afterEach(() => cleanup());

  it("loads existing answers, navigates pages, edits fields and saves serialized values", async () => {
    const { onSaved } = renderForm();
    expect(await screen.findByDisplayValue("Consulta anual")).toBeTruthy();
    expect(screen.getByDisplayValue("Sí")).toBeTruthy();
    expect(api.medicalHistoryApi.getByTemplate).toHaveBeenCalledWith("patient-1", "template-1", "clinic-1");
    await userEvent.clear(screen.getByLabelText("Motivo"));
    await userEvent.type(screen.getByLabelText("Motivo"), "Dolor al masticar");
    await userEvent.type(screen.getByLabelText("Observaciones"), "Molestia desde ayer");
    await userEvent.click(screen.getByRole("button", { name: "Pagina siguiente" }));
    expect(screen.getByText("Pagina 2 de 2")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Nivel de dolor"), "6");
    await userEvent.click(screen.getByRole("button", { name: "Pagina anterior" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await waitFor(() => expect(api.medicalHistoryApi.save).toHaveBeenCalledWith("patient-1", expect.objectContaining({ clinicId: "clinic-1", templateId: "template-1", answersJson: expect.any(String) })));
    expect(JSON.parse(vi.mocked(api.medicalHistoryApi.save).mock.calls[0][1].answersJson)).toEqual({
      nombre: "Ana Díaz Luna", telefono: "5550001234", reason: "Dolor al masticar", choice: "Sí",
      observations: "Molestia desde ayer", painScore: "6"
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  it("autofills patient data on a missing history and confirms before discarding changes", async () => {
    vi.mocked(api.medicalHistoryApi.getByTemplate).mockRejectedValue(new api.ApiClientError("not found", 404));
    const callbacks = renderForm();
    expect(await screen.findByDisplayValue("Ana Díaz Luna")).toBeTruthy();
    expect(screen.getByDisplayValue("5550001234")).toBeTruthy();
    expect(api.medicalHistoryApi.listVersions).not.toHaveBeenCalled();
    await userEvent.clear(screen.getByLabelText("Motivo"));
    await userEvent.type(screen.getByLabelText("Motivo"), "Cambio nuevo");
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    expect(screen.getByRole("heading", { name: "Cambios sin guardar" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Descartar cambios" }));
    expect(callbacks.onClose).toHaveBeenCalledTimes(1);
  });

  it("keeps the form read-only when requested", async () => {
    renderForm({ readOnly: true });
    const reason = await screen.findByDisplayValue("Consulta anual") as HTMLInputElement;
    expect(reason.disabled).toBe(true);
    expect(screen.queryByRole("button", { name: "Guardar" })).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
  });

  it("shows backend errors and supports viewing and comparing prior versions", async () => {
    vi.mocked(api.medicalHistoryApi.listVersions).mockResolvedValue(versions as never);
    const { onClose } = renderForm();
    expect(await screen.findByRole("button", { name: /Historial de Cambios/ })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Historial de Cambios/ }));
    await userEvent.click(screen.getByRole("button", { name: "Ver versión mock" }));
    expect(screen.getByText("Viendo Versión 1 (Solo Lectura)")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Salir de Modo Historial" }));
    expect(await screen.findByDisplayValue("Consulta anual")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Historial de Cambios/ }));
    await userEvent.click(screen.getByRole("button", { name: "Comparar versiones mock" }));
    expect(screen.getByText(/Comparando Cambios: Versión 1/)).toBeTruthy();
    expect(screen.getByText("- Anterior")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Salir de Modo Historial" }));
    await userEvent.clear(screen.getByLabelText("Motivo"));
    vi.mocked(api.medicalHistoryApi.save).mockRejectedValue(new Error("save failed"));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });
});
