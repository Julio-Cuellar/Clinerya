// @vitest-environment jsdom
import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { PaymentTimeline } from "./PaymentTimeline";

describe("PaymentTimeline", () => {
  it("explains when there are no recorded events", () => {
    render(<PaymentTimeline entries={[]} />);
    expect(screen.getByText("Sin eventos registrados.")).toBeTruthy();
  });

  it("renders source, severity and details without exposing QR payload", () => {
    const trap = "QR_SECRET_DO_NOT_RENDER";
    const { container } = render(<PaymentTimeline entries={[{
      at: "2026-12-13T12:30:00Z", source: "PEY_CALL", code: "PEY_RATE_LIMITED", severity: "ERROR",
      title: "Consulta limitada", detail: "Pey limitó las solicitudes", qrPayload: trap
    } as never]} />);
    expect(screen.getByText("Consulta limitada")).toBeTruthy();
    expect(screen.getByText("Pey limitó las solicitudes")).toBeTruthy();
    expect(screen.getByText("Pey")).toBeTruthy();
    expect(screen.getByLabelText("Error")).toBeTruthy();
    expect(container.textContent).not.toContain(trap);
  });
});
