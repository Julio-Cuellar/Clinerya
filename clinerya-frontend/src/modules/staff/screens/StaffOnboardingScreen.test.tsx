// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { StaffOnboardingScreen } from "./StaffOnboardingScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, staffApi: { ...actual.staffApi, invite: vi.fn(), setInvitationCompensation: vi.fn() } };
});

describe("StaffOnboardingScreen", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(() => cleanup());

  it("sends an invitation with compensation details when payroll is permitted", async () => {
    vi.mocked(api.staffApi.invite).mockResolvedValue({ invitationId: "invite-1" } as never);
    vi.mocked(api.staffApi.setInvitationCompensation).mockResolvedValue({} as never);
    const onSaved = vi.fn();
    render(<StaffOnboardingScreen clinicId="clinic-1" canManagePayroll onBack={vi.fn()} onSaved={onSaved} />);
    await userEvent.type(screen.getByLabelText("Correo del usuario"), "  elena@example.com  ");
    await userEvent.selectOptions(screen.getByLabelText("Rol"), "ASSISTANT");
    await userEvent.type(screen.getByLabelText("CLABE"), "012345678901234567");
    await userEvent.type(screen.getByLabelText("RFC"), "abc123");
    await userEvent.type(screen.getByLabelText("CURP"), "abcedf123");
    await userEvent.type(screen.getByLabelText("NSS"), "12345678901");
    await userEvent.selectOptions(screen.getByLabelText("Periodicidad"), "MONTHLY");
    await userEvent.selectOptions(screen.getByLabelText("Método de pago"), "CASH");
    await userEvent.click(screen.getByRole("button", { name: "Enviar invitación" }));

    await waitFor(() => expect(api.staffApi.invite).toHaveBeenCalledWith("clinic-1", { email: "elena@example.com", role: "ASSISTANT" }));
    expect(api.staffApi.setInvitationCompensation).toHaveBeenCalledWith("clinic-1", "invite-1", {
      baseSalary: 0, payFrequency: "MONTHLY", paymentMethod: "CASH", paymentAccountClabe: "012345678901234567",
      rfc: "ABC123", curp: "ABCEDF123", nss: "12345678901"
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  it("omits compensation for users without payroll access and handles invitation errors", async () => {
    const onBack = vi.fn();
    vi.mocked(api.staffApi.invite).mockRejectedValueOnce(new Error("duplicate email"));
    render(<StaffOnboardingScreen clinicId="clinic-1" canManagePayroll={false} onBack={onBack} onSaved={vi.fn()} />);
    expect(screen.queryByText("Datos de nómina")).toBeNull();
    await userEvent.type(screen.getByLabelText("Correo del usuario"), "invitee@example.com");
    await userEvent.click(screen.getByRole("button", { name: "Enviar invitación" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.staffApi.setInvitationCompensation).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Cancelar" }));
    expect(onBack).toHaveBeenCalledTimes(1);
  });

  it("returns to the staff directory from the heading", async () => {
    const onBack = vi.fn();
    render(<StaffOnboardingScreen clinicId="clinic-1" canManagePayroll={false} onBack={onBack} onSaved={vi.fn()} />);
    await userEvent.click(screen.getByRole("button", { name: "Volver a personal" }));
    expect(onBack).toHaveBeenCalledTimes(1);
  });
});
