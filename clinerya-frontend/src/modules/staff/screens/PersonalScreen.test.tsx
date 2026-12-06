// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { PersonalScreen } from "./PersonalScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    collaborationApi: {
      ...actual.collaborationApi,
      listByClinic: vi.fn(), listMine: vi.fn(), revoke: vi.fn(), accept: vi.fn(), reject: vi.fn()
    },
    staffApi: {
      ...actual.staffApi,
      list: vi.fn(), listInvitations: vi.fn(), getPermissions: vi.fn(), listAttendance: vi.fn(), listActivities: vi.fn(),
      clockIn: vi.fn(), clockOut: vi.fn(), recordActivity: vi.fn(), remove: vi.fn(), update: vi.fn(), updatePermissions: vi.fn()
    }
  };
});

vi.mock("@modules/records/components/PatientHistoryPanel", () => ({
  PatientHistoryPanel: ({ patient, historyReadOnly, onChangePatient }: { patient: { firstName: string; lastNamePaterno: string }; historyReadOnly: boolean; onChangePatient: () => void }) => <div>
    <h2>Expediente de {patient.firstName} {patient.lastNamePaterno}</h2>
    <span>{historyReadOnly ? "Solo lectura" : "Editable"}</span>
    <button type="button" onClick={onChangePatient}>Cerrar expediente</button>
  </div>
}));
vi.mock("@modules/staff/components/payroll/PayrollPanel", () => ({ PayrollPanel: () => <h2>Panel de nómina</h2> }));
vi.mock("@modules/staff/screens/StaffDetailScreen", () => ({
  StaffDetailScreen: ({ onBack }: { onBack: () => void }) => <div><h2>Detalle simulado</h2><button onClick={onBack}>Volver de detalle</button></div>
}));
vi.mock("@modules/staff/screens/StaffOnboardingScreen", () => ({
  StaffOnboardingScreen: ({ onBack, onSaved }: { onBack: () => void; onSaved: () => void }) => <div>
    <h2>Alta simulada</h2><button onClick={onBack}>Cancelar alta</button><button onClick={onSaved}>Guardar alta</button>
  </div>
}));

const employee = { staffId: "staff-1", clinicId: "clinic-1", userId: "user-1", role: "DOCTOR", fullName: "Elena Ruiz" };
const staff = [employee, { staffId: "staff-2", clinicId: "clinic-1", userId: "user-2", role: "ASSISTANT", fullName: "Mario Solís" }];
const permissions = { staffId: "staff-1", role: "DOCTOR", permissions: [
  { permission: "MANAGE_STAFF", overrideState: "INHERIT", enabled: true },
  { permission: "MANAGE_STAFF_PERMISSIONS", overrideState: "INHERIT", enabled: true },
  { permission: "MANAGE_PAYROLL", overrideState: "INHERIT", enabled: true }
] };
const receivedGrant = { id: "grant-in", patientId: "patient-in", sourceClinicId: "clinic-other", patientName: "Luis Pérez", invitedEmail: "elena@example.com", accessLevel: "READ_ONLY", status: "PENDING", createdAt: "2026-12-01T10:00:00" };
const grantedGrant = { id: "grant-out", patientId: "patient-out", sourceClinicId: "clinic-1", patientName: "Ana Díaz Luna", invitedEmail: "doctor@example.com", accessLevel: "FULL", status: "ACCEPTED", externalUserId: "external-1", invitedByStaffId: "staff-1", createdAt: "2026-12-01T10:00:00" };

