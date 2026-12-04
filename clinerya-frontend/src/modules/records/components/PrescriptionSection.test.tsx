// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PrescriptionSection } from "./PrescriptionSection";
import type { PatientResponse } from "@modules/patients/types";
import type { Prescription } from "@modules/records/prescriptionTypes";

const { listByPatient, issue, getFriendlyError } = vi.hoisted(() => ({ listByPatient: vi.fn(), issue: vi.fn(), getFriendlyError: vi.fn(() => "Error de receta") }));
vi.mock("@shared/api/api", () => ({ prescriptionsApi: { listByPatient, issue }, getFriendlyError }));
vi.mock("@modules/records/components/DrugAllergyBox", () => ({ DrugAllergyBox: () => <div>Alertas de alergias</div> }));
const patient = { id: "patient-1", firstName: "Ana", lastNamePaterno: "López", lastNameMaterno: "Ruiz" } as PatientResponse;
const prescription: Prescription = { id: "rx-12345678", clinicId: "clinic-1", patientId: "patient-1", doctorId: "doctor-1", notes: "Después de alimentos", status: "ISSUED", items: [{ id: "item-1", medicationName: "Ibuprofeno", dosage: "200 mg", frequency: "c/8h", duration: "3 días", instructions: "Después de comer" }], createdAt: "2025-01-02T12:00:00Z", updatedAt: "2025-01-02T12:00:00Z" };
beforeEach(() => { vi.clearAllMocks(); listByPatient.mockResolvedValue([]); });
afterEach(cleanup);
const renderSection = () => render(<PrescriptionSection clinicId="clinic-1" patient={patient} appointmentId="appt-1" doctorId="doctor-1" />);

describe("PrescriptionSection", () => {
  it("validates required medication and allows adding or removing item rows", async () => {
    const user = userEvent.setup(); renderSection();
    expect(await screen.findByText("Este paciente no tiene recetas previas.")).toBeTruthy();
    expect(screen.getByText("Alertas de alergias")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: /Agregar otro medicamento/ }));
    expect(screen.getAllByPlaceholderText("Nombre del Medicamento *")).toHaveLength(2);
    await user.click(screen.getAllByTitle("Eliminar medicamento")[1]);
    expect(screen.getAllByPlaceholderText("Nombre del Medicamento *")).toHaveLength(1);
    await user.click(screen.getByRole("button", { name: "Emitir Receta Médica" }));
    expect(screen.getByText("Ingresa al menos un medicamento válido para la receta.")).toBeTruthy();
    expect(issue).not.toHaveBeenCalled();
  });

  it("issues trimmed prescriptions and puts the new prescription at the top", async () => {
    const user = userEvent.setup(); issue.mockResolvedValue({ ...prescription, id: "rx-new000" });
    renderSection(); await screen.findByText("Este paciente no tiene recetas previas.");
    await user.type(screen.getByPlaceholderText(/Tratamiento post-operatorio/), "Indicaciones");
    await user.type(screen.getByPlaceholderText("Nombre del Medicamento *"), "  Amoxicilina ");
    await user.type(screen.getByPlaceholderText("Dosis (Ej. 500mg)"), "500 mg");
    await user.type(screen.getByPlaceholderText("Frecuencia (c/8h)"), "c/8h");
    await user.type(screen.getByPlaceholderText("Duración (7 días)"), "7 días");
    await user.type(screen.getByPlaceholderText("Indicaciones (Tomar con alimentos)"), "Con alimentos");
    await user.click(screen.getByRole("button", { name: "Emitir Receta Médica" }));
    await waitFor(() => expect(issue).toHaveBeenCalledWith("clinic-1", {
      patientId: "patient-1", doctorId: "doctor-1", appointmentId: "appt-1", notes: "Indicaciones",
      items: [{ medicationName: "  Amoxicilina ", dosage: "500 mg", frequency: "c/8h", duration: "7 días", instructions: "Con alimentos" }]
    }));
    expect(await screen.findByText(/Folio rx-new/)).toBeTruthy();
    expect(screen.getByPlaceholderText("Nombre del Medicamento *")).toBeTruthy();
  });

  it("renders a friendly load error and prints the selected prescription", async () => {
    const user = userEvent.setup(); listByPatient.mockResolvedValue([prescription]);
    const write = vi.fn(); const close = vi.fn();
    vi.spyOn(window, "open").mockReturnValue({ document: { write, close } } as unknown as Window);
    renderSection(); await screen.findByText(/1 medicamento\(s\): Ibuprofeno/);
    await user.click(screen.getByRole("button", { name: /Imprimir Receta/ }));
    expect(write).toHaveBeenCalledWith(expect.stringContaining("Receta Médica - Ana López Ruiz"));
    expect(write).toHaveBeenCalledWith(expect.stringContaining("Ibuprofeno"));
    expect(close).toHaveBeenCalledOnce();
    expect(listByPatient).toHaveBeenCalledWith("clinic-1", "patient-1");

    cleanup(); listByPatient.mockRejectedValue(new Error("offline"));
    renderSection(); expect(await screen.findByText("Error de receta")).toBeTruthy();
    expect(getFriendlyError).toHaveBeenCalled();
  });

  it("shows an issue error when the API rejects", async () => {
    const user = userEvent.setup(); issue.mockRejectedValue(new Error("offline")); renderSection();
    await user.type(screen.getByPlaceholderText("Nombre del Medicamento *"), "Paracetamol");
    await user.click(screen.getByRole("button", { name: "Emitir Receta Médica" }));
    expect(await screen.findByText("Error de receta")).toBeTruthy();
    expect(getFriendlyError).toHaveBeenCalled();
  });
});
