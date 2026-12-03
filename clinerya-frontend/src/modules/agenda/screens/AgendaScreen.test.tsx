// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { AgendaScreen } from "./AgendaScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  const fn = () => vi.fn();
  return {
    ...actual,
    agendaApi: { ...actual.agendaApi, listDoctors: fn(), listByRange: fn(), listRoomBlocks: fn(), listWithoutPatient: fn(), createRoomBlock: fn() },
    clinicRoomsApi: { ...actual.clinicRoomsApi, getRooms: fn(), createRoom: fn() },
    clinicScheduleApi: { ...actual.clinicScheduleApi, get: fn(), update: fn() },
    waitingListApi: { ...actual.waitingListApi, getWaitingList: fn(), addToWaitingList: fn(), updateStatus: fn() }
  };
});

const room = { id: "room-1", name: "Consultorio 1", code: "C1", colorHex: "#2563eb", active: true };
const patient = { id: "p1", clinicId: "c1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", phone: "5551234567" };

describe("AgendaScreen views and clinic configuration modals", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([]);
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([]);
    vi.mocked(api.agendaApi.listRoomBlocks).mockResolvedValue([]);
    vi.mocked(api.agendaApi.listWithoutPatient).mockResolvedValue([]);
    vi.mocked(api.clinicRoomsApi.getRooms).mockResolvedValue([room] as never);
    vi.mocked(api.clinicScheduleApi.get).mockResolvedValue([]);
    vi.mocked(api.waitingListApi.getWaitingList).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("renders agenda and switches list, week and board views", async () => {
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);
    expect(await screen.findByRole("button", { name: "Vista de lista" })).toBeTruthy();
    expect(api.agendaApi.listDoctors).toHaveBeenCalledWith("c1");
    expect(api.clinicRoomsApi.getRooms).toHaveBeenCalledWith("c1", true);
    expect(api.agendaApi.listByRange).toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Vista de semana" }));
    expect(await screen.findByRole("button", { name: "Vista de semana" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Vista de tablero semanal" }));
    expect(await screen.findByRole("button", { name: "Vista de tablero semanal" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Vista de lista" }));
    await userEvent.click(screen.getByRole("button", { name: "Día anterior" }));
    await userEvent.click(screen.getByRole("button", { name: "Hoy" }));
  });

  it("loads, edits and saves the weekly clinic schedule", async () => {
    vi.mocked(api.clinicScheduleApi.update).mockResolvedValue([] as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[]} />);
    await userEvent.click(await screen.findByRole("button", { name: "Horario" }));
    expect(await screen.findByRole("heading", { name: "Horario de atención" })).toBeTruthy();
    const monday = screen.getByLabelText("Lunes") as HTMLInputElement;
    await userEvent.click(monday);
    const timeInputs = screen.getAllByDisplayValue("").filter((input) => input.getAttribute("type") === "time");
    fireEvent.change(timeInputs[0], { target: { value: "09:00" } });
    fireEvent.change(timeInputs[1], { target: { value: "17:00" } });
    await userEvent.click(screen.getByRole("button", { name: "Guardar horario" }));
    await waitFor(() => expect(api.clinicScheduleApi.update).toHaveBeenCalledWith("c1", expect.arrayContaining([expect.objectContaining({ dayOfWeek: "MONDAY", open: true, startTime: "09:00:00", endTime: "17:00:00" })])));
  });

  it("manages rooms, creates a room block and adds a patient to the waiting list", async () => {
    vi.mocked(api.clinicRoomsApi.createRoom).mockResolvedValue(room as never);
    vi.mocked(api.agendaApi.createRoomBlock).mockResolvedValue({} as never);
    vi.mocked(api.waitingListApi.addToWaitingList).mockResolvedValue({} as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByRole("button", { name: "Consultorios / Sillones" }));
    expect(await screen.findByRole("heading", { name: "Gestión de Consultorios / Sillones" })).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Nombre del Consultorio/Sillón"), "Consultorio 2");
    await userEvent.click(screen.getByRole("button", { name: "Agregar Consultorio" }));
    await waitFor(() => expect(api.clinicRoomsApi.createRoom).toHaveBeenCalled());

    fireEvent.click(document.querySelector(".modal-overlay")!);
    await userEvent.click(screen.getByRole("button", { name: "Bloqueos" }));
    expect(await screen.findByRole("heading", { name: "Bloqueos de consultorios" })).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Motivo"), "Mantenimiento preventivo");
    await userEvent.click(screen.getByRole("button", { name: "Bloquear consultorio" }));
    await waitFor(() => expect(api.agendaApi.createRoomBlock).toHaveBeenCalledWith("c1", expect.objectContaining({ roomId: "room-1", reason: "Mantenimiento preventivo" })));

    fireEvent.click(document.querySelector(".modal-overlay")!);
    await userEvent.click(screen.getByRole("button", { name: "Lista de Espera" }));
    expect(await screen.findByRole("heading", { name: "Lista de Espera / Sobreturnos" })).toBeTruthy();
    await userEvent.click(screen.getByPlaceholderText("Buscar paciente por nombre..."));
    await userEvent.click(screen.getByText("Ana Díaz Luna"));
    await userEvent.type(screen.getByLabelText("Notas / Preferencia de horario"), "Primera visita");
    await userEvent.click(screen.getByRole("button", { name: "Añadir a Lista de Espera" }));
    await waitFor(() => expect(api.waitingListApi.addToWaitingList).toHaveBeenCalledWith("c1", expect.objectContaining({ patientId: "p1", notes: "Primera visita" })));
  });

  it("opens the inbox and renders the clinic required state without an active clinic", async () => {
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);
    await userEvent.click(await screen.findByRole("button", { name: "Inbox" }));
    expect(await screen.findByRole("heading", { name: "Inbox de Citas sin Paciente" })).toBeTruthy();
    expect(api.agendaApi.listWithoutPatient).toHaveBeenCalledWith("c1");
    cleanup();
    render(<AgendaScreen hasClinic={false} patients={[]} />);
    expect(screen.getByText("Selecciona o crea una clínica para gestionar la agenda de citas.")).toBeTruthy();
  });
});
