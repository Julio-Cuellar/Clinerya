// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { ConsultoriosScreen } from "./ConsultoriosScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    clinicRoomsApi: {
      ...actual.clinicRoomsApi,
      getRooms: vi.fn(), createRoom: vi.fn(), deactivateRoom: vi.fn(), activateRoom: vi.fn(),
      listAssignedStaff: vi.fn(), assignStaff: vi.fn(), unassignStaff: vi.fn()
    },
    staffApi: { ...actual.staffApi, list: vi.fn() }
  };
});

const room = (id: string, active = true) => ({
  id, clinicId: "clinic-1", name: `Consultorio ${id}`, code: id.toUpperCase(), description: "Atención general",
  colorHex: "#123456", active, createdAt: "2026-06-01T10:00:00Z", updatedAt: "2026-06-02T10:00:00Z"
}) as never;
const doctor = (staffId: string, fullName: string) => ({ staffId, fullName, role: "DOCTOR", practitioner: true }) as never;
const assignment = (id: string, staffId: string) => ({ id, staffId, clinicId: "clinic-1", roomId: "room-1" }) as never;

describe("ConsultoriosScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.clinicRoomsApi.getRooms).mockResolvedValue([room("room-1")] as never);
    vi.mocked(api.staffApi.list).mockResolvedValue([doctor("doctor-1", "Dra. Una"), doctor("doctor-2", "Dr. Dos")] as never);
    vi.mocked(api.clinicRoomsApi.listAssignedStaff).mockResolvedValue([assignment("assignment-1", "doctor-1")] as never);
    vi.mocked(api.clinicRoomsApi.createRoom).mockResolvedValue(room("room-new") as never);
    vi.mocked(api.clinicRoomsApi.assignStaff).mockResolvedValue(assignment("assignment-2", "doctor-2") as never);
    vi.mocked(api.clinicRoomsApi.unassignStaff).mockResolvedValue(undefined);
    vi.mocked(api.clinicRoomsApi.deactivateRoom).mockResolvedValue(undefined);
    vi.mocked(api.clinicRoomsApi.activateRoom).mockResolvedValue(undefined);
  });
  afterEach(cleanup);

  it("loads room and staff assignments, assigns and removes doctors, and toggles room status", async () => {
    vi.mocked(api.clinicRoomsApi.listAssignedStaff)
      .mockResolvedValueOnce([assignment("assignment-1", "doctor-1")] as never)
      .mockResolvedValueOnce([assignment("assignment-1", "doctor-1"), assignment("assignment-2", "doctor-2")] as never)
      .mockResolvedValueOnce([assignment("assignment-2", "doctor-2")] as never);

    render(<ConsultoriosScreen clinicId="clinic-1" hasClinic />);
    expect(await screen.findByRole("heading", { name: "Consultorio room-1" })).toBeTruthy();
    expect(screen.getByText("Dra. Una")).toBeTruthy();
    expect(api.clinicRoomsApi.getRooms).toHaveBeenCalledWith("clinic-1");
    expect(api.staffApi.list).toHaveBeenCalledWith("clinic-1");

    await userEvent.selectOptions(screen.getByRole("combobox"), "doctor-2");
    await userEvent.click(screen.getByRole("button", { name: "Asignar medico" }));
    await waitFor(() => expect(api.clinicRoomsApi.assignStaff).toHaveBeenCalledWith("clinic-1", "room-1", "doctor-2"));
    await userEvent.click(screen.getByRole("button", { name: "Retirar a Dra. Una" }));
    await waitFor(() => expect(api.clinicRoomsApi.unassignStaff).toHaveBeenCalledWith("clinic-1", "room-1", "doctor-1"));
    await userEvent.click(screen.getByRole("button", { name: "Desactivar consultorio" }));
    await waitFor(() => expect(api.clinicRoomsApi.deactivateRoom).toHaveBeenCalledWith("clinic-1", "room-1"));
  });

  it("creates a room with normalized optional fields and shows a success message", async () => {
    vi.mocked(api.clinicRoomsApi.getRooms).mockResolvedValueOnce([] as never).mockResolvedValueOnce([room("room-new")] as never);
    vi.mocked(api.clinicRoomsApi.listAssignedStaff).mockResolvedValue([] as never);
    vi.mocked(api.clinicRoomsApi.createRoom).mockResolvedValue(room("room-new") as never);
    render(<ConsultoriosScreen clinicId="clinic-1" hasClinic />);

    await userEvent.type(screen.getByLabelText("Nombre"), "  Sala nueva  ");
    await userEvent.type(screen.getByLabelText("Código interno"), "  SN-1  ");
    await userEvent.type(screen.getByLabelText("Descripción"), "  General  ");
    fireEvent.change(screen.getByLabelText("Color en agenda"), { target: { value: "#ff0000" } });
    await userEvent.click(screen.getByRole("button", { name: "Crear consultorio" }));

    await waitFor(() => expect(api.clinicRoomsApi.createRoom).toHaveBeenCalledWith("clinic-1", {
      name: "Sala nueva", code: "SN-1", description: "General", colorHex: "#ff0000"
    }));
    expect(await screen.findByText("Consultorio creado y asignado a la clínica activa.")).toBeTruthy();
  });

  it("renders empty-clinic and load-error states", async () => {
    const { rerender } = render(<ConsultoriosScreen hasClinic={false} />);
    expect(screen.getByText("No hay una clínica activa para administrar consultorios.")).toBeTruthy();
    expect(api.clinicRoomsApi.getRooms).not.toHaveBeenCalled();

    vi.mocked(api.clinicRoomsApi.getRooms).mockRejectedValueOnce(new Error("offline"));
    rerender(<ConsultoriosScreen clinicId="clinic-1" hasClinic />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(screen.getByText("Todavía no hay consultorios registrados.")).toBeTruthy();
  });
});
