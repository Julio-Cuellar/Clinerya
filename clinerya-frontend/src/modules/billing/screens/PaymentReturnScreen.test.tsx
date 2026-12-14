// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { PaymentReturnScreen } from "./PaymentReturnScreen";
import type { ClinicPlan } from "../types";

vi.mock("./InvoiceHistory", () => ({ InvoiceHistory: () => <div>Historial de facturas</div> }));

const plan: ClinicPlan = {
  hasPlan: true,
  planCode: "PRO",
  planName: "Pro",
  status: "ACTIVE",
  extraUsers: 0,
  extraStorageBytes: 0,
  userLimit: 8,
  roomLimit: 3,
  storageLimitBytes: 1
};

describe("PaymentReturnScreen", () => {
  afterEach(cleanup);

  it("confirms the active plan without promising a trial the clinic may not have had", () => {
    render(<PaymentReturnScreen clinicId="c1" plan={plan} confirmed onContinue={vi.fn()} />);
    expect(screen.getByText(/Tu plan Pro ya está activo/)).toBeTruthy();
    expect(screen.queryByText(/14 días de prueba/)).toBeNull();
    expect(screen.getByText("Historial de facturas")).toBeTruthy();
  });

  it("only informs while Stripe has not confirmed the invoice", () => {
    render(<PaymentReturnScreen clinicId="c1" plan={null} confirmed={false} onContinue={vi.fn()} />);
    expect(screen.getByText("Confirmando tu pago…")).toBeTruthy();
  });
});
