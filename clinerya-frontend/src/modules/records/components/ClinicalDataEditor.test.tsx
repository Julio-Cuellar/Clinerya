// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ClinicalDataEditor } from "./ClinicalDataEditor";
import type { PatientClinicalSummaryResponse } from "@modules/records/types";

const { api, getFriendlyError } = vi.hoisted(() => ({
  api: { setReview: vi.fn(), addAllergy: vi.fn(), removeAllergy: vi.fn(), addCondition: vi.fn(), removeCondition: vi.fn(), addMedication: vi.fn(), removeMedication: vi.fn() },
  getFriendlyError: vi.fn(() => "No se pudo guardar")
}));
vi.mock("@shared/api/api", () => ({ clinicalSummaryApi: api, getFriendlyError }));
const summary: PatientClinicalSummaryResponse = {
  patientId: "patient-1", bloodType: "O_POSITIVE", allergies: [], conditions: [], activeMedications: [],
  allergiesReview: { noneReported: false }, conditionsReview: { noneReported: false }, medicationsReview: { noneReported: false }
};
const renderEditor = (data = summary, onChanged = vi.fn()) => {
  const onClose = vi.fn();
  render(<ClinicalDataEditor clinicId="clinic-1" patientId="patient-1" summary={data} onClose={onClose} onChanged={onChanged} />);
  return { onClose, onChanged };
};
const confirm = async (user: ReturnType<typeof userEvent.setup>, label = "Confirmar") => user.click(screen.getByRole("button", { name: label }));
beforeEach(() => vi.clearAllMocks());
afterEach(cleanup);

