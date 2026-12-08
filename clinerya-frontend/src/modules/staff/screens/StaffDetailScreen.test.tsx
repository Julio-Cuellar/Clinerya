// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { StaffDetailScreen } from "./StaffDetailScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    staffApi: {
      ...actual.staffApi,
      getPermissions: vi.fn(), listAttendance: vi.fn(), listActivities: vi.fn(), listPayrollPeriods: vi.fn(), listPayrollLines: vi.fn()
    }
  };
});

vi.mock("@modules/staff/screens/StaffPermissionsScreen", () => ({
  StaffPermissionsScreen: ({ onBack }: { onBack: () => void }) => <div>
    <h2>Permisos del empleado</h2>
    <button type="button" onClick={onBack}>Volver al detalle</button>
  </div>
}));

const staff = [{ staffId: "staff-1", clinicId: "clinic-1", userId: "user-1", role: "DOCTOR", fullName: "Elena Ruiz", attendsPatients: false, practitioner: false }];
const permissions = { staffId: "staff-1", role: "DOCTOR", permissions: [
  { permission: "VIEW_AGENDA", enabled: true }, { permission: "MANAGE_AGENDA", enabled: false }
] };
const attendance = [
  { id: "attendance-old", clinicId: "clinic-1", staffId: "staff-1", workDate: "2026-11-30", clockInAt: "2026-11-30T09:00:00", clockOutAt: "2026-11-30T17:00:00", status: "CLOSED" },
  { id: "attendance-new", clinicId: "clinic-1", staffId: "staff-1", workDate: "2026-12-03", clockInAt: "2026-12-03T09:00:00", clockOutAt: null, status: "OPEN" }
];
const activities = [
  { id: "activity-old", clinicId: "clinic-1", staffId: "staff-1", type: "SALE", description: "Venta antigua", amount: 80, occurredAt: "2026-11-30T10:00:00" },
  { id: "activity-new", clinicId: "clinic-1", staffId: "staff-1", type: "TREATMENT", description: "Limpieza dental", amount: 1200, occurredAt: "2026-12-03T11:00:00" }
];
const period = { id: "period-1", clinicId: "clinic-1", name: "Noviembre", periodStart: "2026-11-01", periodEnd: "2026-11-30", status: "CLOSED", paymentStatus: "UNPAID", grossAmount: 1000, netAmount: 900, closedAt: null, paidAt: null, paymentAccountId: null, paymentJournalEntryId: null };
const lines = [
  { id: "line-other", clinicId: "clinic-1", payrollPeriodId: "period-1", staffId: "staff-2", baseSalary: 100, commissionAmount: 0, bonusAmount: 0, deductionAmount: 0, grossAmount: 100, netAmount: 100 },
  { id: "line-staff", clinicId: "clinic-1", payrollPeriodId: "period-1", staffId: "staff-1", baseSalary: 1000, commissionAmount: 0, bonusAmount: 0, deductionAmount: 100, grossAmount: 1000, netAmount: 900 }
];

function setSuccessfulApiResponses() {
  vi.mocked(api.staffApi.getPermissions).mockResolvedValue(permissions as never);
  vi.mocked(api.staffApi.listAttendance).mockResolvedValue(attendance as never);
  vi.mocked(api.staffApi.listActivities).mockResolvedValue(activities as never);
  vi.mocked(api.staffApi.listPayrollPeriods).mockResolvedValue([period] as never);
  vi.mocked(api.staffApi.listPayrollLines).mockResolvedValue(lines as never);
}

describe("StaffDetailScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.history.replaceState({}, "", "/personal");
    setSuccessfulApiResponses();
  });
  afterEach(() => cleanup());

  it("loads and sorts the operational summary and filters payroll to the employee", async () => {
    render(<StaffDetailScreen clinicId="clinic-1" staff={staff} staffId="staff-1" staffLoading={false} canManagePermissions onStaffChanged={vi.fn()} onBack={vi.fn()} />);

    expect(await screen.findByRole("heading", { name: "Elena Ruiz" })).toBeTruthy();
    expect(api.staffApi.getPermissions).toHaveBeenCalledWith("clinic-1", "staff-1");
    expect(api.staffApi.listAttendance).toHaveBeenCalledWith("clinic-1", { staffId: "staff-1" });
    expect(api.staffApi.listActivities).toHaveBeenCalledWith("clinic-1", { staffId: "staff-1" });
    expect(api.staffApi.listPayrollLines).toHaveBeenCalledWith("clinic-1", "period-1");
    expect(screen.getByText("VIEW AGENDA")).toBeTruthy();
    expect(screen.getByText(/900.*netos/)).toBeTruthy();
    const activityRows = screen.getAllByText(/Limpieza dental|Venta antigua/);
    expect(activityRows[0].textContent).toContain("Limpieza dental");
    expect(screen.getByText("Jornada abierta")).toBeTruthy();
  });

  it("supports opening permissions by keyboard and returning to the detail", async () => {
    render(<StaffDetailScreen clinicId="clinic-1" staff={staff} staffId="staff-1" staffLoading={false} canManagePermissions onStaffChanged={vi.fn()} onBack={vi.fn()} />);
    const accessCard = await screen.findByRole("button", { name: /Accesos efectivos/ });
    fireEvent.keyDown(accessCard, { key: "Enter" });
    expect(await screen.findByRole("heading", { name: "Permisos del empleado" })).toBeTruthy();
    expect(window.location.pathname).toBe("/personal/staff-1/permisos");
    await userEvent.click(screen.getByRole("button", { name: "Volver al detalle" }));
    expect(await screen.findByRole("heading", { name: "Elena Ruiz" })).toBeTruthy();
    expect(window.location.pathname).toBe("/personal/staff-1");
  });

  it("shows the loading and missing employee states with a back action", async () => {
    const onBack = vi.fn();
    const { rerender } = render(<StaffDetailScreen clinicId="clinic-1" staff={[]} staffId="staff-1" staffLoading canManagePermissions onStaffChanged={vi.fn()} onBack={onBack} />);
    expect(screen.getByRole("heading", { name: "Cargando empleado..." })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Volver al directorio" }));
    expect(onBack).toHaveBeenCalledTimes(1);
    rerender(<StaffDetailScreen clinicId="clinic-1" staff={[]} staffId="staff-1" staffLoading={false} canManagePermissions onStaffChanged={vi.fn()} onBack={onBack} />);
    expect(screen.getByRole("heading", { name: "Empleado no encontrado" })).toBeTruthy();
  });

  it("reports a backend read failure and renders the empty-state summaries", async () => {
    vi.mocked(api.staffApi.listAttendance).mockRejectedValue(new Error("sin conexión"));
    render(<StaffDetailScreen clinicId="clinic-1" staff={staff} staffId="staff-1" staffLoading={false} canManagePermissions onStaffChanged={vi.fn()} onBack={vi.fn()} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(screen.getByText("No tiene accesos habilitados.")).toBeTruthy();
    expect(screen.getByText("Aun no hay una linea de nomina para este empleado.")).toBeTruthy();
    expect(screen.getByText("No hay actividad registrada para este empleado.")).toBeTruthy();
    expect(screen.getByText("No hay registros de asistencia para este empleado.")).toBeTruthy();
    await waitFor(() => expect(api.staffApi.getPermissions).toHaveBeenCalledTimes(1));
  });
});
