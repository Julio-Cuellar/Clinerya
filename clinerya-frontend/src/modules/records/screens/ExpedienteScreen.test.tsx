// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ExpedienteScreen } from "./ExpedienteScreen";
import type { PatientResponse } from "@modules/patients/types";

const { api, getFriendlyError } = vi.hoisted(() => ({
  api: {
    agendaList: vi.fn(), notesList: vi.fn(), prescriptionsList: vi.fn(), ticketsList: vi.fn(), attachmentsList: vi.fn(), quotationsList: vi.fn()
  }, getFriendlyError: vi.fn(() => "No se pudo cargar")
}));
vi.mock("@shared/api/api", () => ({
  agendaApi: { listByPatient: api.agendaList }, clinicalNotesApi: { listByPatient: api.notesList },
  prescriptionsApi: { listByPatient: api.prescriptionsList }, ticketsApi: { listByPatient: api.ticketsList },
  attachmentsApi: { list: api.attachmentsList }, quotationsApi: { listByPatient: api.quotationsList }, getFriendlyError
}));
vi.mock("@modules/records/components/PatientSummarySidebar", () => ({ PatientSummarySidebar: () => <aside>Resumen paciente</aside> }));
vi.mock("@modules/records/components/PatientHistoryPanel", () => ({ PatientHistoryPanel: () => <div>Historia del paciente</div> }));
vi.mock("@modules/records/components/PrescriptionSection", () => ({ PrescriptionSection: () => <div>Recetas del paciente</div> }));
vi.mock("@modules/records/components/TemplatesPanel", () => ({ TemplatesPanel: () => <div>Panel de plantillas</div> }));
vi.mock("@shared/ui/FileFieldEditor", () => ({ FileFieldEditor: ({ value }: { value: string }) => <div>Estudios del paciente {value}</div> }));
const patient: PatientResponse = { id: "patient-1", clinicId: "clinic-1", firstName: "Ana", lastNamePaterno: "López", lastNameMaterno: "Ruiz", curp: "LOPA900101", dateOfBirth: "1990-01-01", gender: "FEMALE", phone: "555-0100", email: "ana@example.test", createdAt: "2025-01-01", updatedAt: "2025-01-01" };
const appointment = { id: "appointment-1", clinicId: "clinic-1", patientId: patient.id, doctorStaffId: "doctor", scheduledStart: "2026-12-05T10:00:00", scheduledEnd: "2026-12-05T10:30:00", reason: "Revisión", notes: "Seguimiento", status: "CONFIRMED", createdAt: "2026-12-01", updatedAt: "2026-12-01" };
const quotation = { id: "quote-1", clinicId: "clinic-1", patientId: patient.id, createdByUserId: "doctor", quotationDate: "2026-12-01", status: "ACCEPTED", notes: "Plan", items: [{ id: "item-1", description: "Limpieza", toothNumber: 11, laborCharge: 500, materials: [], materialsTotal: 0, progressStatus: "IN_PROGRESS", subtotal: 500 }], grandTotal: 500, createdAt: "2026-12-01", updatedAt: "2026-12-01" };
const ticket = { id: "ticket-1", clinicId: "clinic-1", cashSessionId: "session", patientId: patient.id, quotationId: null, folio: 42, totalAmount: 500, concept: "Limpieza", status: "ACTIVE", paymentLines: [{ method: "CASH", amount: 500 }], createdAt: "2026-12-02T10:00:00", updatedAt: "2026-12-02T10:00:00" };
const renderScreen = (props: Partial<React.ComponentProps<typeof ExpedienteScreen>> = {}) => render(<ExpedienteScreen clinicId="clinic-1" hasClinic patients={[patient]} {...props} />);
beforeEach(() => {
  vi.clearAllMocks(); api.agendaList.mockResolvedValue([appointment]); api.notesList.mockResolvedValue([]); api.prescriptionsList.mockResolvedValue([]);
  api.ticketsList.mockResolvedValue([ticket]); api.attachmentsList.mockResolvedValue([]); api.quotationsList.mockResolvedValue([quotation]);
});
afterEach(cleanup);