describe("ClinicalDataEditor", () => {
  it("renders the empty state and closes from the header or backdrop", async () => {
    const user = userEvent.setup(); const { onClose } = renderEditor();
    expect(screen.getByText("Sin alergias registradas.")).toBeTruthy();
    expect(screen.getByText("Sin padecimientos registrados.")).toBeTruthy();
    expect(screen.getByText("Sin medicación activa registrada.")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Cerrar" }));
    fireEvent.click(document.querySelector(".modal-overlay")!);
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it("normalizes allergy values and saves only after confirmation", async () => {
    const user = userEvent.setup(); api.addAllergy.mockResolvedValue(undefined);
    const { onChanged } = renderEditor();
    await user.type(screen.getByPlaceholderText("Sustancia"), "  Penicilina  ");
    await user.type(screen.getByPlaceholderText("Reacción"), "  Ronchas ");
    await user.selectOptions(screen.getAllByRole("combobox")[0], "FOOD");
    await user.selectOptions(screen.getAllByRole("combobox")[1], "SEVERE");
    await user.click(screen.getAllByRole("button", { name: "Agregar" })[0]);
    expect(api.addAllergy).not.toHaveBeenCalled();
    expect(screen.getAllByText((_, node) => node?.textContent === "Penicilina — Ronchas (Alimento · Severa)")).toHaveLength(2);
    await confirm(user);
    await waitFor(() => expect(api.addAllergy).toHaveBeenCalledWith("patient-1", "clinic-1", {
      substance: "Penicilina", reaction: "Ronchas", severity: "SEVERE", category: "FOOD"
    }));
    expect(onChanged).toHaveBeenCalledOnce();
    expect((screen.getByPlaceholderText("Sustancia") as HTMLInputElement).value).toBe("");
  });

  it("normalizes condition and medication forms and confirms each change", async () => {
    const user = userEvent.setup(); api.addCondition.mockResolvedValue(undefined); api.addMedication.mockResolvedValue(undefined);
    const { onChanged } = renderEditor();
    await user.type(screen.getByPlaceholderText("Padecimiento"), "  Diabetes ");
    await user.type(screen.getByPlaceholderText("CIE-10"), "e11");
    await user.selectOptions(screen.getAllByRole("combobox")[2], "RESOLVED");
    fireEvent.change(screen.getByLabelText("Desde"), { target: { value: "2020-01-02" } });
    await user.click(screen.getAllByRole("button", { name: "Agregar" })[1]);
    expect(screen.getByText("Diabetes · E11 (Resuelto · desde 2020-01-02)")).toBeTruthy();
    await confirm(user);
    await waitFor(() => expect(api.addCondition).toHaveBeenCalledWith("patient-1", "clinic-1", {
      name: "Diabetes", icd10Code: "E11", status: "RESOLVED", onsetDate: "2020-01-02"
    }));
    await user.type(screen.getByPlaceholderText("Medicamento"), "  Metformina ");
    await user.type(screen.getByPlaceholderText("Dosis"), " 500 mg ");
    await user.type(screen.getByPlaceholderText("Frecuencia"), " Cada 12 horas ");
    fireEvent.change(screen.getByLabelText("Inicio"), { target: { value: "2024-03-01" } });
    fireEvent.change(screen.getByLabelText("Fin"), { target: { value: "2024-03-30" } });
    await user.click(screen.getAllByRole("button", { name: "Agregar" })[2]);
    expect(screen.getByText("Metformina · 500 mg · Cada 12 horas (2024-03-01 → 2024-03-30)")).toBeTruthy();
    await confirm(user);
    await waitFor(() => expect(api.addMedication).toHaveBeenCalledWith("patient-1", "clinic-1", {
      medicationName: "Metformina", dose: "500 mg", schedule: "Cada 12 horas", active: true,
      startedOn: "2024-03-01", stoppedOn: "2024-03-30"
    }));
    expect(onChanged).toHaveBeenCalledTimes(2);
  });

  it("confirms review flags and removals and shows friendly errors", async () => {
    const user = userEvent.setup();
    const data: PatientClinicalSummaryResponse = {
      ...summary,
      allergies: [{ id: "allergy-1", substance: "Latex", reaction: null, category: "OTHER", severity: "MILD", source: "MANUAL", notedAt: "2025-01-01" }],
      conditions: [{ id: "condition-1", name: "Asma", icd10Code: null, status: "ACTIVE", source: "MANUAL", notedAt: "2025-01-01" }],
      activeMedications: [{ id: "med-1", medicationName: "Ibuprofeno", dose: "200 mg", schedule: null, active: true, source: "MANUAL", notedAt: "2025-01-01" }],
      allergiesReview: { noneReported: true, reviewedAt: "2025-02-03", reviewedByUserName: "Dra. Sol" }
    };
    api.setReview.mockRejectedValue(new Error("offline"));
    const onReviewChanged = vi.fn();
    renderEditor(summary, onReviewChanged);
    await user.click(screen.getAllByRole("checkbox")[0]); await confirm(user);
    await waitFor(() => expect(screen.getByText("No se pudo guardar")).toBeTruthy());
    expect(api.setReview).toHaveBeenCalledWith("patient-1", "clinic-1", "allergies", true);
    expect(getFriendlyError).toHaveBeenCalled(); expect(onReviewChanged).not.toHaveBeenCalled();
    cleanup();
    api.removeAllergy.mockResolvedValue(undefined); api.removeCondition.mockResolvedValue(undefined); api.removeMedication.mockResolvedValue(undefined);
    const { onChanged } = renderEditor(data);
    expect(screen.getByText((_, node) => Boolean(node?.classList.contains("description") && node.textContent?.includes("Dra. Sol")))).toBeTruthy();
    expect((screen.getAllByRole("checkbox")[0] as HTMLInputElement).disabled).toBe(true);
    for (const [label, fn, args] of [
      ["Eliminar alergia", api.removeAllergy, ["patient-1", "allergy-1", "clinic-1"]],
      ["Eliminar padecimiento", api.removeCondition, ["patient-1", "condition-1", "clinic-1"]],
      ["Eliminar medicación", api.removeMedication, ["patient-1", "med-1", "clinic-1"]]
    ] as const) {
      await user.click(screen.getByRole("button", { name: label })); await confirm(user, "Eliminar");
      await waitFor(() => expect(fn).toHaveBeenCalledWith(...args));
    }
    expect(onChanged).toHaveBeenCalledTimes(3);
  });
});
