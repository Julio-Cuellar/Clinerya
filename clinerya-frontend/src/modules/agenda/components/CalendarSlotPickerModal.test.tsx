// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { AppointmentResponse } from "@modules/agenda/types";
import { CalendarSlotPickerModal } from "./CalendarSlotPickerModal";

const appointment = (overrides: Partial<AppointmentResponse>): AppointmentResponse => ({
  id: "a1", clinicId: "c1", patientId: "p1", doctorStaffId: "d1", roomId: "r1",
  scheduledStart: "2027-02-10T08:00:00", scheduledEnd: "2027-02-10T09:00:00", reason: "Cita ocupada", status: "CONFIRMED",
  createdAt: "2027-01-01T00:00:00", updatedAt: "2027-01-01T00:00:00", ...overrides
});

describe("CalendarSlotPickerModal", () => {
  afterEach(cleanup);

  it("marks overlapping slots and selects a free slot with the requested duration", async () => {
    const onSelectSlot = vi.fn();
    const onClose = vi.fn();
    render(<CalendarSlotPickerModal
      clinicId="c1" doctorStaffId="d1" doctors={[{ staffId: "d1", fullName: "Dra. Elena Ruiz" }]}
      appointments={[
        appointment({}),
        appointment({ id: "cancelled", scheduledStart: "2027-02-10T09:00:00", scheduledEnd: "2027-02-10T10:00:00", status: "CANCELLED" }),
        appointment({ id: "other-doctor", doctorStaffId: "d2", scheduledStart: "2027-02-10T09:00:00", scheduledEnd: "2027-02-10T10:00:00" })
      ]}
      initialStartStr="2027-02-10T08:00:00" currentDurationMins={45} onSelectSlot={onSelectSlot} onClose={onClose}
    />);

    expect(screen.getByText("Doctor: Dra. Elena Ruiz")).toBeTruthy();
    expect(screen.getAllByText("🔴 Ocupado")).toHaveLength(2);
    await userEvent.click(screen.getByRole("button", { name: "11" }));
    const selectSlotButtons = screen.getAllByRole("button", { name: "Seleccionar cupo" });
    await userEvent.click(selectSlotButtons[0]);

    expect(onSelectSlot).toHaveBeenCalledWith("2027-02-11T08:00", "2027-02-11T08:45");
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("wraps months across years and closes from the overlay", async () => {
    const onClose = vi.fn();
    const { container } = render(<CalendarSlotPickerModal
      clinicId="c1" doctors={[]} appointments={[]} initialStartStr="2027-01-15T08:00:00"
      onSelectSlot={vi.fn()} onClose={onClose}
    />);
    expect(screen.getByText("Todos los doctores de la clínica")).toBeTruthy();
    const overlay = container.querySelector(".modal-overlay")!;
    fireEvent.click(overlay);
    expect(onClose).toHaveBeenCalledOnce();

    const prevMonth = container.querySelector(".tabler-icon-chevron-left")!.parentElement!;
    const nextMonth = container.querySelector(".tabler-icon-chevron-right")!.parentElement!;
    expect(screen.getByText("Enero 2027")).toBeTruthy();
    await userEvent.click(prevMonth);
    expect(screen.getByText("Diciembre 2026")).toBeTruthy();
    await userEvent.click(nextMonth);
    expect(screen.getByText("Enero 2027")).toBeTruthy();
  });
});
