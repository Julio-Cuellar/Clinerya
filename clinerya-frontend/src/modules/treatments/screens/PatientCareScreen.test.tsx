// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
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
    ticketsApi: { ...actual.ticketsApi, register: vi.fn(), createPendingCharge: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, list: vi.fn() },
    visitsApi: { ...actual.visitsApi, create: vi.fn(), createGeneral: vi.fn() }
  };
});

vi.mock("@modules/records/components/PrescriptionSection", () => ({ PrescriptionSection: () => <div>Prescriptions section</div> }));
vi.mock("@modules/records/components/PatientHistoryPanel", () => ({ PatientHistoryPanel: () => <div>Patient history section</div> }));
vi.mock("@modules/records/components/HistoryFormModal", () => ({ HistoryFormModal: () => <div>History form modal</div> }));
vi.mock("@modules/patients/components/PatientFields", () => ({ PatientFields: () => (
  <>
    <label>Nombre<input name="firstName" /></label>
    <label>Apellido paterno<input name="lastNamePaterno" /></label>
    <label>Fecha de nacimiento<input name="dateOfBirth" /></label>
    <label>Género<select name="gender"><option value="FEMALE">Mujer</option></select></label>
    <label>Teléfono<input name="phone" /></label>
    <label>Calle<input name="addressStreet" /></label>
  </>
) }));

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", phone: "5550001111" } as PatientResponse;
const appointment = { id: "a1", patientId: "p1", doctorStaffId: "d1", scheduledStart: "2026-12-03T11:00:00" };
const material = { id: "m1", clinicId: "c1", name: "Resina", unitOfMeasure: "g", unitCost: 12, currentStock: 20, belowMinimumStock: false, saleEnabled: false, tracksBatches: false, active: true, createdAt: "2026-01-01", updatedAt: "2026-01-01" };
const catalogService = { id: "s1", clinicId: "c1", name: "Pulido dental", defaultPrice: 750, materials: [], active: true, createdAt: "2026-01-01", updatedAt: "2026-01-01" };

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
    expect(await screen.findByRole("heading", { level: 1, name: "Ana Díaz Luna" })).toBeTruthy();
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
    await userEvent.click(await screen.findByRole("tab", { name: "Recetas" }));
    expect(screen.getByText("Prescriptions section")).toBeTruthy();
    await userEvent.click(screen.getByRole("tab", { name: "Servicios e insumos" }));
    expect(screen.getByText("Insumos y Materiales Consumidos")).toBeTruthy();
    await userEvent.click(screen.getByRole("tab", { name: "Historia clínica" }));
    expect(screen.getByText("Patient history section")).toBeTruthy();
  });

  it("toggles the quick SOAP note drawer and persists its contents", async () => {
    renderCare();
    await userEvent.click(await screen.findByRole("button", { name: "Notas rápidas" }));
    expect(screen.getByText("Notas Rápidas SOAP de Sesión")).toBeTruthy();
    await userEvent.type(screen.getAllByPlaceholderText("Anotación inmediata...")[0], "Paciente comenta molestia");
    await userEvent.click(screen.getByRole("button", { name: "Guardar Nota SOAP en Expediente" }));
    await waitFor(() => expect(api.clinicalNotesApi.create).toHaveBeenCalledWith("p1", expect.objectContaining({ subjective: "Paciente comenta molestia" })));
    await userEvent.click(screen.getByRole("button", { name: "Cerrar notas" }));
    expect(screen.queryByText("Notas Rápidas SOAP de Sesión")).toBeNull();
  });

  it("completes a consultation without billable activity and exits the station", async () => {
    const { onBack } = renderCare();
    await userEvent.click(await screen.findByRole("button", { name: "Finalizar consulta" }));
    expect(screen.getByRole("heading", { name: "Finalizar Consulta Médica" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Finalizar y cerrar consulta" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "a1", "COMPLETED"));
    expect(onBack).toHaveBeenCalled();
  });

  it("records manual material consumption as a general visit", async () => {
    vi.mocked(api.materialsApi.list).mockResolvedValue([material] as never);
    vi.mocked(api.visitsApi.createGeneral).mockResolvedValue({} as never);
    renderCare();
    await userEvent.click(await screen.findByRole("tab", { name: "Servicios e insumos" }));
    await screen.findByRole("option", { name: "Resina (Stock: 20 g)" });
    fireEvent.change(document.getElementById("select-mat-input")!, { target: { value: "m1" } });
    fireEvent.change(document.getElementById("select-qty-input")!, { target: { value: "2.5" } });
    await userEvent.click(screen.getByRole("button", { name: "Registrar Consumo" }));
    expect(screen.getByText("2.5 g")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar Registro de Consumo" }));

    await waitFor(() => expect(api.visitsApi.createGeneral).toHaveBeenCalledWith("p1", expect.objectContaining({
      clinicId: "c1", doctorId: "d1", items: [expect.objectContaining({
        materialsUsed: [expect.objectContaining({ materialId: "m1", materialName: "Resina", actualQuantity: 2.5 })]
      })]
    })));
    expect(await screen.findByText("Procedimientos e insumos registrados exitosamente.")).toBeTruthy();
  });

  it("sends a pending charge to Caja for an applied catalog service before completing the visit", async () => {
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([catalogService] as never);
    vi.mocked(api.ticketsApi.createPendingCharge).mockResolvedValue({} as never);
    const { onBack } = renderCare();
    await userEvent.click(await screen.findByRole("tab", { name: "Servicios e insumos" }));
    await screen.findByRole("option", { name: "Pulido dental - $750" });
    fireEvent.change(document.getElementById("select-catalog-service-input")!, { target: { value: "s1" } });
    fireEvent.change(document.getElementById("select-service-qty-input")!, { target: { value: "2" } });
    await userEvent.click(screen.getByRole("button", { name: "+ Agregar" }));
    expect(screen.getByText("Total Servicios: $1500")).toBeTruthy();

    await userEvent.click(screen.getByRole("button", { name: "Finalizar consulta" }));
    await userEvent.click(screen.getByRole("button", { name: "Finalizar y enviar cargo a Caja" }));
    await waitFor(() => expect(api.ticketsApi.createPendingCharge).toHaveBeenCalledWith("c1", expect.objectContaining({
      patientId: "p1", createdByStaffId: "d1", amount: 1500
    }), expect.any(String)));
    // El cobro lo completa Caja: desde la consulta no se registra ningún pago.
    expect(api.ticketsApi.register).not.toHaveBeenCalled();
    expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "a1", "COMPLETED");
    expect(onBack).toHaveBeenCalled();
  });

  it("keeps the consultation open when the pending charge cannot be created", async () => {
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([catalogService] as never);
    vi.mocked(api.ticketsApi.createPendingCharge).mockRejectedValue(new Error("Caja no disponible"));
    const { onBack } = renderCare();
    await userEvent.click(await screen.findByRole("tab", { name: "Servicios e insumos" }));
    await screen.findByRole("option", { name: "Pulido dental - $750" });
    fireEvent.change(document.getElementById("select-catalog-service-input")!, { target: { value: "s1" } });
    await userEvent.click(screen.getByRole("button", { name: "+ Agregar" }));
    await userEvent.click(screen.getByRole("button", { name: "Finalizar consulta" }));
    await userEvent.click(screen.getByRole("button", { name: "Finalizar y enviar cargo a Caja" }));

    expect(await screen.findByText(/No se pudo enviar la consulta a Caja/)).toBeTruthy();
    expect(api.agendaApi.transitionStatus).not.toHaveBeenCalled();
    expect(onBack).not.toHaveBeenCalled();
  });

  it("registers a first-time patient, links the appointment and opens an active history template", async () => {
    const createdPatient = { ...patient, id: "p-new", firstName: "Lucía", lastNamePaterno: "Vega" };
    const template = { id: "template-1", clinicId: "c1", name: "Historia general", description: "Antecedentes", active: true };
    const onPatientCreated = vi.fn();
    vi.mocked(api.patientsApi.register).mockResolvedValue(createdPatient as never);
    vi.mocked(api.agendaApi.assignPatient).mockResolvedValue({} as never);
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([template] as never);
    render(<PatientCareScreen clinicId="c1" patient={{ firstName: "Paciente", lastNamePaterno: "Nuevo" } as PatientResponse} appointment={appointment as never} doctorId="d1" onBack={vi.fn()} onPatientCreated={onPatientCreated} />);

    fireEvent.change(screen.getByLabelText("Nombre"), { target: { value: "Lucía" } });
    fireEvent.change(screen.getByLabelText("Apellido paterno"), { target: { value: "Vega" } });
    fireEvent.change(screen.getByLabelText("Fecha de nacimiento"), { target: { value: "1990-05-03" } });
    fireEvent.change(screen.getByLabelText("Teléfono"), { target: { value: "5551112222" } });
    fireEvent.change(screen.getByLabelText("Calle"), { target: { value: "Av. Reforma" } });
    await userEvent.click(screen.getByRole("button", { name: "Guardar Paciente y Pasar al Interrogatorio" }));

    expect(await screen.findByRole("heading", { name: /Paso 2: Iniciar Historia Clínica/ })).toBeTruthy();
    expect(api.patientsApi.register).toHaveBeenCalledWith(expect.objectContaining({
      clinicId: "c1", firstName: "Lucía", lastNamePaterno: "Vega", phone: "5551112222",
      address: expect.objectContaining({ street: "Av. Reforma" })
    }));
    expect(api.agendaApi.assignPatient).toHaveBeenCalledWith("c1", "a1", "p-new");
    expect(onPatientCreated).toHaveBeenCalledWith(createdPatient);
    await userEvent.click(await screen.findByRole("button", { name: "Iniciar Interrogatorio" }));
    expect(screen.getByText("History form modal")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Pasar a Consulta SOAP" }));
    expect(await screen.findByRole("button", { name: "Guardar Nota Clínica" })).toBeTruthy();
  });

  it("validates required first-time patient fields and reports registration errors", async () => {
    vi.mocked(api.patientsApi.register).mockRejectedValue(new Error("Registro no disponible"));
    render(<PatientCareScreen clinicId="c1" patient={{ firstName: "Paciente", lastNamePaterno: "Nuevo" } as PatientResponse} onBack={vi.fn()} />);
    await userEvent.click(screen.getByRole("button", { name: "Guardar Paciente y Pasar al Interrogatorio" }));
    expect(screen.getByText("Por favor completa todos los campos requeridos (*).")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Nombre"), { target: { value: "Mario" } });
    fireEvent.change(screen.getByLabelText("Apellido paterno"), { target: { value: "López" } });
    fireEvent.change(screen.getByLabelText("Fecha de nacimiento"), { target: { value: "1985-02-10" } });
    fireEvent.change(screen.getByLabelText("Teléfono"), { target: { value: "5550002222" } });
    await userEvent.click(screen.getByRole("button", { name: "Guardar Paciente y Pasar al Interrogatorio" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.patientsApi.register).toHaveBeenCalledTimes(1);
  });
});
