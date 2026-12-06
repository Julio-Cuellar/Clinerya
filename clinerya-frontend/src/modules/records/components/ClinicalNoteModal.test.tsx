// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { ClinicalNoteModal } from "./ClinicalNoteModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    agendaApi: { ...actual.agendaApi, listDoctors: vi.fn() },
    clinicalNotesApi: {
      ...actual.clinicalNotesApi,
      create: vi.fn(), update: vi.fn(), sign: vi.fn(), listByPatient: vi.fn(),
      listAddenda: vi.fn(), listDiagnoses: vi.fn(), addAddendum: vi.fn()
    }
  };
});

const doctor = { staffId: "doctor-1", fullName: "Dra. Elena Ruiz" };
const baseNote = {
  id: "note-1", doctorId: "doctor-1", doctorName: "Dra. Elena Ruiz", status: "DRAFT",
  createdAt: "2026-11-01T10:00:00Z", updatedAt: "2026-11-01T10:00:00Z",
  subjective: "Dolor leve", objective: "Sin inflamación", assessment: "Evolución estable", plan: "Revisar en 7 días",
  vitalSigns: { temperature: 36.5, bloodPressure: "120/80", heartRate: 72, respiratoryRate: 16, weight: 65, height: 1.65, oxygenSaturation: 98 }
};

const renderModal = (props: Partial<React.ComponentProps<typeof ClinicalNoteModal>> = {}) => {
  const onClose = vi.fn();
  const onSaved = vi.fn();
  const view = render(<ClinicalNoteModal patientId="patient-1" clinicId="clinic-1" onClose={onClose} onSaved={onSaved} {...props} />);
  return { ...view, onClose, onSaved };
};

