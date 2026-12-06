// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { PatientsPanel } from "./PatientsPanel";
import type { PatientResponse } from "@modules/patients/types";
import type { HistoryTemplateResponse } from "@modules/records/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual,
    historyTemplatesApi: { ...actual.historyTemplatesApi, list: vi.fn() },
    patientsApi: { ...actual.patientsApi, remove: vi.fn() }
  };
});
vi.mock("@modules/patients/components/PatientDetailModal", () => ({ PatientDetailModal: ({ patient, onClose }: { patient: PatientResponse; onClose: () => void }) => <div role="dialog">Detalle de {patient.firstName}<button onClick={onClose}>Cerrar detalle</button></div> }));
vi.mock("@modules/patients/components/PatientModal", () => ({ PatientModal: ({ patient, onClose, onSaved }: { patient: PatientResponse; onClose: () => void; onSaved: (updated: PatientResponse) => void }) => <div role="dialog">Editar {patient.firstName}<button onClick={() => onSaved({ ...patient, firstName: "Actualizada" })}>Guardar edición</button><button onClick={onClose}>Cerrar edición</button></div> }));
vi.mock("@modules/records/components/HistoryTemplatePickerModal", () => ({ HistoryTemplatePickerModal: ({ templates, onClose, onSelect }: { templates: HistoryTemplateResponse[]; onClose: () => void; onSelect: (template: HistoryTemplateResponse) => void }) => <div role="dialog">Elegir historia<button onClick={() => onSelect(templates[0])}>Usar plantilla</button><button onClick={onClose}>Cancelar historia</button></div> }));
vi.mock("@modules/records/components/HistoryFormModal", () => ({ HistoryFormModal: ({ patient, template, onClose, onSaved }: { patient: PatientResponse; template: HistoryTemplateResponse; onClose: () => void; onSaved: () => void }) => <div role="dialog">Historia {template.name} de {patient.firstName}<button onClick={onSaved}>Guardar historia</button><button onClick={onClose}>Cerrar historia</button></div> }));

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", dateOfBirth: "1990-01-01", gender: "FEMALE", phone: "5550001111", email: "ana@example.com", occupation: "Doctora" } as PatientResponse;
const template = { id: "history-1", clinicId: "c1", name: "Historia general", active: true } as HistoryTemplateResponse;
const updated = { ...patient, firstName: "Actualizada" };

function renderPanel(props: Partial<React.ComponentProps<typeof PatientsPanel>> = {}) {
  const onPatientUpdated = vi.fn();
  const onPatientDeleted = vi.fn();
  render(<PatientsPanel clinicId="c1" patients={[patient]} loading={false} hasClinic onPatientUpdated={onPatientUpdated} onPatientDeleted={onPatientDeleted} {...props} />);
  return { onPatientUpdated, onPatientDeleted };
}

describe("PatientsPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([template] as never);
    vi.mocked(api.patientsApi.remove).mockResolvedValue(undefined as never);
  });
  afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

  it("filters patients by contact details and opens then closes the patient summary", async () => {
    renderPanel({ patients: [patient, { ...patient, id: "p2", firstName: "Luis", lastNamePaterno: "Ríos", phone: "5559998888" } as PatientResponse] });
    await screen.findAllByRole("button", { name: "Historia clínica" });
    await userEvent.type(screen.getByPlaceholderText("Buscar por nombre, CURP, teléfono o correo"), "ana@example.com");
    expect(screen.getByText("Ana Díaz Luna")).toBeTruthy();
    expect(screen.queryByText("Luis Ríos")).toBeNull();
    await userEvent.click(screen.getByText("Ana Díaz Luna"));
    expect(screen.getByText("Detalle de Ana")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar detalle" }));
    expect(screen.queryByText("Detalle de Ana")).toBeNull();
  });

  it("updates a patient and completes the history template flow", async () => {
    const { onPatientUpdated } = renderPanel();
    await screen.findByRole("button", { name: "Historia clínica" });
    await userEvent.click(screen.getByRole("button", { name: "Editar" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar edición" }));
    expect(onPatientUpdated).toHaveBeenCalledWith(updated);

    await userEvent.click(screen.getByRole("button", { name: "Historia clínica" }));
    await userEvent.click(screen.getByRole("button", { name: "Usar plantilla" }));
    expect(screen.getByText("Historia Historia general de Ana")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar historia" }));
    expect(screen.queryByText("Historia Historia general de Ana")).toBeNull();
  });

  it("respects delete cancellation and reports a failed delete", async () => {
    vi.stubGlobal("confirm", vi.fn().mockReturnValueOnce(false).mockReturnValueOnce(true));
    vi.mocked(api.patientsApi.remove).mockRejectedValue(new Error("fallo"));
    const { onPatientDeleted } = renderPanel();
    await screen.findByRole("button", { name: "Historia clínica" });
    await userEvent.click(screen.getByRole("button", { name: "Eliminar" }));
    expect(api.patientsApi.remove).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Eliminar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(onPatientDeleted).not.toHaveBeenCalled();
  });

  it("deletes a patient after confirmation and renders clinic, loading and empty states", async () => {
    vi.stubGlobal("confirm", vi.fn().mockReturnValue(true));
    const { onPatientDeleted } = renderPanel();
    await userEvent.click(await screen.findByRole("button", { name: "Eliminar" }));
    await waitFor(() => expect(api.patientsApi.remove).toHaveBeenCalledWith("p1"));
    expect(onPatientDeleted).toHaveBeenCalledWith("p1");
    cleanup();
    renderPanel({ hasClinic: false });
    expect(screen.getByText("Completa los datos de tu clínica")).toBeTruthy();
    cleanup();
    renderPanel({ loading: true });
    expect(screen.getByText("Cargando pacientes...")).toBeTruthy();
    cleanup();
    renderPanel({ patients: [] });
    expect(screen.getByText("Sin pacientes registrados")).toBeTruthy();
  });
});
