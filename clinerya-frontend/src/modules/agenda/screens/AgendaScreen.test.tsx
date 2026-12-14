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
    agendaApi: {
      ...actual.agendaApi,
      listDoctors: fn(), listByRange: fn(), listRoomBlocks: fn(), listWithoutPatient: fn(), createRoomBlock: fn(),
      create: fn(), createSeries: fn(), assignPatient: fn(), transitionStatus: fn(), deleteAppointment: fn()
    },
    clinicRoomsApi: { ...actual.clinicRoomsApi, getRooms: fn(), createRoom: fn() },
    clinicScheduleApi: { ...actual.clinicScheduleApi, get: fn(), update: fn() },
    waitingListApi: { ...actual.waitingListApi, getWaitingList: fn(), addToWaitingList: fn(), updateStatus: fn() },
    materialsApi: { ...actual.materialsApi, list: fn() },
    visitsApi: { ...actual.visitsApi, create: fn(), createGeneral: fn() },
    quotationsApi: { ...actual.quotationsApi, get: fn() }
  };
});

const room = { id: "room-1", name: "Consultorio 1", code: "C1", colorHex: "#2563eb", active: true };
const patient = { id: "p1", clinicId: "c1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", phone: "5551234567" };
const doctor = { staffId: "d1", fullName: "Dra. Elena Ruiz" };
const unassignedAppointment = {
  id: "appt-1", clinicId: "c1", doctorStaffId: "d1", scheduledStart: "2026-12-10T10:00:00",
  scheduledEnd: "2026-12-10T10:30:00", reason: "Consulta importada", status: "SCHEDULED",
  createdAt: "2026-12-01T00:00:00", updatedAt: "2026-12-01T00:00:00"
};
const appointmentForToday = (status: "SCHEDULED" | "CONFIRMED" = "SCHEDULED") => {
  const start = new Date();
  start.setHours(10, 0, 0, 0);
  return {
    id: "appt-today", clinicId: "c1", patientId: "p1", doctorStaffId: "d1", roomId: "room-1",
    scheduledStart: `${start.getFullYear()}-${String(start.getMonth() + 1).padStart(2, "0")}-${String(start.getDate()).padStart(2, "0")}T10:00:00`,
    scheduledEnd: `${start.getFullYear()}-${String(start.getMonth() + 1).padStart(2, "0")}-${String(start.getDate()).padStart(2, "0")}T10:30:00`,
    reason: "Revisión de seguimiento", status,
    createdAt: start.toISOString(), updatedAt: start.toISOString()
  };
};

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

  it("creates an appointment with the selected patient, room and duration", async () => {
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([doctor]);
    vi.mocked(api.agendaApi.create).mockResolvedValue({} as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByRole("button", { name: "Nueva cita" }));
    expect(await screen.findByRole("heading", { name: "Nueva cita" })).toBeTruthy();
    await userEvent.click(screen.getByPlaceholderText("Buscar paciente por nombre..."));
    await userEvent.click(screen.getByText("Ana Díaz Luna"));
    await userEvent.selectOptions(screen.getByLabelText("Consultorio / Sillón"), "room-1");
    await userEvent.type(screen.getByLabelText("Motivo"), "Revisión de seguimiento");
    await userEvent.type(screen.getByLabelText("Notas"), "Traer radiografía");
    await userEvent.click(screen.getByRole("button", { name: "45 min" }));
    await userEvent.click(screen.getByRole("button", { name: "Agendar cita" }));

    await waitFor(() => expect(api.agendaApi.create).toHaveBeenCalledWith("c1", expect.objectContaining({
      patientId: "p1", doctorStaffId: "d1", roomId: "room-1", reason: "Revisión de seguimiento", notes: "Traer radiografía",
      scheduledStart: expect.stringMatching(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:00$/),
      scheduledEnd: expect.stringMatching(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:00$/)
    })));
  });

  it("creates a weekly appointment series with a custom session count", async () => {
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([doctor]);
    vi.mocked(api.agendaApi.createSeries).mockResolvedValue([] as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[]} />);

    await userEvent.click(await screen.findByRole("button", { name: "Nueva cita" }));
    await userEvent.type(screen.getByLabelText("Motivo"), "Tratamiento periodontal");
    await userEvent.click(screen.getByRole("checkbox", { name: /Cita recurrente/ }));
    await userEvent.selectOptions(screen.getByLabelText("Frecuencia"), "BIWEEKLY");
    const count = screen.getByLabelText("Número de sesiones");
    fireEvent.change(count, { target: { value: "3" } });
    await userEvent.click(screen.getByRole("button", { name: /Agendar serie/ }));

    await waitFor(() => expect(api.agendaApi.createSeries).toHaveBeenCalledWith("c1", expect.objectContaining({
      doctorStaffId: "d1", frequency: "BIWEEKLY", repeatCount: 3, reason: "Tratamiento periodontal",
      firstScheduledStart: expect.stringMatching(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:00$/),
      firstScheduledEnd: expect.stringMatching(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:00$/)
    })));
  });

  it("confirms a scheduled appointment and records an optional cancellation reason", async () => {
    const appointment = appointmentForToday();
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "CONFIRMED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByText(/Revisión de seguimiento/));
    expect(screen.getByRole("heading", { name: "Detalle de la cita" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-today", "CONFIRMED", undefined));

    await userEvent.click(screen.getByRole("button", { name: "Cancelar cita" }));
    await userEvent.type(screen.getByPlaceholderText("Paciente solicitó cambio, inasistencia, imprevisto..."), "Cambio de horario");
    await userEvent.click(screen.getByRole("button", { name: "Confirmar cancelación" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenLastCalledWith("c1", "appt-today", "CANCELLED", "Cambio de horario"));
  });

  it("CLINYA-90: confirma primero una cita programada antes de completarla (sin salto SCHEDULED a COMPLETED)", async () => {
    const appointment = { ...appointmentForToday(), patientId: undefined };
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "COMPLETED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[]} />);

    await userEvent.click(await screen.findByText("Paciente no registrado"));
    await userEvent.click(screen.getByRole("button", { name: "Marcar completada" }));

    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledTimes(2));
    expect(vi.mocked(api.agendaApi.transitionStatus).mock.calls.map((call) => call[2])).toEqual(["CONFIRMED", "COMPLETED"]);
  });

  it("completes an appointment without a patient immediately and supports keeping it on delete confirmation", async () => {
    const appointment = { ...appointmentForToday(), patientId: undefined };
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "COMPLETED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[]} />);

    await userEvent.click(await screen.findByText("Paciente no registrado"));
    await userEvent.click(screen.getByRole("button", { name: "Marcar completada" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-today", "COMPLETED", undefined));

    await userEvent.click(screen.getByRole("button", { name: "Eliminar cita" }));
    expect(screen.getByText(/¿Eliminar la cita definitivamente/)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "No, mantener" }));
    expect(screen.queryByText(/¿Eliminar la cita definitivamente/)).toBeNull();
    expect(api.agendaApi.deleteAppointment).not.toHaveBeenCalled();
  });

  it("validates and registers actual material usage before completing a general visit", async () => {
    const appointment = { ...appointmentForToday(), reason: "Urgencia" };
    const material = { id: "mat-1", name: "Guantes", currentStock: 12 };
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.materialsApi.list).mockResolvedValue([material] as never);
    vi.mocked(api.visitsApi.createGeneral).mockResolvedValue({} as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "COMPLETED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByText(/Urgencia/));
    await userEvent.click(screen.getByRole("button", { name: "Marcar completada" }));
    expect(await screen.findByRole("heading", { name: "Confirmar materiales usados" })).toBeTruthy();
    await userEvent.selectOptions(screen.getAllByRole("combobox").at(-1)!, "mat-1");
    expect(screen.getByText("Guantes")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Personalizado" }));
    const quantities = screen.getAllByRole("spinbutton");
    fireEvent.change(quantities[1], { target: { value: "0" } });
    await userEvent.click(screen.getByRole("button", { name: "Confirmar y completar" }));
    expect(await screen.findByText("La cantidad de 'Material personalizado' debe ser un número mayor a cero.")).toBeTruthy();
    expect(api.visitsApi.createGeneral).not.toHaveBeenCalled();

    fireEvent.change(screen.getAllByRole("spinbutton")[1], { target: { value: "2.5" } });
    await userEvent.click(screen.getByRole("button", { name: "Confirmar y completar" }));
    await waitFor(() => expect(api.visitsApi.createGeneral).toHaveBeenCalledWith("p1", expect.objectContaining({
      clinicId: "c1", visitDate: appointment.scheduledStart.slice(0, 10),
      items: [{ materialsUsed: [
        { materialId: "mat-1", materialName: "Guantes", actualQuantity: 1 },
        { materialId: undefined, materialName: "Material personalizado", actualQuantity: 2.5 }
      ] }]
    })));
    expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-today", "COMPLETED");
  });

  it("CLINYA-97: cierra el cuadro de materiales al completar la cita y deja el detalle en estado terminal", async () => {
    const appointment = { ...appointmentForToday(), reason: "Urgencia" };
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.materialsApi.list).mockResolvedValue([] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "COMPLETED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByText(/Urgencia/));
    await userEvent.click(screen.getByRole("button", { name: "Marcar completada" }));
    expect(await screen.findByRole("heading", { name: "Confirmar materiales usados" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Confirmar y completar" }));

    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenLastCalledWith("c1", "appt-today", "COMPLETED"));
    await waitFor(() => expect(screen.queryByRole("heading", { name: "Confirmar materiales usados" })).toBeNull());
    expect(screen.queryByRole("button", { name: "Confirmar y completar" })).toBeNull();
    expect(screen.getByRole("heading", { name: "Detalle de la cita" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Marcar completada" })).toBeNull();
  });

  it("confirms a scheduled appointment before starting care from its detail", async () => {
    const appointment = appointmentForToday();
    const onStartCare = vi.fn();
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "CONFIRMED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} onStartCare={onStartCare} />);

    await userEvent.click(await screen.findByText(/Revisión de seguimiento/));
    await userEvent.click(screen.getByRole("button", { name: "Iniciar Atención" }));
    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-today", "CONFIRMED"));
    expect(onStartCare).toHaveBeenCalledWith(patient, expect.objectContaining({ id: "appt-today", status: "CONFIRMED" }));
  });

  it("completes quotation-linked appointments and records per-item material usage", async () => {
    const appointment = {
      ...appointmentForToday(), quotationId: "quote-1", quotationItemIds: ["qi-1", "qi-2"]
    };
    const material = { id: "mat-1", name: "Guantes", currentStock: 12 };
    vi.mocked(api.agendaApi.listByRange).mockResolvedValue([appointment] as never);
    vi.mocked(api.quotationsApi.get).mockResolvedValue({ items: [
      { id: "qi-1", materials: [{ materialId: "mat-1", materialName: "Guantes", estimatedQuantity: 1 }] },
      { id: "qi-2", materials: [{ materialId: "mat-1", materialName: "Guantes", estimatedQuantity: 2 }] }
    ] } as never);
    vi.mocked(api.materialsApi.list).mockResolvedValue([material] as never);
    vi.mocked(api.visitsApi.create).mockResolvedValue({} as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({ ...appointment, status: "COMPLETED" } as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByText(/Revisión de seguimiento/));
    await userEvent.click(screen.getByRole("button", { name: "Marcar completada" }));
    expect(await screen.findByRole("heading", { name: "Confirmar materiales usados" })).toBeTruthy();
    const quantities = screen.getAllByRole("spinbutton");
    fireEvent.change(quantities[0], { target: { value: "1.5" } });
    fireEvent.change(quantities[1], { target: { value: "2.5" } });
    await userEvent.click(screen.getByRole("button", { name: "Confirmar y completar" }));

    await waitFor(() => expect(api.visitsApi.create).toHaveBeenCalledWith("p1", "quote-1", expect.objectContaining({
      clinicId: "c1", visitDate: appointment.scheduledStart.slice(0, 10),
      items: [
        { quotationItemId: "qi-1", materialsUsed: [{ materialId: "mat-1", materialName: "Guantes", actualQuantity: 1.5 }] },
        { quotationItemId: "qi-2", materialsUsed: [{ materialId: "mat-1", materialName: "Guantes", actualQuantity: 2.5 }] }
      ]
    })));
    expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-today", "COMPLETED");
  });

  it("links an inbox appointment to a patient", async () => {
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([doctor]);
    vi.mocked(api.agendaApi.listWithoutPatient).mockResolvedValue([unassignedAppointment] as never);
    vi.mocked(api.agendaApi.assignPatient).mockResolvedValue({} as never);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByRole("button", { name: "Inbox" }));
    expect(await screen.findByText("Consulta importada")).toBeTruthy();
    const patientSearch = screen.getByPlaceholderText("Buscar paciente por nombre...");
    await userEvent.click(patientSearch);
    await userEvent.click(screen.getByText("Ana Díaz Luna"));
    await userEvent.click(screen.getByRole("button", { name: "Vincular" }));

    await waitFor(() => expect(api.agendaApi.assignPatient).toHaveBeenCalledWith("c1", "appt-1", "p1"));
  });

  it("processes all inbox appointments and reports partial failures", async () => {
    const secondAppointment = { ...unassignedAppointment, id: "appt-2", reason: undefined, notes: "Sin motivo" };
    vi.mocked(api.agendaApi.listWithoutPatient).mockResolvedValue([unassignedAppointment, secondAppointment] as never);
    vi.mocked(api.agendaApi.assignPatient)
      .mockResolvedValueOnce({} as never)
      .mockRejectedValueOnce(new Error("No se pudo asignar"));
    vi.stubGlobal("confirm", vi.fn(() => true));
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByRole("button", { name: "Inbox" }));
    await userEvent.click(screen.getByRole("button", { name: "Vincular seleccionados" }));

    expect(await screen.findByText("1 de 2 citas no se pudieron procesar. Revisa e intenta de nuevo.")).toBeTruthy();
    expect(api.agendaApi.assignPatient).toHaveBeenCalledTimes(2);
    expect(api.agendaApi.assignPatient).toHaveBeenNthCalledWith(1, "c1", "appt-1", undefined);
    expect(api.agendaApi.assignPatient).toHaveBeenNthCalledWith(2, "c1", "appt-2", undefined);
  });

  it("respects cancelling bulk link and confirms appointment discard", async () => {
    vi.mocked(api.agendaApi.listWithoutPatient).mockResolvedValue([unassignedAppointment] as never);
    vi.mocked(api.agendaApi.transitionStatus).mockResolvedValue({} as never);
    const confirm = vi.fn().mockReturnValueOnce(false).mockReturnValueOnce(true);
    vi.stubGlobal("confirm", confirm);
    render(<AgendaScreen clinicId="c1" hasClinic patients={[patient] as never} />);

    await userEvent.click(await screen.findByRole("button", { name: "Inbox" }));
    await userEvent.click(screen.getByRole("button", { name: "Vincular seleccionados" }));
    expect(api.agendaApi.assignPatient).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Descartar" }));

    await waitFor(() => expect(api.agendaApi.transitionStatus).toHaveBeenCalledWith("c1", "appt-1", "CANCELLED"));
    expect(confirm).toHaveBeenCalledTimes(2);
  });
});
