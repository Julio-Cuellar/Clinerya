// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { RecordAccessLogsModal } from "./RecordAccessLogsModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, recordAccessLogsApi: { ...actual.recordAccessLogsApi, listByPatient: vi.fn() } };
});
const log = (id: string, actionType: "READ" | "WRITE", resourceType: string) => ({ id, clinicId: "c1", patientId: "p1", userId: "u1", userName: "Dra. Luna", actionType, resourceType, ipAddress: null, userAgent: null, createdAt: "2026-12-03T10:00:00" });

describe("RecordAccessLogsModal", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(cleanup);

  it("shows access events and appends paginated results", async () => {
    vi.mocked(api.recordAccessLogsApi.listByPatient).mockResolvedValueOnce({ items: [log("l1", "WRITE", "MEDICAL_HISTORY")], nextCursor: "cursor-2", hasMore: true } as never)
      .mockResolvedValueOnce({ items: [log("l2", "READ", "CLINICAL_NOTE")], nextCursor: null, hasMore: false } as never);
    const onClose = vi.fn();
    render(<RecordAccessLogsModal clinicId="c1" patientId="p1" patientLabel="Ana Díaz" onClose={onClose} />);
    expect(await screen.findByText("Modificación")).toBeTruthy();
    expect(screen.getByText("Historia Clínica")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cargar más" }));
    expect(await screen.findByText("Lectura")).toBeTruthy();
    expect(screen.getByText("Nota Clínica")).toBeTruthy();
    expect(screen.getByText("2 registros")).toBeTruthy();
    expect(api.recordAccessLogsApi.listByPatient).toHaveBeenLastCalledWith("p1", "c1", { cursor: "cursor-2", limit: 50 });
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("shows empty and loading errors including pagination failures", async () => {
    vi.mocked(api.recordAccessLogsApi.listByPatient).mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false } as never);
    const first = render(<RecordAccessLogsModal clinicId="c1" patientId="p1" patientLabel="Ana" onClose={vi.fn()} />);
    expect(await screen.findByText("No se han registrado accesos ni modificaciones para este expediente.")).toBeTruthy();
    first.unmount();
    vi.mocked(api.recordAccessLogsApi.listByPatient).mockResolvedValueOnce({ items: [log("l1", "READ", "CLINICAL_NOTE")], nextCursor: "cursor", hasMore: true }).mockRejectedValueOnce(new Error("fallo"));
    render(<RecordAccessLogsModal clinicId="c1" patientId="p1" patientLabel="Ana" onClose={vi.fn()} />);
    await userEvent.click(await screen.findByRole("button", { name: "Cargar más" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    cleanup();
    vi.mocked(api.recordAccessLogsApi.listByPatient).mockRejectedValue(new Error("fallo"));
    render(<RecordAccessLogsModal clinicId="c1" patientId="p1" patientLabel="Ana" onClose={vi.fn()} />);
    await waitFor(() => expect(screen.getByText("Ocurrió un error inesperado.")).toBeTruthy());
  });
});
