// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiClientError, collaborationApi } from "@shared/api/api";
import { ShareViewScreen } from "./ShareViewScreen";

const { api, getFriendlyError } = vi.hoisted(() => ({
  api: { getSharedRecord: vi.fn(), requestShareVerification: vi.fn(), confirmShareVerification: vi.fn(), getSharedStudyContent: vi.fn() },
  getFriendlyError: vi.fn(() => "Error de acceso")
}));
vi.mock("@shared/api/api", async (importOriginal) => ({ ...(await importOriginal<typeof import("@shared/api/api")>()), collaborationApi: api, getFriendlyError }));
vi.mock("@shared/ui/TableFieldEditor", () => ({ TableFieldEditor: ({ columns }: { columns: string[] }) => <span>Tabla: {columns.join(", ")}</span> }));
vi.mock("@modules/records/components/OdontogramField", () => ({ OdontogramField: ({ value }: { value: string }) => <span>Odontograma: {value}</span> }));
const setToken = (token: string) => window.history.replaceState({}, "", token ? `/share?token=${token}` : "/share");
const record = (overrides: Record<string, unknown> = {}) => ({
  patientId: "patient-1", patientFullName: "Ana López", patientCurp: "LOPA900101", patientPhone: "555-0101", patientEmail: "ana@example.test", clinicName: "Clínica Central",
  clinicalNotes: [],
  medicalHistories: [{
    templateName: "Historia médica", updatedAt: "2025-01-01",
    schemaJson: JSON.stringify({ kind: "historia_clinica", pages: [{ id: "p1", canvasHeight: 400, elements: [
      { id: "answer", label: "Motivo", type: "text" }, { id: "table", label: "Procedimientos", type: "table", columns: ["Fecha", "Detalle"] },
      { id: "odo", label: "Odontograma", type: "odontogram" }, { id: "hidden", label: "Adjunto", type: "file" }, { id: "empty", label: "Vacío", type: "text" }
    ] }] }),
    answersJson: JSON.stringify({ answer: "Dolor", table: JSON.stringify([["hoy", "limpieza"]]), odo: "16:sano", hidden: "archivo", empty: "  " })
  }],
  prescriptions: [{ createdAt: "2025-01-02", notes: "Tomar con alimentos", items: [{ medicationName: "Ibuprofeno", dosage: "200 mg", frequency: "cada 8 horas", duration: "3 días", instructions: "Después de comer" }, {}] }],
  studies: [{ id: "study-1", filename: "radiografia.pdf", contentType: "application/pdf", sizeBytes: 1536, createdAt: "2025-01-03" }],
  ...overrides
});
beforeEach(() => { vi.clearAllMocks(); setToken("token-1"); });
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

