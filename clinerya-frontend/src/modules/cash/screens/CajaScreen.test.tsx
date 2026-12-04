// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { PatientResponse } from "@modules/patients/types";
import { CajaScreen } from "./CajaScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    agendaApi: { ...actual.agendaApi, listDoctors: vi.fn() },
    accountingApi: { ...actual.accountingApi, listBankAccounts: vi.fn() },
    cashSessionsApi: { ...actual.cashSessionsApi, getCurrent: vi.fn(), open: vi.fn(), close: vi.fn(), list: vi.fn() },
    cashExpensesApi: { ...actual.cashExpensesApi, listBySession: vi.fn(), register: vi.fn(), void: vi.fn() },
    ticketsApi: { ...actual.ticketsApi, listBySession: vi.fn(), listByPatient: vi.fn(), listPendingAppointmentCharges: vi.fn(), register: vi.fn(), void: vi.fn(), getQuotationBalance: vi.fn() },
    quotationsApi: { ...actual.quotationsApi, listByPatient: vi.fn() }
  };
});

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" } as PatientResponse;
const doctor = { staffId: "s1", fullName: "Dr. López" };
const session = { id: "cs1", clinicId: "c1", openedAt: "2026-12-03T10:00:00", openingAmount: 500, status: "OPEN" };
const ticket = { id: "t1", clinicId: "c1", cashSessionId: "cs1", patientId: "p1", folio: 7, concept: "Consulta", status: "ACTIVE", totalAmount: 900, createdAt: "2026-12-03T11:00:00", paymentLines: [{ id: "pl1", method: "CASH", amount: 900 }], discountAmount: 50, discountAuthorizedByStaffId: "s1", discountReason: "Promoción" };
const expense = { id: "e1", clinicId: "c1", cashSessionId: "cs1", concept: "Papelería", amount: 125, status: "ACTIVE", createdAt: "2026-12-03T11:30:00" };