describe("ClinicalNoteModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    vi.mocked(api.agendaApi.listDoctors).mockResolvedValue([doctor] as never);
    vi.mocked(api.clinicalNotesApi.create).mockResolvedValue({} as never);
    vi.mocked(api.clinicalNotesApi.update).mockResolvedValue({} as never);
    vi.mocked(api.clinicalNotesApi.sign).mockResolvedValue({} as never);
    vi.mocked(api.clinicalNotesApi.listByPatient).mockResolvedValue([] as never);
    vi.mocked(api.clinicalNotesApi.listAddenda).mockResolvedValue([] as never);
    vi.mocked(api.clinicalNotesApi.listDiagnoses).mockResolvedValue([] as never);
    vi.mocked(api.clinicalNotesApi.addAddendum).mockResolvedValue({
      id: "addendum-created", content: "Corrección", createdByUserName: "Dra. Elena Ruiz", createdAt: "2026-11-02T12:00:00Z"
    } as never);
    vi.stubGlobal("confirm", vi.fn(() => true));
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it("creates a draft with structured vital signs and removes its local draft after save", async () => {
    const { onSaved } = renderModal();
    await userEvent.selectOptions(await screen.findByLabelText("Doctor responsable"), "doctor-1");
    await userEvent.type(screen.getByLabelText("Subjetivo"), "Dolor al masticar");
    await userEvent.type(screen.getByLabelText("Objetivo"), "Caries visible");
    await userEvent.type(screen.getByLabelText("Temperatura (°C)"), "37.2");
    await userEvent.type(screen.getByLabelText("Presión arterial"), "118/76");
    await userEvent.type(screen.getByLabelText("Frecuencia cardiaca (lpm)"), "74");
    await userEvent.type(screen.getByLabelText("Evaluación"), "Requiere tratamiento");
    await userEvent.type(screen.getByLabelText("Plan"), "Restauración");
    await userEvent.click(screen.getByRole("button", { name: "Guardar borrador" }));

    await waitFor(() => expect(api.clinicalNotesApi.create).toHaveBeenCalledWith("patient-1", expect.objectContaining({
      clinicId: "clinic-1", doctorId: "doctor-1", status: "DRAFT", subjective: "Dolor al masticar", objective: "Caries visible",
      temperature: 37.2, bloodPressure: "118/76", heartRate: 74, assessment: "Requiere tratamiento", plan: "Restauración"
    })));
    expect(onSaved).toHaveBeenCalledOnce();
    expect(localStorage.getItem("clinical-note-draft:patient-1:new")).toBeNull();
  });

  it("restores a local draft, copies the newest previous note and updates an existing note", async () => {
    localStorage.setItem("clinical-note-draft:patient-1:note-1", JSON.stringify({
      subjective: "Borrador recuperado", objective: "", temperature: "", bloodPressure: "", heartRate: "",
      respiratoryRate: "", weight: "", height: "", oxygenSaturation: "", assessment: "", plan: ""
    }));
    vi.mocked(api.clinicalNotesApi.listByPatient).mockResolvedValue([
      { ...baseNote, id: "old", createdAt: "2026-10-01T10:00:00Z", subjective: "Nota antigua" },
      { ...baseNote, id: "newer", createdAt: "2026-11-15T10:00:00Z", subjective: "Nota reciente", vitalSigns: { temperature: 37 } }
    ] as never);
    const { onSaved } = renderModal({ existingNote: baseNote as never, defaultDoctorId: "doctor-1" });
    expect(await screen.findByText("Se recuperó un borrador sin guardar.")).toBeTruthy();
    expect((screen.getByLabelText("Subjetivo") as HTMLTextAreaElement).value).toBe("Borrador recuperado");

    await userEvent.click(screen.getByRole("button", { name: "Copiar de la última nota" }));
    await waitFor(() => expect((screen.getByLabelText("Subjetivo") as HTMLTextAreaElement).value).toBe("Nota reciente"));
    expect(screen.getByText("Contenido copiado de la última nota. Revísalo antes de guardar.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar borrador" }));
    await waitFor(() => expect(api.clinicalNotesApi.update).toHaveBeenCalledWith("patient-1", "note-1", expect.objectContaining({
      clinicId: "clinic-1", subjective: "Nota reciente", temperature: 37
    })));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("signs a draft only after confirmation and displays signed notes with addenda", async () => {
    const { onSaved, rerender } = renderModal({ existingNote: baseNote as never });
    await userEvent.click(await screen.findByRole("button", { name: "Firmar" }));
    await waitFor(() => expect(api.clinicalNotesApi.sign).toHaveBeenCalledWith("patient-1", "note-1", "clinic-1", []));
    expect(onSaved).toHaveBeenCalledOnce();

    vi.mocked(api.clinicalNotesApi.listAddenda).mockResolvedValue([
      { id: "addendum-1", content: "Aclaración posterior", createdByUserName: "Dra. Elena Ruiz", createdAt: "2026-11-02T12:00:00Z" }
    ] as never);
    rerender(<ClinicalNoteModal patientId="patient-1" clinicId="clinic-1" onClose={vi.fn()} onSaved={vi.fn()} existingNote={{
      ...baseNote, status: "SIGNED", signedAt: "2026-11-02T12:00:00Z", signedByName: "Dra. Elena Ruiz", documentHash: "sha256-value"
    } as never} />);

    expect(await screen.findByText("Esta nota está firmada y ya no se puede editar.")).toBeTruthy();
    expect(screen.getByText("Firma médica registrada")).toBeTruthy();
    expect(screen.getByText("sha256-value")).toBeTruthy();
    expect(await screen.findByText("Aclaración posterior")).toBeTruthy();
    await userEvent.type(screen.getByPlaceholderText("Escribe la corrección o aclaración…"), "Nueva aclaración");
    await userEvent.click(screen.getByRole("button", { name: "Agregar addendum" }));
    await waitFor(() => expect(api.clinicalNotesApi.addAddendum).toHaveBeenCalledWith("patient-1", "note-1", {
      clinicId: "clinic-1", content: "Nueva aclaración"
    }));
    expect(await screen.findByText("Corrección")).toBeTruthy();
  });
});