function setupData() {
  vi.mocked(api.collaborationApi.listByClinic).mockResolvedValue([]);
  vi.mocked(api.collaborationApi.listMine).mockResolvedValue([]);
  vi.mocked(api.staffApi.list).mockResolvedValue(staff as never);
  vi.mocked(api.staffApi.listInvitations).mockResolvedValue([]);
  vi.mocked(api.staffApi.getPermissions).mockResolvedValue(permissions as never);
  vi.mocked(api.staffApi.listAttendance).mockResolvedValue([]);
  vi.mocked(api.staffApi.listActivities).mockResolvedValue([]);
  vi.mocked(api.staffApi.clockIn).mockResolvedValue({} as never);
  vi.mocked(api.staffApi.clockOut).mockResolvedValue({} as never);
  vi.mocked(api.staffApi.recordActivity).mockResolvedValue({} as never);
  vi.mocked(api.staffApi.remove).mockResolvedValue({} as never);
  vi.mocked(api.staffApi.update).mockResolvedValue(employee as never);
  vi.mocked(api.staffApi.updatePermissions).mockResolvedValue(permissions as never);
  vi.mocked(api.collaborationApi.accept).mockResolvedValue({} as never);
  vi.mocked(api.collaborationApi.reject).mockResolvedValue({} as never);
  vi.mocked(api.collaborationApi.revoke).mockResolvedValue({} as never);
}

