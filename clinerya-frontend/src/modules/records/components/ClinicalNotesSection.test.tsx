// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { ClinicalNotesSection } from "./ClinicalNotesSection";
import type { ClinicalNoteResponse } from "@modules/records/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, clinicalNotesApi: { ...actual.clinicalNotesApi, listByPatient: vi.fn() } };
});
vi.mock("@modules/records/components/ClinicalNoteModal", () => ({ ClinicalNoteModal: ({ existingNote, readOnly, defaultDoctorId, onClose, onSaved }: { existingNote?: ClinicalNoteResponse; readOnly?: boolean; defaultDoctorId?: string; onClose: () => void; onSaved: () => void }) => (
  <div role="dialog">{existingNote ? `Nota existente: ${existingNote.assessment}` : "Nueva nota"}<span>{readOnly ? "Solo lectura" : "Editable"}</span><span>{defaultDoctorId}</span><button onClick={onSaved}>Guardar nota</button><button onClick={onClose}>Cerrar nota</button></div>
)}));

const note = (id: string, properties: Partial<ClinicalNoteResponse>): ClinicalNoteResponse => ({
  id, patientId: "p1", clinicId: "c1", doctorId: `d-${id}`, status: "DRAFT", createdAt: "2026-12-01T10:00:00Z", updatedAt: "2026-12-01T10:00:00Z", ...properties
});

describe("ClinicalNotesSection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.clinicalNotesApi.listByPatient).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("loads notes, filters by clinician and searchable note content", async () => {
    vi.mocked(api.clinicalNotesApi.listByPatient).mockResolvedValue([
      note("1", { doctorName: "Dra. Luna", assessment: "Caries profunda", status: "SIGNED" }),
      note("2", { authoredByExternalUserId: "external-1", plan: "Seguimiento externo" }),
      note("3", { objective: "Hallazgo de clínica" })
    ]);
    render(<ClinicalNotesSection patientId="p1" clinicId="c1" />);
    expect(await screen.findByText("Caries profunda")).toBeTruthy();
    expect(screen.getAllByText("Especialista externo").length).toBeGreaterThan(0);
    expect(screen.getAllByText("Staff de la clínica").length).toBeGreaterThan(0);
    expect(screen.getByText("Firmada")).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Médico"), "d-1");
    expect(screen.getByText("Caries profunda")).toBeTruthy();
    expect(screen.queryByText("Seguimiento externo")).toBeNull();
    await userEvent.type(screen.getByPlaceholderText("Buscar en evaluación, plan, notas…"), "no coincide");
    expect(screen.getByText("Sin resultados")).toBeTruthy();
  });

  it("opens a new note and reloads after save, respecting read-only access", async () => {
    const savedNote = note("1", { assessment: "Control estable" });
    vi.mocked(api.clinicalNotesApi.listByPatient).mockResolvedValue([savedNote]);
    render(<ClinicalNotesSection patientId="p1" clinicId="c1" defaultDoctorId="doctor-1" canWriteNotes={false} />);
    expect(await screen.findByText("Control estable")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Nueva nota" })).toBeNull();
    await userEvent.click(screen.getByText("Control estable"));
    expect(screen.getByText("Solo lectura")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar nota" }));
    expect(screen.queryByRole("dialog")).toBeNull();

    cleanup();
    render(<ClinicalNotesSection patientId="p1" clinicId="c1" defaultDoctorId="doctor-1" />);
    await screen.findByText("Control estable");
    await userEvent.click(screen.getByRole("button", { name: "Nueva nota" }));
    expect(screen.getByRole("dialog").textContent).toContain("Nueva nota");
    await userEvent.click(screen.getByRole("button", { name: "Guardar nota" }));
    await waitFor(() => expect(api.clinicalNotesApi.listByPatient).toHaveBeenCalledTimes(3));
  });

  it("shows empty and error states", async () => {
    render(<ClinicalNotesSection patientId="p1" clinicId="c1" />);
    expect(await screen.findByText("Sin notas registradas")).toBeTruthy();
    cleanup();
    vi.mocked(api.clinicalNotesApi.listByPatient).mockRejectedValue(new Error("fallo"));
    render(<ClinicalNotesSection patientId="p1" clinicId="c1" />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
