import { afterEach, describe, expect, it, vi } from "vitest";
import type { AppointmentResponse } from "@modules/agenda/types";
import { formatTimerSeconds, isAppointmentReadyToStart } from "./appointmentTime";

describe("appointment readiness", () => {
  afterEach(() => vi.useRealTimers());

  it("requires confirmation and allows starting exactly fifteen minutes before", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2025-01-01T10:00:00.000Z"));
    const appointment = {
      status: "CONFIRMED",
      scheduledStart: "2025-01-01T10:15:00.000Z"
    } as unknown as AppointmentResponse;

    expect(isAppointmentReadyToStart(appointment)).toBe(true);
    expect(isAppointmentReadyToStart({ ...appointment, scheduledStart: "2025-01-01T10:15:01.000Z" })).toBe(false);
    expect(isAppointmentReadyToStart({ ...appointment, status: "SCHEDULED" })).toBe(false);
  });
});

describe("formatTimerSeconds", () => {
  it.each([
    [0, "00:00"],
    [61, "01:01"],
    [3600, "01:00:00"],
    [3661, "01:01:01"]
  ])("formats %i seconds as %s", (seconds, expected) => {
    expect(formatTimerSeconds(seconds)).toBe(expected);
  });
});