describe("PersonalScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.history.replaceState({}, "", "/personal");
    setupData();
  });
  afterEach(() => cleanup());

  it("loads the directory and navigates through onboarding and staff detail", async () => {
    vi.mocked(api.staffApi.listInvitations).mockResolvedValue([{
      invitationId: "invite-1", clinicId: "clinic-1", email: "new@example.com", role: "DOCTOR", token: "token", used: false, expiresAt: "2026-12-10"
    }] as never);
    render(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    expect(await screen.findByText("Elena Ruiz")).toBeTruthy();
    expect(screen.getByText("new@example.com")).toBeTruthy();
    expect(api.collaborationApi.listByClinic).toHaveBeenCalledWith("clinic-1");
    expect(api.collaborationApi.listMine).toHaveBeenCalled();

    await userEvent.click(await screen.findByRole("button", { name: "Agregar personal" }));
    expect(await screen.findByRole("heading", { name: "Alta simulada" })).toBeTruthy();
    expect(window.location.pathname).toBe("/personal/nuevo");
    await userEvent.click(screen.getByRole("button", { name: "Guardar alta" }));
    expect(await screen.findByText("Miembro del personal agregado exitosamente.")).toBeTruthy();
    expect(window.location.pathname).toBe("/personal");

    await userEvent.click(screen.getByRole("button", { name: /Mario Solís/ }));
    expect(await screen.findByRole("heading", { name: "Detalle simulado" })).toBeTruthy();
    expect(window.location.pathname).toBe("/personal/staff-2");
    await userEvent.click(screen.getByRole("button", { name: "Volver de detalle" }));
    expect(await screen.findByRole("heading", { name: "Personal de mi clínica" })).toBeTruthy();
  });

  it("edits a member role and permissions, then removes the member after confirmation", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    await screen.findByText("Elena Ruiz");
    await userEvent.click((await screen.findAllByTitle("Editar rol"))[1]);
    expect(await screen.findByRole("heading", { name: "Modificar rol de personal" })).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Nuevo Rol"), "ACCOUNTANT");
    await userEvent.selectOptions(screen.getAllByDisplayValue("Heredar del rol")[0], "GRANTED");
    await userEvent.click(screen.getByRole("button", { name: "Guardar cambios" }));
    await waitFor(() => expect(api.staffApi.update).toHaveBeenCalledWith("clinic-1", "staff-2", { role: "ACCOUNTANT" }));
    expect(api.staffApi.updatePermissions).toHaveBeenCalledWith("clinic-1", "staff-2", [{ permission: "MANAGE_STAFF", state: "GRANTED" }, { permission: "MANAGE_STAFF_PERMISSIONS", state: "INHERIT" }, { permission: "MANAGE_PAYROLL", state: "INHERIT" }]);
    expect(await screen.findByText("Rol de miembro del personal modificado exitosamente.")).toBeTruthy();

    await userEvent.click((await screen.findAllByTitle("Eliminar del personal"))[1]);
    await waitFor(() => expect(api.staffApi.remove).toHaveBeenCalledWith("clinic-1", "staff-2"));
    expect(window.confirm).toHaveBeenCalled();
  });

  it("records the current employee attendance and operational activity", async () => {
    vi.mocked(api.staffApi.listAttendance).mockResolvedValue([{
      id: "attendance-1", clinicId: "clinic-1", staffId: "staff-1", workDate: "2026-12-03", clockInAt: "2026-12-03T09:00:00", clockOutAt: null, status: "OPEN"
    }] as never);
    render(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    await screen.findByText("Elena Ruiz");

    await userEvent.click(screen.getByRole("button", { name: "Asistencia" }));
    expect(await screen.findByRole("heading", { name: "Asistencia del personal" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Entrada" }).hasAttribute("disabled")).toBe(true);
    await userEvent.click(screen.getByRole("button", { name: "Salida" }));
    await waitFor(() => expect(api.staffApi.clockOut).toHaveBeenCalledWith("clinic-1", "attendance-1", {}));
    expect(await screen.findByText("Salida registrada correctamente.")).toBeTruthy();

    await userEvent.click(screen.getByRole("button", { name: "Actividad" }));
    expect(await screen.findByRole("heading", { name: "Actividad y productividad" })).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Tipo"), "PROCEDURE");
    await userEvent.type(screen.getByPlaceholderText("0.00"), "450.5");
    await userEvent.type(screen.getByPlaceholderText("ticket, tratamiento, visita"), "visita");
    await userEvent.type(screen.getByPlaceholderText("Detalle operativo de la actividad"), "Ajuste de prótesis");
    await userEvent.click(screen.getByRole("button", { name: "Registrar actividad" }));
    await waitFor(() => expect(api.staffApi.recordActivity).toHaveBeenCalledWith("clinic-1", {
      staffId: "staff-1", type: "PROCEDURE", amount: 450.5, referenceType: "visita", description: "Ajuste de prótesis"
    }));
  });

  it("accepts and rejects incoming access invitations and opens read-only shared records", async () => {
    vi.mocked(api.collaborationApi.listMine).mockResolvedValue([receivedGrant, { ...receivedGrant, id: "grant-accepted", patientId: "patient-read", patientName: "Sofía Mora", status: "ACCEPTED" }] as never);
    vi.mocked(api.collaborationApi.listByClinic).mockResolvedValue([grantedGrant] as never);
    render(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    await screen.findByText("Luis Pérez");
    await userEvent.click(screen.getByRole("button", { name: "Aceptar" }));
    await waitFor(() => expect(api.collaborationApi.accept).toHaveBeenCalledWith("grant-in"));
    expect(await screen.findByText("Invitación aceptada.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Ver expediente" }));
    expect(await screen.findByRole("heading", { name: "Expediente de Sofía Mora" })).toBeTruthy();
    expect(screen.getAllByText("Solo lectura").length).toBeGreaterThan(0);
    await userEvent.click(screen.getByRole("button", { name: "Cerrar expediente" }));
    expect(screen.queryByRole("heading", { name: "Expediente de Sofía Mora" })).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Rechazar" }));
    await waitFor(() => expect(api.collaborationApi.reject).toHaveBeenCalledWith("grant-in"));
  });

  it("renders clinic-required and empty states, and reports directory read failures", async () => {
    const { rerender } = render(<PersonalScreen userId="user-1" hasClinic={false} />);
    expect(screen.getByText("Completa los datos de tu clínica")).toBeTruthy();
    rerender(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    expect(await screen.findByText("Elena Ruiz")).toBeTruthy();
    await userEvent.click(await screen.findByRole("button", { name: "Nomina" }));
    expect(await screen.findByRole("heading", { name: "Panel de nómina" })).toBeTruthy();
    rerender(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic={false} />);
    cleanup();
    vi.mocked(api.staffApi.list).mockRejectedValue(new Error("offline"));
    const { rerender: rerenderAgain } = render(<PersonalScreen userId="user-1" clinicId="clinic-1" hasClinic />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    rerenderAgain(<PersonalScreen userId="user-1" hasClinic={false} />);
  });
});
