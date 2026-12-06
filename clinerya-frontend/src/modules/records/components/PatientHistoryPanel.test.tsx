// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { PatientHistoryPanel } from "./PatientHistoryPanel";
import type { PatientResponse } from "@modules/patients/types";
import type { HistoryTemplateResponse, MedicalHistoryResponse, PrivacyConsentResponse } from "@modules/records/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual,
    historyTemplatesApi: { ...actual.historyTemplatesApi, list: vi.fn() },
    medicalHistoryApi: { ...actual.medicalHistoryApi, listByPatient: vi.fn() },
    clinicsApi: { ...actual.clinicsApi, get: vi.fn() },
    privacyConsentApi: { ...actual.privacyConsentApi, get: vi.fn() }
  };
});
vi.mock("@modules/records/components/ClinicalNotesSection", () => ({ ClinicalNotesSection: () => <div>Notas clínicas embebidas</div> }));
vi.mock("@modules/records/components/VitalSignsChart", () => ({ VitalSignsChart: () => <div>Gráfica de signos vitales</div> }));
vi.mock("@modules/records/components/PatientClinicalHeader", () => ({ PatientClinicalHeader: () => <div>Encabezado clínico</div> }));
vi.mock("@modules/records/components/HistoryFormModal", () => ({ HistoryFormModal: ({ template, readOnly, onClose, onSaved }: { template: HistoryTemplateResponse; readOnly?: boolean; onClose: () => void; onSaved: () => void }) => <div role="dialog">Plantilla {template.name}<span>{readOnly ? "Solo lectura" : "Editable"}</span><button onClick={onSaved}>Guardar historia</button><button onClick={onClose}>Cerrar historia</button></div> }));
vi.mock("@modules/collaboration/components/InviteExternalAccessModal", () => ({ InviteExternalAccessModal: ({ patientLabel, onClose, onInvited }: { patientLabel: string; onClose: () => void; onInvited: () => void }) => <div role="dialog">Invitar a {patientLabel}<button onClick={onInvited}>Confirmar invitación</button><button onClick={onClose}>Cerrar invitación</button></div> }));
vi.mock("@modules/collaboration/components/ManageTemporarySharesModal", () => ({ ManageTemporarySharesModal: ({ onClose }: { onClose: () => void }) => <div role="dialog">Enlaces temporales<button onClick={onClose}>Cerrar enlaces</button></div> }));
vi.mock("@modules/records/components/RecordAccessLogsModal", () => ({ RecordAccessLogsModal: ({ onClose }: { onClose: () => void }) => <div role="dialog">Bitácora<button onClick={onClose}>Cerrar bitácora</button></div> }));
vi.mock("@modules/records/components/PrivacyConsentModal", () => ({ PrivacyConsentModal: ({ existingConsent, onClose, onSigned }: { existingConsent: PrivacyConsentResponse | null; onClose: () => void; onSigned: (consent: PrivacyConsentResponse) => void }) => <div role="dialog">Consentimiento {existingConsent ? "existente" : "pendiente"}<button onClick={() => onSigned({ signerName: "Ana Díaz", signedAt: "2026-12-03T12:00:00" } as PrivacyConsentResponse)}>Firmar</button><button onClick={onClose}>Cerrar consentimiento</button></div> }));

const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" } as PatientResponse;
const activeTemplate = (id: string, name: string): HistoryTemplateResponse => ({ id, clinicId: "c1", name, schemaJson: "{}", active: true, createdAt: "2026-12-01", updatedAt: "2026-12-01" });
const clinic = { id: "c1", name: "Clínica Norte" } as never;

function renderPanel(props: Partial<React.ComponentProps<typeof PatientHistoryPanel>> = {}) {
  const onChangePatient = vi.fn();
  render(<PatientHistoryPanel clinicId="c1" patient={patient} onChangePatient={onChangePatient} {...props} />);
  return { onChangePatient };
}

describe("PatientHistoryPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([activeTemplate("t1", "Historia general"), activeTemplate("t2", "Historia dental"), { ...activeTemplate("inactive", "Archivada"), active: false }]);
    vi.mocked(api.medicalHistoryApi.listByPatient).mockResolvedValue([{ id: "h1", patientId: "p1", clinicId: "c1", templateId: "t1", answersJson: "{}", createdAt: "2026-12-01", updatedAt: "2026-12-02" } as MedicalHistoryResponse]);
    vi.mocked(api.clinicsApi.get).mockResolvedValue(clinic);
    vi.mocked(api.privacyConsentApi.get).mockResolvedValue(null as never);
  });
  afterEach(cleanup);

  it("separates completed and new histories, opens forms and handles sharing and consent", async () => {
    const { onChangePatient } = renderPanel({ defaultDoctorId: "d1" });
    expect(await screen.findByText("Historia general")).toBeTruthy();
    expect(screen.getByText("Historia dental")).toBeTruthy();
    expect(screen.queryByText("Archivada")).toBeNull();
    expect(screen.getByText(/Pendiente firma de consentimiento del aviso/)).toBeTruthy();
    await userEvent.click(screen.getByText("Historia dental"));
    expect(screen.getByRole("dialog").textContent).toContain("Plantilla Historia dental");
    await userEvent.click(screen.getByRole("button", { name: "Guardar historia" }));
    await waitFor(() => expect(api.historyTemplatesApi.list).toHaveBeenCalledTimes(2));

    await userEvent.click(screen.getByRole("button", { name: "Compartir con especialista" }));
    expect(screen.getByText("Invitar a Ana Díaz Luna")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Confirmar invitación" }));
    expect(screen.getByText(/Invitación enviada/)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Enlaces temporales" }));
    await userEvent.click(screen.getByRole("button", { name: "Cerrar enlaces" }));
    await userEvent.click(screen.getByRole("button", { name: "Bitácora de Accesos" }));
    await userEvent.click(screen.getByRole("button", { name: "Cerrar bitácora" }));
    await userEvent.click(screen.getByRole("button", { name: "Firmar Consentimiento" }));
    await userEvent.click(screen.getByRole("button", { name: "Firmar" }));
    expect(screen.getByRole("button", { name: "Ver Firmado" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar consentimiento" }));
    await userEvent.click(screen.getByRole("button", { name: "Cambiar paciente" }));
    expect(onChangePatient).toHaveBeenCalledOnce();
  });

  it("honors read-only and sharing visibility and renders load failures", async () => {
    const { onChangePatient } = renderPanel({ allowSharing: false, historyReadOnly: true, canWriteNotes: false, showClinicalHeader: false });
    await screen.findByText("Historia general");
    expect(screen.queryByText("Encabezado clínico")).toBeNull();
    expect(screen.queryByRole("button", { name: "Compartir con especialista" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Enlaces temporales" })).toBeNull();
    await userEvent.click(screen.getByText("Historia general"));
    expect(screen.getByText("Solo lectura")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar historia" }));
    await userEvent.click(screen.getByRole("button", { name: "Cambiar paciente" }));
    expect(onChangePatient).toHaveBeenCalledOnce();

    cleanup();
    vi.mocked(api.historyTemplatesApi.list).mockRejectedValue(new Error("fallo"));
    renderPanel();
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
