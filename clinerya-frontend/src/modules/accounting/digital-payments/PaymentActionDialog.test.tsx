// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, act } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { digitalPaymentsApi } from "@shared/api/api";
import { PaymentActionDialog } from "./PaymentActionDialog";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  digitalPaymentsApi: {
    resendQr: vi.fn(),
    actionStatus: vi.fn()
  }
}));

describe("PaymentActionDialog", () => {
  beforeEach(() => { vi.mocked(digitalPaymentsApi.resendQr).mockReset(); vi.mocked(digitalPaymentsApi.actionStatus).mockReset(); });
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("exige volver a escribir el importe antes de reenviar", async () => {
    vi.mocked(digitalPaymentsApi.resendQr).mockResolvedValue({ actionId: "action-1", status: "REQUESTED" });
    render(<PaymentActionDialog clinicId="clinic-1" intentId="intent-1" amountCents={12550} onClose={vi.fn()} />);

    expect(screen.getByText("$125.50")).toBeTruthy();
    const send = screen.getByRole("button", { name: "Reenviar QR" });
    expect((send as HTMLButtonElement).disabled).toBe(true);
    await userEvent.type(screen.getByLabelText("Confirma el importe en pesos"), "125.50");
    expect((send as HTMLButtonElement).disabled).toBe(false);
    await userEvent.click(send);

    expect(await screen.findByText("Reenvío en cola." )).toBeTruthy();
    expect(digitalPaymentsApi.resendQr).toHaveBeenCalledWith("clinic-1", "intent-1", {
      confirmedAmountCents: 12550
    }, expect.any(String));
  });

  it("conserva la clave de idempotencia al reintentar y muestra el motivo del rechazo", async () => {
    vi.stubGlobal("crypto", { randomUUID: vi.fn(() => "idempotency-test-1") });
    vi.mocked(digitalPaymentsApi.resendQr)
      .mockRejectedValueOnce({ status: 503, details: { reason: "QR_EXPIRING" } })
      .mockResolvedValueOnce({ actionId: "action-2", status: "REQUESTED" });
    render(<PaymentActionDialog clinicId="clinic-1" intentId="intent-2" amountCents={12550} onClose={vi.fn()} />);
    await userEvent.type(screen.getByLabelText("Confirma el importe en pesos"), "125.50");
    await userEvent.click(screen.getByRole("button", { name: "Reenviar QR" }));
    expect(await screen.findByText("El QR está por vencer o ya venció." )).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Reintentar" }));

    await waitFor(() => expect(digitalPaymentsApi.resendQr).toHaveBeenCalledTimes(2));
    expect(vi.mocked(digitalPaymentsApi.resendQr).mock.calls.map((call) => call[3])).toEqual([
      "idempotency-test-1", "idempotency-test-1"
    ]);
  });

  it("sondea cada cinco segundos y muestra el resultado completado", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    vi.mocked(digitalPaymentsApi.resendQr).mockResolvedValue({ actionId: "action-3", status: "REQUESTED" });
    vi.mocked(digitalPaymentsApi.actionStatus).mockResolvedValue({
      actionId: "action-3", kind: "RESEND_QR", status: "COMPLETED", outcomeCode: "ENQUEUED",
      createdAt: "2026-12-13T10:00:00Z", updatedAt: "2026-12-13T10:00:05Z"
    });
    render(<PaymentActionDialog clinicId="clinic-1" intentId="intent-3" amountCents={12550} onClose={vi.fn()} />);
    await user.type(screen.getByLabelText("Confirma el importe en pesos"), "125.50");
    await user.click(screen.getByRole("button", { name: "Reenviar QR" }));
    expect(await screen.findByText("Reenvío en cola.")).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(await screen.findByText("Reenvío enviado a la cola de entrega.")).toBeTruthy();
    expect(digitalPaymentsApi.actionStatus).toHaveBeenCalledWith("clinic-1", "intent-3", "action-3");
  });

  it("muestra el motivo en español cuando Automation rechaza la acción", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    vi.mocked(digitalPaymentsApi.resendQr).mockResolvedValue({ actionId: "action-4", status: "REQUESTED" });
    vi.mocked(digitalPaymentsApi.actionStatus).mockResolvedValue({
      actionId: "action-4", kind: "RESEND_QR", status: "REJECTED", outcomeCode: "QR_NOT_FOUND",
      createdAt: "2026-12-13T10:00:00Z", updatedAt: "2026-12-13T10:00:05Z"
    });
    render(<PaymentActionDialog clinicId="clinic-1" intentId="intent-4" amountCents={12550} onClose={vi.fn()} />);
    await user.type(screen.getByLabelText("Confirma el importe en pesos"), "125.50");
    await user.click(screen.getByRole("button", { name: "Reenviar QR" }));
    await screen.findByText("Reenvío en cola.");
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(await screen.findByText("No se encontró el QR vigente para reenviar.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Cerrar" })).toBeTruthy();
  });
});