describe("ShareViewScreen", () => {
  it("reports a missing token without calling the share API", async () => {
    setToken(""); render(<ShareViewScreen />);
    expect(await screen.findByText("Token de consulta no proporcionado en el enlace.")).toBeTruthy();
    expect(api.getSharedRecord).not.toHaveBeenCalled();
  });

  it("renders shared histories, SOAP notes, prescriptions, studies and supports print/download", async () => {
    const user = userEvent.setup(); api.getSharedRecord.mockResolvedValue(record({ clinicalNotes: [{
      id: "note-1", doctorId: "doctor-1", doctorName: "Dra. Sol", subjective: "Dolor desde ayer", objective: "Inflamación",
      assessment: "Gingivitis", plan: "Limpieza", diagnoses: ["K05.1"], createdAt: "2025-01-04T12:00:00Z",
      vitalSigns: { temperature: 37, bloodPressure: "120/80", heartRate: 72, respiratoryRate: 16, weight: 60, height: 160, oxygenSaturation: 98 }
    }] }));
    const print = vi.spyOn(window, "print").mockImplementation(() => undefined);
    const createUrl = vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:study");
    const revokeUrl = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);
    const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => undefined);
    api.getSharedStudyContent.mockResolvedValue(new Blob(["pdf"]));
    render(<ShareViewScreen />);
    expect(await screen.findByRole("heading", { name: "Clínica Central" })).toBeTruthy();
    expect(screen.getByText("Ana López")).toBeTruthy(); expect(screen.getByText("LOPA900101")).toBeTruthy();
    expect(screen.getByText("Motivo")).toBeTruthy(); expect(screen.getByText("Dolor")).toBeTruthy();
    expect(screen.getByText("Tabla: Fecha, Detalle")).toBeTruthy(); expect(screen.getByText("Odontograma: 16:sano")).toBeTruthy();
    expect(screen.queryByText("Adjunto")).toBeNull(); expect(screen.queryByText("Vacío")).toBeNull();
    expect(screen.getByText(/Médico: Dra\. Sol/)).toBeTruthy(); expect(screen.getByText("Gingivitis")).toBeTruthy();
    expect(screen.getByText("Temp:").parentElement?.textContent).toContain("37 °C");
    expect(screen.getByText("Ibuprofeno")).toBeTruthy(); expect(screen.getByText("Después de comer")).toBeTruthy();
    expect(screen.getByText("radiografia.pdf")).toBeTruthy(); expect(screen.getByText(/1\.5 KB/)).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Imprimir / Guardar PDF" })); expect(print).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("button", { name: "Descargar" }));
    await waitFor(() => expect(api.getSharedStudyContent).toHaveBeenCalledWith("token-1", "study-1"));
    expect(createUrl).toHaveBeenCalledOnce(); expect(click).toHaveBeenCalledOnce(); expect(revokeUrl).toHaveBeenCalledWith("blob:study");
  });

  it("requests and validates email verification codes, retrying after errors", async () => {
    const user = userEvent.setup();
    api.getSharedRecord.mockRejectedValueOnce(new ApiClientError("verify", 428)).mockResolvedValueOnce(record({ medicalHistories: [], prescriptions: [], studies: [] }));
    api.requestShareVerification.mockRejectedValueOnce(new Error("email unavailable")).mockResolvedValue(undefined);
    api.confirmShareVerification.mockRejectedValueOnce(new Error("bad code")).mockResolvedValue(undefined);
    render(<ShareViewScreen />);
    expect(await screen.findByRole("heading", { name: "Verifica tu correo" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Enviar código a mi correo" }));
    expect(await screen.findByText("Error de acceso")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Enviar código a mi correo" }));
    const input = await screen.findByPlaceholderText("Código de 6 caracteres");
    await user.type(input, "ab12cd"); expect((input as HTMLInputElement).value).toBe("AB12CD");
    await user.click(screen.getByRole("button", { name: "Verificar y continuar" }));
    expect(await screen.findByText("Error de acceso")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Verificar y continuar" }));
    expect(await screen.findByText("Ana López")).toBeTruthy();
    expect(api.confirmShareVerification).toHaveBeenLastCalledWith("token-1", "AB12CD");
    expect(api.getSharedRecord).toHaveBeenCalledTimes(2);
  });

  it("shows invalid links and study download errors", async () => {
    const user = userEvent.setup(); api.getSharedRecord.mockRejectedValue(new Error("expired"));
    render(<ShareViewScreen />);
    expect(await screen.findByRole("heading", { name: "Enlace de Consulta Inválido" })).toBeTruthy();
    expect(screen.getByText("Error de acceso")).toBeTruthy(); expect(getFriendlyError).toHaveBeenCalled();

    cleanup(); api.getSharedRecord.mockResolvedValue(record({ medicalHistories: [], prescriptions: [], clinicalNotes: [] }));
    api.getSharedStudyContent.mockRejectedValue(new Error("download failed"));
    render(<ShareViewScreen />);
    await user.click(await screen.findByRole("button", { name: "Descargar" }));
    expect(await screen.findByText("Error de acceso")).toBeTruthy();
  });
});
