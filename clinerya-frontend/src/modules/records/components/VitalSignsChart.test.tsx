// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { VitalSignsChart } from "./VitalSignsChart";
import type { ClinicalNoteResponse } from "@modules/records/types";

const { listByPatient, getFriendlyError } = vi.hoisted(() => ({ listByPatient: vi.fn(), getFriendlyError: vi.fn(() => "No se pudo cargar") }));
vi.mock("@shared/api/api", () => ({ clinicalNotesApi: { listByPatient }, getFriendlyError }));
const note = (id: string, createdAt: string, vitalSigns?: ClinicalNoteResponse["vitalSigns"]): ClinicalNoteResponse => ({
  id, patientId: "patient-1", clinicId: "clinic-1", doctorId: "doctor-1", status: "SIGNED", createdAt, updatedAt: createdAt, vitalSigns
});
beforeEach(() => vi.clearAllMocks());
afterEach(cleanup);

describe("VitalSignsChart", () => {
  it("shows the empty state, record count and collapses the section", async () => {
    const user = userEvent.setup(); listByPatient.mockResolvedValue([note("note-1", "2025-01-01", null)]);
    render(<VitalSignsChart clinicId="clinic-1" patientId="patient-1" />);
    const toggle = await screen.findByRole("button", { name: /Signos vitales/ });
    expect(screen.getByText("0 registro(s)")).toBeTruthy();
    expect(screen.getByText(/Aún no hay signos vitales/)).toBeTruthy();
    await user.click(toggle);
    expect(toggle.getAttribute("aria-expanded")).toBe("false");
    expect(screen.queryByText(/Aún no hay signos vitales/)).toBeNull();
  });

  it("plots metrics, parses blood pressure and excludes invalid readings", async () => {
    listByPatient.mockResolvedValue([
      note("older", "2025-01-01T12:00:00Z", { weight: 70, bmi: 22.5, bloodPressure: "120 / 80", heartRate: 70, oxygenSaturation: 98, temperature: 36.5, respiratoryRate: 16 }),
      note("newer", "2025-02-01T12:00:00Z", { weight: 71, bmi: 23, bloodPressure: "bad", heartRate: 75, oxygenSaturation: 99, temperature: 37, respiratoryRate: 18 }),
      note("bad", "2025-03-01T12:00:00Z", { bloodPressure: "120/80/70", weight: Number.NaN })
    ]);
    render(<VitalSignsChart clinicId="clinic-1" patientId="patient-1" />);
    await screen.findByText("71");
    expect(screen.getByText("IMC")).toBeTruthy();
    expect(screen.getByText("23")).toBeTruthy();
    expect(screen.getByText("Presión arterial")).toBeTruthy();
    expect(screen.getByText("120/80")).toBeTruthy();
    expect(screen.getByText("Sistólica")).toBeTruthy();
    expect(screen.getByText("Diastólica")).toBeTruthy();
    expect(screen.getByText("Frecuencia cardíaca")).toBeTruthy();
    expect(screen.getByText("SpO₂")).toBeTruthy();
    expect(screen.getByText("Temperatura")).toBeTruthy();
    expect(screen.getByText("Frecuencia respiratoria")).toBeTruthy();
    expect(document.querySelectorAll("svg.vitals-spark").length).toBeGreaterThan(0);
  });

  it("shows a friendly error and lets the user hide and show it", async () => {
    const user = userEvent.setup(); listByPatient.mockRejectedValue(new Error("offline"));
    render(<VitalSignsChart clinicId="clinic-1" patientId="patient-1" />);
    expect(await screen.findByText("No se pudo cargar")).toBeTruthy();
    expect(getFriendlyError).toHaveBeenCalled();
    await user.click(screen.getByRole("button", { name: /Signos vitales/ }));
    expect(screen.queryByText("No se pudo cargar")).toBeNull();
    await user.click(screen.getByRole("button", { name: /Signos vitales/ }));
    expect(screen.getByText("No se pudo cargar")).toBeTruthy();
  });
});
