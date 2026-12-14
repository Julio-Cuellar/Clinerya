// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { StaffPermissionsScreen } from "./StaffPermissionsScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, staffApi: { ...actual.staffApi, getPermissions: vi.fn(), updatePermissions: vi.fn() } };
});

const employee = { staffId: "staff-1", clinicId: "clinic-1", userId: "user-1", role: "DOCTOR", fullName: "Elena Ruiz", attendsPatients: false, practitioner: false };
const summary = { staffId: "staff-1", role: "DOCTOR", permissions: [
  { permission: "VIEW_DASHBOARD", overrideState: "INHERIT", enabled: true },
  { permission: "MANAGE_AGENDA", overrideState: "INHERIT", enabled: false },
  { permission: "VIEW_AGENDA", overrideState: "INHERIT", enabled: false }
] };

describe("StaffPermissionsScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.staffApi.getPermissions).mockResolvedValue(summary as never);
    vi.mocked(api.staffApi.updatePermissions).mockResolvedValue(summary as never);
  });
  afterEach(() => cleanup());

  it("loads permissions by module, updates an override and saves it", async () => {
    render(<StaffPermissionsScreen clinicId="clinic-1" employee={employee} staffLoading={false} onBack={vi.fn()} />);
    expect(await screen.findByRole("heading", { name: "Permisos del empleado" })).toBeTruthy();
    expect(api.staffApi.getPermissions).toHaveBeenCalledWith("clinic-1", "staff-1");
    expect(screen.getByText("Ver dashboard")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Agenda/ }));
    expect(screen.getByRole("heading", { name: "Agenda" })).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Estado de Gestionar agenda"), "GRANTED");
    await userEvent.click(screen.getByRole("button", { name: "Guardar permisos" }));
    await waitFor(() => expect(api.staffApi.updatePermissions).toHaveBeenCalledWith("clinic-1", "staff-1", [
      { permission: "VIEW_DASHBOARD", state: "INHERIT" },
      { permission: "MANAGE_AGENDA", state: "GRANTED" },
      { permission: "VIEW_AGENDA", state: "INHERIT" }
    ]));
    expect(await screen.findByText("Permisos actualizados correctamente.")).toBeTruthy();
  });

  it("protects administrator permissions and shows missing/loading employee states", async () => {
    const onBack = vi.fn();
    const admin = { ...employee, role: "ADMIN" };
    render(<StaffPermissionsScreen clinicId="clinic-1" employee={admin} staffLoading={false} onBack={onBack} />);
    expect(await screen.findByText("Superadministrador protegido")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Guardar permisos" }).hasAttribute("disabled")).toBe(true);
    await userEvent.click(screen.getByRole("button", { name: "Volver al detalle" }));
    expect(onBack).toHaveBeenCalledTimes(1);
    const { rerender } = render(<StaffPermissionsScreen clinicId="clinic-1" staffLoading employee={undefined} onBack={onBack} />);
    expect(screen.getByText("Cargando empleado...")).toBeTruthy();
    rerender(<StaffPermissionsScreen clinicId="clinic-1" staffLoading={false} employee={undefined} onBack={onBack} />);
    expect(screen.getByText("No se encontro el empleado seleccionado.")).toBeTruthy();
  });

  it("shows the permission read error and ignores save while no summary is loaded", async () => {
    vi.mocked(api.staffApi.getPermissions).mockRejectedValue(new Error("offline"));
    render(<StaffPermissionsScreen clinicId="clinic-1" employee={employee} staffLoading={false} onBack={vi.fn()} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar permisos" }));
    expect(api.staffApi.updatePermissions).not.toHaveBeenCalled();
  });
});