describe("ExpedienteScreen", () => {
  it("searches patient rows, opens the record and returns to the selector", async () => {
    const user = userEvent.setup(); renderScreen();
    expect(screen.getByText("Ana López Ruiz")).toBeTruthy();
    await user.type(screen.getByPlaceholderText(/Buscar por nombre/), "lopa");
    expect(screen.getByText("Ana López Ruiz")).toBeTruthy();
    await user.clear(screen.getByPlaceholderText(/Buscar por nombre/));
    await user.click(screen.getByText("Ana López Ruiz"));
    expect(await screen.findByRole("tab", { name: "Cronologia" })).toBeTruthy();
    expect(screen.getByText("Resumen paciente")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Volver a pacientes" }));
    expect(screen.getByRole("heading", { name: "Expedientes" })).toBeTruthy();
  });

  it("lists and filters timeline events and navigates from an event to its tab", async () => {
    const user = userEvent.setup(); api.notesList.mockResolvedValue([{ id: "note-1", patientId: patient.id, clinicId: "clinic-1", doctorId: "doctor", status: "SIGNED", createdAt: "2026-12-02T12:00:00", updatedAt: "2026-12-02T12:00:00", assessment: "Evaluación clínica" }]);
    api.prescriptionsList.mockResolvedValue([{ id: "rx-1", createdAt: "2026-12-01T10:00:00", notes: "Receta para casa", items: [{ medicationName: "Ibuprofeno" }] }]);
    api.attachmentsList.mockResolvedValue([{ id: "study-1", originalFilename: "placa.pdf", createdAt: "2026-12-01T08:00:00" }]);
    renderScreen(); await user.click(screen.getByText("Ana López Ruiz"));
    expect(await screen.findByText("Evaluación clínica")).toBeTruthy();
    expect(screen.getByText("placa.pdf")).toBeTruthy();
    await user.selectOptions(screen.getByLabelText("Filtrar por tipo"), "cita");
    expect(screen.getByText("Revisión")).toBeTruthy();
    await user.click(screen.getByText("Revisión"));
    expect((await screen.findByRole("tab", { name: "Citas" })).getAttribute("aria-selected")).toBe("true");
    expect(screen.getByText("Seguimiento")).toBeTruthy();
  });

  it("opens all record tabs and renders treatment, appointment, prescription, payment and study data", async () => {
    const user = userEvent.setup(); renderScreen(); await user.click(screen.getByText("Ana López Ruiz"));
    await screen.findByText("Revisión");
    await user.click(screen.getByRole("tab", { name: "Tratamientos" }));
    expect(await screen.findByText("Limpieza")).toBeTruthy(); expect(screen.getByText("En progreso")).toBeTruthy();
    await user.click(screen.getByRole("tab", { name: "Citas" }));
    expect(await screen.findByText("Seguimiento")).toBeTruthy();
    await user.click(screen.getByRole("tab", { name: "Historia clinica" }));
    expect(screen.getByText("Historia del paciente")).toBeTruthy();
    await user.click(screen.getByRole("tab", { name: "Recetas" }));
    expect(screen.getByText("Recetas del paciente")).toBeTruthy();
    await user.click(screen.getByRole("tab", { name: "Pagos" }));
    expect(await screen.findByText("#42")).toBeTruthy(); expect(screen.getAllByText("$500.00")).toHaveLength(2);
    await user.click(screen.getByRole("tab", { name: "Estudios" }));
    expect(await screen.findByText(/Estudios del paciente/)).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Plantillas" }));
    expect(screen.getByText("Panel de plantillas")).toBeTruthy();
  });

  it("shows missing clinic, empty patient and search result states", async () => {
    const user = userEvent.setup(); const { rerender } = renderScreen({ hasClinic: false, patients: [] });
    expect(screen.getByText("Completa los datos de tu clinica")).toBeTruthy();
    rerender(<ExpedienteScreen hasClinic clinicId="clinic-1" patients={[]} />);
    expect(screen.getByText("Sin pacientes registrados")).toBeTruthy();
    rerender(<ExpedienteScreen hasClinic clinicId="clinic-1" patients={[patient]} />);
    await user.type(screen.getByPlaceholderText(/Buscar por nombre/), "inexistente");
    expect(screen.getByText(/Sin resultados para/)).toBeTruthy();
  });
});
