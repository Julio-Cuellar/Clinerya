// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { ModuleKey } from "@app/constants/modules";
import { DashboardScreen } from "./DashboardScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    accountingApi: { ...actual.accountingApi, getOpeningBalances: vi.fn() },
    agendaApi: { ...actual.agendaApi, listByRange: vi.fn(), listDoctors: vi.fn() },
    cashSessionsApi: { ...actual.cashSessionsApi, getCurrent: vi.fn() },
    ticketsApi: { ...actual.ticketsApi, listPendingAppointmentCharges: vi.fn() }
  };
});

const allowed = (...keys: ModuleKey[]) => new Set<ModuleKey>(keys);
const appointment = (id: string, status: string, hour: number, patientId?: string) => ({
  id,
  clinicId: "clinic-1",
  patientId,
  doctorStaffId: "doctor-1",
  scheduledStart: `2026-07-10T${String(hour).padStart(2, "0")}:00:00`,
  scheduledEnd: `2026-07-10T${String(hour).padStart(2, "0")}:30:00`,
  status,
  reason: id === "a3" ? "Control" : "",
  materialsReserved: false
}) as never;

const props = (overrides: Partial<React.ComponentProps<typeof DashboardScreen>> = {}) => ({
  clinicId: "clinic-1",
  clinic: { id: "clinic-1", name: "Clínica Central", legalName: "Central SA", rfc: "RFC123", addressStreet: "Calle 1" } as never,
  hasClinic: true,
  patients: [{ id: "patient-1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" }] as never,
  patientsLoading: false,
  pendingCajaCount: 5,
  allowedModules: allowed("agenda", "caja", "pacientes", "expediente", "contabilidad"),
  onNavigateModule: vi.fn(),
  onCreatePatient: vi.fn(),
  onEditClinic: vi.fn(),
  onOpenConfiguration: vi.fn(),
  ...overrides
});

describe("DashboardScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue(null as never);
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([] as never);
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([] as never);
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(null as never);
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockResolvedValue([] as never);
  });
  afterEach(cleanup);

  it("loads metrics, derives priorities, formats people and opens module actions", async () => {
    const appointments = [
      appointment("a1", "COMPLETED", 8, "patient-1"),
      appointment("a2", "CANCELLED", 9, "missing"),
      appointment("a3", "SCHEDULED", 10, "patient-1"),
      appointment("a4", "CONFIRMED", 11),
      appointment("a5", "COMPLETED", 12, "patient-1"),
      appointment("a6", "NO_SHOW", 13),
      appointment("a7", "SCHEDULED", 14),
      appointment("a8", "COMPLETED", 15)
    ];
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue(appointments as never);
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([{ staffId: "doctor-1", fullName: "Dra. Ada" }] as never);
    vi.mocked(api.cashSessionsApi.getCurrent).mockResolvedValue(null as never);
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockResolvedValue([
      { amount: "1250" }, { amount: "250" }
    ] as never);
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue({} as never);
    const view = props();

    render(<DashboardScreen {...view} />);

    expect(await screen.findByText("Agenda de hoy")).toBeTruthy();
    await waitFor(() => expect(screen.getByText("2 cobro(s) pendiente(s)")).toBeTruthy());
    expect(screen.getByText("Caja sin abrir")).toBeTruthy();
    expect(screen.getByText("2 cita(s) sin confirmar")).toBeTruthy();
    expect(screen.getAllByText("Ana Díaz Luna").length).toBeGreaterThan(0);
    expect(screen.getByText("Paciente registrado")).toBeTruthy();
    expect(screen.getAllByText(/Dra\. Ada/).length).toBeGreaterThan(0);
    expect(screen.getByText(/Control ·/)).toBeTruthy();
    expect(screen.getByText("No asistió")).toBeTruthy();
    expect(screen.queryByText("Configurar saldos iniciales")).toBeNull();
    expect(api.agendaApi.listByRange).toHaveBeenCalledWith("clinic-1", expect.any(String), expect.any(String));
    expect(api.accountingApi.getOpeningBalances).toHaveBeenCalledWith("clinic-1");

    await userEvent.click(screen.getAllByRole("button", { name: "Ir a caja" })[0]);
    expect(view.onNavigateModule).toHaveBeenCalledWith("caja");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar dashboard" }));
    await waitFor(() => expect(api.agendaApi.listByRange).toHaveBeenCalledTimes(2));
  });

  it("shows stale-data errors, falls back to the supplied cash count and retries", async () => {
    vi.mocked(api.agendaApi.listByRange).mockRejectedValue(new Error("offline"));
    vi.mocked(api.agendaApi.listDoctors).mockRejectedValue(new Error("offline"));
    vi.mocked(api.cashSessionsApi.getCurrent).mockRejectedValue(new Error("offline"));
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockRejectedValue(new Error("offline"));
    vi.mocked(api.accountingApi.getOpeningBalances).mockRejectedValue(new Error("offline"));
    render(<DashboardScreen {...props({ pendingCajaCount: 3 })} />);

    expect(await screen.findByRole("alert")).toBeTruthy();
    expect(screen.getByText("No se pudo cargar la agenda")).toBeTruthy();
    expect(screen.getByText("3 cobro(s) pendiente(s)")).toBeTruthy();
    expect(screen.getByText("Importe no disponible")).toBeTruthy();
    expect(screen.getByText("No se pudo consultar")).toBeTruthy();
    expect(screen.getByText("Configurar saldos iniciales")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Reintentar" }));
    await waitFor(() => expect(api.agendaApi.listByRange).toHaveBeenCalledTimes(2));
  });

  it("renders the no-clinic state without requesting clinic data", () => {
    render(<DashboardScreen {...props({ clinicId: undefined, hasClinic: false, allowedModules: allowed() })} />);

    expect(screen.getByText("Sin clínica activa")).toBeTruthy();
    expect(api.agendaApi.listByRange).not.toHaveBeenCalled();
    expect(api.cashSessionsApi.getCurrent).not.toHaveBeenCalled();
  });
});