describe("CajaScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([doctor] as never);
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([] as never);
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(null as never);
    vi.mocked(api.cashSessionsApi.open).mockResolvedValue(session as never);
    vi.mocked(api.cashExpensesApi.listBySession).mockResolvedValue([]);
    vi.mocked(api.ticketsApi.listBySession).mockResolvedValue([]);
    vi.mocked(api.ticketsApi.listByPatient).mockResolvedValue([]);
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockResolvedValue([]);
    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([] as never);
    vi.mocked(api.cashExpensesApi.register).mockResolvedValue({} as never);
    vi.mocked(api.ticketsApi.register).mockResolvedValue({} as never);
  });
  afterEach(cleanup);

  it("renders the no-clinic state without calling clinic-scoped APIs", () => {
    render(<CajaScreen hasClinic={false} patients={[]} />);
    expect(screen.getByText("Selecciona o crea una clínica para gestionar la caja.")).toBeTruthy();
    expect(api.cashSessionsApi.getCurrent).not.toHaveBeenCalled();
    expect(api.ticketsApi.listPendingAppointmentCharges).not.toHaveBeenCalled();
  });

  it("loads clinic cash data and opens a session with its opening amount", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValueOnce(null as never).mockResolvedValueOnce(session as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    expect(await screen.findByText("No hay un turno de caja abierto")).toBeTruthy();
    expect(api.agendaApi.listDoctors).toHaveBeenCalledWith("c1");
    expect(api.accountingApi.listBankAccounts).toHaveBeenCalledWith("c1");
    expect(api.ticketsApi.listPendingAppointmentCharges).toHaveBeenCalledWith("c1");
    await userEvent.click(screen.getByRole("button", { name: "Abrir turno" }));
    await userEvent.clear(screen.getByLabelText("Monto de apertura"));
    await userEvent.type(screen.getByLabelText("Monto de apertura"), "1250.50");
    await userEvent.click(screen.getAllByRole("button", { name: "Abrir turno" }).at(-1)!);
    await waitFor(() => expect(api.cashSessionsApi.open).toHaveBeenCalledWith("c1", { openedByStaffId: "s1", openingAmount: 1250.5 }));
    expect(await screen.findByText("Tickets registrados")).toBeTruthy();
    expect(api.ticketsApi.listBySession).toHaveBeenCalledWith("c1", "cs1");
    expect(api.cashExpensesApi.listBySession).toHaveBeenCalledWith("c1", "cs1");
  });

  it("registers a cash ticket and refreshes the active session lists", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Nuevo ticket" }));
    await userEvent.selectOptions(screen.getByLabelText("Paciente"), "p1");
    await userEvent.type(screen.getByPlaceholderText("Consulta general, abono a tratamiento..."), "Consulta inicial");
    const amountInputs = document.querySelectorAll<HTMLInputElement>('input[type="number"]');
    await userEvent.type(amountInputs[0], "900");
    await userEvent.click(screen.getByRole("button", { name: "Registrar ticket" }));
    await waitFor(() => expect(api.ticketsApi.register).toHaveBeenCalledWith("c1", {
      patientId: "p1", quotationId: undefined, concept: "Consulta inicial", createdByStaffId: "s1",
      paymentLines: [{ method: "CASH", amount: 900, reference: undefined }]
    }));
    expect(api.ticketsApi.listPendingAppointmentCharges).toHaveBeenCalledTimes(2);
  });

  it("registers a quoted ticket with a bank transfer and payment reference", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([{
      id: "bank1", alias: "Cuenta principal", accountLast4: "4321", active: true, accountType: "DEBIT"
    }] as never);
    vi.mocked(api.quotationsApi.listByPatient).mockResolvedValue([{
      id: "q1", status: "ACCEPTED", quotationDate: "2026-12-01", grandTotal: 1200
    }] as never);
    vi.mocked(api.ticketsApi.getQuotationBalance).mockResolvedValue({ remainingBalance: 1200 } as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Nuevo ticket" }));
    await userEvent.selectOptions(screen.getByLabelText("Paciente"), "p1");
    await userEvent.selectOptions(await screen.findByLabelText("Cotización aceptada (opcional)"), "q1");
    expect(await screen.findByText(/Saldo pendiente/)).toBeTruthy();
    await userEvent.selectOptions(screen.getAllByRole("combobox")[3], "TRANSFER");
    await userEvent.selectOptions(screen.getAllByRole("combobox")[4], "bank1");
    await userEvent.type(document.querySelector<HTMLInputElement>('input[type="number"]')!, "1200");
    await userEvent.type(screen.getByPlaceholderText("Opcional"), "  transferencia  ");
    await userEvent.click(screen.getByRole("button", { name: "Registrar ticket" }));
    await waitFor(() => expect(api.ticketsApi.register).toHaveBeenCalledWith("c1", expect.objectContaining({
      patientId: "p1", quotationId: "q1", createdByStaffId: "s1",
      paymentLines: [{ method: "TRANSFER", amount: 1200, reference: "transferencia", bankAccountId: "bank1" }]
    })));
  });

  it("opens the selected patient's statement from the new ticket form", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Nuevo ticket" }));
    await userEvent.selectOptions(screen.getByLabelText("Paciente"), "p1");
    await userEvent.click(screen.getByRole("button", { name: "Ver estado de cuenta" }));
    expect(await screen.findByRole("heading", { name: "Estado de cuenta — Ana Díaz" })).toBeTruthy();
    expect(await screen.findByText("Este paciente no tiene tickets registrados todavía.")).toBeTruthy();
    expect(api.ticketsApi.listByPatient).toHaveBeenCalledWith("c1", "p1");
  });

  it("registers an authorized discount with its reason on a ticket", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Nuevo ticket" }));
    await userEvent.selectOptions(screen.getByLabelText("Paciente"), "p1");
    await userEvent.type(document.querySelector<HTMLInputElement>('input[type="number"]')!, "1000");
    await userEvent.click(screen.getByLabelText("Aplicar descuento (requiere autorización)"));
    await userEvent.type(screen.getByLabelText("Monto del descuento"), "100");
    await userEvent.selectOptions(screen.getByLabelText("Autorizado por"), "s1");
    await userEvent.type(screen.getByPlaceholderText("Cortesía, pago de contado, promoción..."), "Pago de contado");
    await userEvent.click(screen.getByRole("button", { name: "Registrar ticket" }));
    await waitFor(() => expect(api.ticketsApi.register).toHaveBeenCalledWith("c1", expect.objectContaining({
      patientId: "p1", discountAmount: 100, discountAuthorizedByStaffId: "s1", discountReason: "Pago de contado"
    })));
  });

  it("closes a cash session and displays the counted cash reconciliation", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValueOnce(session as never).mockResolvedValueOnce(null as never);
    vi.mocked(api.cashSessionsApi.close).mockResolvedValue({ ...session, expectedCashAmount: 750, countedCashAmount: 700, cashDifference: -50 } as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Cerrar turno" }));
    await userEvent.clear(screen.getByLabelText("Efectivo contado"));
    await userEvent.type(screen.getByLabelText("Efectivo contado"), "700");
    await userEvent.click(screen.getAllByRole("button", { name: "Cerrar turno" }).at(-1)!);
    await waitFor(() => expect(api.cashSessionsApi.close).toHaveBeenCalledWith("c1", { closedByStaffId: "s1", countedCashAmount: 700 }));
    expect(await screen.findByText(/Faltante/)).toBeTruthy();
    await userEvent.click(document.querySelector<HTMLButtonElement>(".modal-card .form-actions button.btn.primary")!);
    expect(await screen.findByText("No hay un turno de caja abierto")).toBeTruthy();
  });

  it("registers an expense and reloads the current session expenses", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Nuevo egreso" }));
    await userEvent.type(screen.getByPlaceholderText("Propina, papelería, reembolso..."), "Papelería");
    await userEvent.type(screen.getByLabelText("Monto"), "125");
    await userEvent.click(screen.getByRole("button", { name: "Registrar egreso" }));
    await waitFor(() => expect(api.cashExpensesApi.register).toHaveBeenCalledWith("c1", {
      concept: "Papelería", amount: 125, createdByStaffId: "s1"
    }));
    expect(api.cashExpensesApi.listBySession).toHaveBeenCalledTimes(2);
  });

  it("opens turn history and loads selected turn details", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(null as never);
    vi.mocked(api.cashSessionsApi.list).mockResolvedValue([session] as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Historial de turnos" }));
    expect(await screen.findByRole("heading", { name: "Historial de turnos" })).toBeTruthy();
    await userEvent.click(await screen.findByRole("button", { name: "Ver turno" }));
    expect(await screen.findByText("No hay tickets en este turno.")).toBeTruthy();
    expect(api.ticketsApi.listBySession).toHaveBeenCalledWith("c1", "cs1");
    expect(api.cashExpensesApi.listBySession).toHaveBeenCalledWith("c1", "cs1");
    await userEvent.click(screen.getByRole("button", { name: "Volver al historial" }));
  });

  it("reviews a ticket and confirms voiding it with a reason", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    vi.mocked(api.ticketsApi.listBySession).mockResolvedValue([ticket] as never);
    vi.mocked(api.ticketsApi.void).mockResolvedValue({ ...ticket, status: "VOIDED" } as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Ver ticket" }));
    expect(screen.getByText("Descuento autorizado")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Anular ticket" }));
    await userEvent.click(screen.getByRole("button", { name: "Atrás" }));
    await userEvent.click(screen.getByRole("button", { name: "Anular ticket" }));
    await userEvent.type(screen.getByLabelText("Razón de la anulación"), "Captura duplicada");
    await userEvent.click(screen.getByRole("button", { name: "Confirmar anulación" }));
    await waitFor(() => expect(api.ticketsApi.void).toHaveBeenCalledWith("c1", "t1", { staffId: "s1", reason: "Captura duplicada" }));
    expect(screen.getByText("Anulado")).toBeTruthy();
  });

  it("voids an expense and prefills a pending appointment charge", async () => {
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(session as never);
    vi.mocked(api.cashExpensesApi.listBySession).mockResolvedValue([expense] as never);
    vi.mocked(api.cashExpensesApi.void).mockResolvedValue({ ...expense, status: "VOIDED" } as never);
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockResolvedValue([{
      appointmentId: "a1", patientId: "p1", concept: "Consulta de seguimiento", amount: 800, quotationId: "q1", doctorStaffId: "s1"
    }] as never);
    render(<CajaScreen clinicId="c1" hasClinic patients={[patient]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Ver egreso" }));
    await userEvent.click(screen.getByRole("button", { name: "Anular egreso" }));
    await userEvent.type(screen.getByLabelText("Razón de la anulación"), "Reembolso");
    await userEvent.click(screen.getByRole("button", { name: "Confirmar anulación" }));
    await waitFor(() => expect(api.cashExpensesApi.void).toHaveBeenCalledWith("c1", "e1", { staffId: "s1", reason: "Reembolso" }));
    await userEvent.click(screen.getByRole("button", { name: "Cobrar ahora" }));
    expect(screen.getByDisplayValue("Consulta de seguimiento")).toBeTruthy();
    expect(screen.getByDisplayValue("800")).toBeTruthy();
  });
});
