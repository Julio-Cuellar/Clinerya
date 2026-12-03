// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { PatientResponse } from "@modules/patients/types";
import { PatientCareScreen } from "./PatientCareScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    agendaApi: { ...actual.agendaApi, assignPatient: vi.fn(), transitionStatus: vi.fn() },
    clinicalNotesApi: { ...actual.clinicalNotesApi, create: vi.fn() },
    historyTemplatesApi: { ...actual.historyTemplatesApi, list: vi.fn() },
    materialsApi: { ...actual.materialsApi, list: vi.fn() },
    medicalHistoryApi: { ...actual.medicalHistoryApi, listByPatient: vi.fn() },
    patientsApi: { ...actual.patientsApi, register: vi.fn(), update: vi.fn() },
    quotationsApi: { ...actual.quotationsApi, listByPatient: vi.fn() },
    ticketsApi: { ...actual.ticketsApi, register: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, list: vi.fn() },
    visitsApi: { ...actual.visitsApi, create: vi.fn(), createGeneral: vi.fn() }
  };
});

vi.mock("@modules/records/components/PrescriptionSection", () => ({ PrescriptionSection: () => <div>Prescriptions section</div> }));
vi.mock("@modules/records/components/PatientHistoryPanel", () => ({ PatientHistoryPanel: () => <div>Patient history section</div> }));
vi.mock("@modules/records/components/HistoryFormModal", () => ({ HistoryFormModal: () => <div>History form modal</div> }));
vi.mock("@modules/patients/components/PatientFields", () => ({ PatientFields: () => <div>Patient fields</div> }));

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", phone: "5550001111" } as PatientResponse;
const appointment = { id: "a1", patientId: "p1", doctorStaffId: "d1", scheduledStart: "2026-12-03T11:00:00" };

function renderCare() {
  const onBack = vi.fn();
  render(<PatientCareScreen clinicId="c1" patient={patient} appointment={appointment as never} doctorId="d1" onBack={onBack} />);
  return { onBack };
}

describe("PatientCareScreen workflows", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([]);
    vi.mocked(api.medicalHistoryApi.listByPatient).mockResolvedValue([]);
    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([]);
    vi.mocked(api.materialsApi.list).mockResolvedValue([]);
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([]);
    vi.mocked(api.clinicalNotesApi.create).mockResolvedValue({} as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({} as never);
  });
  afterEach(cleanup);

  it("loads active consultation data and validates then saves a SOAP note", async () => {
    renderCare();
    expect(await screen.findByText("Estación de Consulta: Ana Díaz Luna")).toBeTruthy();
    expect(api.historyTemplatesApi.list).toHaveBeenCalledWith("c1", "p1");
    expect(api.medicalHistoryApi.listByPatient).toHaveBeenCalledWith("p1", "c1");
    await userEvent.click(screen.getByRole("button", { name: "Guardar Nota Clínica" }));
    expect(screen.getByText("Ingresa al menos una sección de la nota clínica SOAP.")).toBeTruthy();
    await userEvent.type(screen.getByPlaceholderText("Descripción expresada por el paciente..."), "Dolor dental");
    await userEvent.type(screen.getByPlaceholderText("Hallazgos observados, signos clínicos..."), "Inflamación leve");
    await userEvent.click(screen.getByRole("button", { name: "Guardar Nota Clínica" }));
    await waitFor(() => expect(api.clinicalNotesApi.create).toHaveBeenCalledWith("p1", expect.objectContaining({
      clinicId: "c1", doctorId: "d1", status: "DRAFT", subjective: "Dolor dental", objective: "Inflamación leve"
    })));
    expect(await screen.findByText("Nota clínica guardada exitosamente.")).toBeTruthy();
  });

  it("shows prescription, materials and patient history sections", async () => {
    renderCare();
    await userEvent.click(await screen.findByRole("button", { name: /Recetas Médicas/ }));
    expect(screen.getByText("Prescriptions section")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Materiales y Servicios/ }));
    expect(screen.getByText("Insumos y Materiales Consumidos")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Historia Clínica del Paciente/ }));
    expect(screen.getByText("Patient history section")).toBeTruthy();
  });

  it("toggles the quick SOAP note drawer and persists its contents", async () => {
    renderCare();
    await userEvent.click((await screen.findAllByRole("button", { name: /Notas Rápidas SOAP/ })).at(-1)!);
    expect(screen.getByText("Notas Rápidas SOAP de Sesión")).toBeTruthy();
    await userEvent.type(screen.getAllByPlaceholderText("Anotación inmediata...")[0], "Paciente comenta molestia");
    await userEvent.click(screen.getByRole("button", { name: "Guardar Nota SOAP en Expediente" }));
    await waitFor(() => expect(api.clinicalNotesApi.create).toHaveBeenCalledWith("p1", expect.objectContaining({ subjective: "Paciente comenta molestia" })));
    await userEvent.click(screen.getAllByRole("button", { name: "Cerrar Notas SOAP" }).at(-1)!);
    expect(screen.queryByText("Notas Rápidas SOAP de Sesión")).toBeNull();
  });

  it("completes a consultation without billable activity and exits the station", async () => {
    const { onBack } = renderCare();
    await userEvent.click(await screen.findByRole("button", { name: "Finalizar Consulta" }));
    expect(screen.getByRole("heading", { name: "Finalizar Consulta Médica" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Finalizar y Cerrar Sesión" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "a1", "COMPLETED"));
    expect(onBack).toHaveBeenCalled();
  });
});
