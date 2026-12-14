// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { DigitalPaymentsPanel } from "./DigitalPaymentsPanel";
import { digitalPaymentsApi } from "@shared/api/api";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  digitalPaymentsApi: { list: vi.fn(), summary: vi.fn(), detail: vi.fn() }
}));
const row = {
  intentId: "intent-1", requestId: "request-1", patientId: "patient-1", status: "UNKNOWN", attemptNumber: 1,
  amountCents: 12550, channel: "CODI", failureReason: null, lastCauseCode: "PEY_RATE_LIMITED", lastHttpStatus: 429,
  jobState: "NEEDS_REVIEW", createdAt: "2026-12-13T10:00:00Z", updatedAt: "2026-12-13T10:01:00Z", expiresAt: null
};
const detail = { row, maskedChargeRef: "••••ab12", errorSummary: "Pey limitó las solicitudes (HTTP 429)", messagesAvailable: true,
  timeline: [], allowedActions: [{ kind: "RESEND_QR", enabled: false, reason: "NOT_AVAILABLE_YET" }], qrPayload: "QR_SECRET_DO_NOT_RENDER" };

/** La API recibe la consulta como URLSearchParams: se inspecciona la última llamada. */
const lastQuery = () => vi.mocked(digitalPaymentsApi.list).mock.calls.at(-1)?.[1] as unknown as URLSearchParams;

describe("DigitalPaymentsPanel", () => {
  afterEach(cleanup);
  it("loads counters, filters, paginates and opens a safe read-only detail", async () => {
    vi.mocked(digitalPaymentsApi.list).mockResolvedValue({ rows: [row], total: 21, page: 0, size: 20 } as never);
    vi.mocked(digitalPaymentsApi.summary).mockResolvedValue({ byStatus: { UNKNOWN: 1, ISSUE_FAILED: 2, REVIEW_REQUIRED: 3 }, readyJobs: 4, inFlightJobs: 5, oldestReadyAgeSeconds: 3600, openCases: 6 } as never);
    vi.mocked(digitalPaymentsApi.detail).mockResolvedValue(detail as never);
    render(<DigitalPaymentsPanel clinicId="clinic-1" intentId={null} onOpenIntent={vi.fn()} />);
    expect(await screen.findByText("PEY_RATE_LIMITED")).toBeTruthy();
    expect(screen.getByText("Casos abiertos")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Solicitud"), "request-1");
    await waitFor(() => expect(lastQuery().get("requestId")).toBe("request-1"));
    await userEvent.click(screen.getByRole("button", { name: "Página siguiente" }));
    await waitFor(() => expect(lastQuery().get("page")).toBe("1"));
    expect(vi.mocked(digitalPaymentsApi.list).mock.calls.at(-1)?.[0]).toBe("clinic-1");
  });

  it("opens a detail without actions or QR payload", async () => {
    vi.mocked(digitalPaymentsApi.list).mockResolvedValue({ rows: [row], total: 1, page: 0, size: 20 } as never);
    vi.mocked(digitalPaymentsApi.summary).mockResolvedValue({ byStatus: { UNKNOWN: 1 }, readyJobs: 0, inFlightJobs: 0, oldestReadyAgeSeconds: 0, openCases: 0 } as never);
    vi.mocked(digitalPaymentsApi.detail).mockResolvedValue(detail as never);
    const onOpenIntent = vi.fn();
    const view = render(<DigitalPaymentsPanel clinicId="clinic-1" intentId={null} onOpenIntent={onOpenIntent} />);
    await userEvent.click(await screen.findByRole("button", { name: /Ver detalle/ }));
    expect(onOpenIntent).toHaveBeenCalledWith("intent-1");
    view.rerender(<DigitalPaymentsPanel clinicId="clinic-1" intentId="intent-1" onOpenIntent={onOpenIntent} />);
    expect(await screen.findByText("••••ab12")).toBeTruthy();
    expect(screen.getByText("Pey limitó las solicitudes (HTTP 429)")).toBeTruthy();
    expect(screen.getByText("Esta acción aún no está disponible.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /reenviar|reem/i })).toBeNull();
    expect(document.body.textContent).not.toContain("QR_SECRET_DO_NOT_RENDER");
  });

  it("muestra la acción habilitada y abre el diálogo de confirmación", async () => {
    vi.mocked(digitalPaymentsApi.list).mockResolvedValue({ rows: [row], total: 1, page: 0, size: 20 } as never);
    vi.mocked(digitalPaymentsApi.summary).mockResolvedValue({ byStatus: {}, readyJobs: 0, inFlightJobs: 0, oldestReadyAgeSeconds: 0, openCases: 0 } as never);
    vi.mocked(digitalPaymentsApi.detail).mockResolvedValue({
      ...detail,
      allowedActions: [{ kind: "RESEND_QR", enabled: true, reason: "" }]
    } as never);
    const onOpenIntent = vi.fn();
    const view = render(<DigitalPaymentsPanel clinicId="clinic-1" intentId={null} onOpenIntent={onOpenIntent} />);
    await userEvent.click(await screen.findByRole("button", { name: /Ver detalle/ }));
    view.rerender(<DigitalPaymentsPanel clinicId="clinic-1" intentId="intent-1" onOpenIntent={onOpenIntent} />);
    await userEvent.click(await screen.findByRole("button", { name: "Reenviar QR" }));
    expect(screen.getByRole("dialog", { name: "Reenviar QR vigente" })).toBeTruthy();
    expect(within(screen.getByRole("dialog")).getByText("$125.50")).toBeTruthy();
  });

  it("shows an empty state and an API error", async () => {
    vi.mocked(digitalPaymentsApi.list).mockResolvedValue({ rows: [], total: 0, page: 0, size: 20 } as never);
    vi.mocked(digitalPaymentsApi.summary).mockResolvedValue({ byStatus: {}, readyJobs: 0, inFlightJobs: 0, oldestReadyAgeSeconds: 0, openCases: 0 } as never);
    const { rerender } = render(<DigitalPaymentsPanel clinicId="clinic-1" intentId={null} onOpenIntent={vi.fn()} />);
    expect(await screen.findByText("No hay pagos digitales para estos filtros.")).toBeTruthy();
    vi.mocked(digitalPaymentsApi.list).mockRejectedValue(new Error("fallo seguro"));
    rerender(<DigitalPaymentsPanel clinicId="clinic-2" intentId={null} onOpenIntent={vi.fn()} />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });

  it("shows an error when a requested detail cannot be loaded", async () => {
    vi.mocked(digitalPaymentsApi.detail).mockRejectedValue(new Error("detalle no disponible"));
    const onOpenIntent = vi.fn();
    render(<DigitalPaymentsPanel clinicId="clinic-1" intentId="intent-missing" onOpenIntent={onOpenIntent} />);
    expect(await screen.findByRole("alert")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Volver a pagos" }));
    expect(onOpenIntent).toHaveBeenCalledWith(null);
  });
});
