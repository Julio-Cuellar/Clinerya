// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { authApi, staffApi } from "@shared/api/api";
import { ConfirmStaffScreen } from "./ConfirmStaffScreen";
import { PasswordResetScreen } from "./PasswordResetScreen";

const passwordField = () => document.querySelector('input[name="password"]') as HTMLInputElement;

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, authApi: { ...actual.authApi, confirmPasswordReset: vi.fn() }, staffApi: { ...actual.staffApi, registerStaff: vi.fn() } };
});

describe("password recovery and staff invitation screens", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.history.replaceState({}, "", "/");
  });
  afterEach(() => { cleanup(); vi.useRealTimers(); });

  it("validates recovery token, password length and confirmation", async () => {
    const { rerender } = render(<PasswordResetScreen onBackToLogin={vi.fn()} />);
    await userEvent.type(passwordField(), "long-password");
    await userEvent.type(screen.getByLabelText("Confirmar contraseña"), "long-password");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar contraseña" }));
    expect(await screen.findByText("El enlace de recuperación es inválido.")).toBeTruthy();
    window.history.replaceState({}, "", "/reset?token=reset-1");
    rerender(<PasswordResetScreen onBackToLogin={vi.fn()} />);
    await userEvent.clear(passwordField());
    await userEvent.type(passwordField(), "short");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar contraseña" }));
    expect(await screen.findByText("La contraseña debe tener al menos 8 caracteres.")).toBeTruthy();
    await userEvent.clear(passwordField());
    await userEvent.type(passwordField(), "long-password");
    await userEvent.type(screen.getByLabelText("Confirmar contraseña"), "different-password");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar contraseña" }));
    expect(await screen.findByText("Las contraseñas no coinciden.")).toBeTruthy();
    expect(authApi.confirmPasswordReset).not.toHaveBeenCalled();
  });

  it("resets the password, reports success and invokes back navigation", async () => {
    window.history.replaceState({}, "", "/reset?token=reset-1");
    vi.mocked(authApi.confirmPasswordReset).mockResolvedValue({} as never);
    const onBack = vi.fn();
    render(<PasswordResetScreen onBackToLogin={onBack} />);
    await userEvent.type(passwordField(), "long-password");
    await userEvent.type(screen.getByLabelText("Confirmar contraseña"), "long-password");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar contraseña" }));
    expect(await screen.findByText("Tu contraseña fue actualizada. Ya puedes iniciar sesión.")).toBeTruthy();
    expect(authApi.confirmPasswordReset).toHaveBeenCalledWith("reset-1", "long-password");
    expect(screen.queryByRole("button", { name: "Actualizar contraseña" })).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Volver a iniciar sesión" }));
    expect(onBack).toHaveBeenCalledOnce();
  });

  it("shows a recovery service error", async () => {
    window.history.replaceState({}, "", "/reset?token=reset-1");
    vi.mocked(authApi.confirmPasswordReset).mockRejectedValue(new Error("offline"));
    render(<PasswordResetScreen onBackToLogin={vi.fn()} />);
    await userEvent.type(passwordField(), "long-password");
    await userEvent.type(screen.getByLabelText("Confirmar contraseña"), "long-password");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar contraseña" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });

  it("rejects a missing invite token and offers login navigation", async () => {
    const onBack = vi.fn();
    render(<ConfirmStaffScreen onBackToLogin={onBack} />);
    expect(screen.getByText(/El enlace de invitación es inválido/)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Ir al inicio de sesión" }));
    expect(onBack).toHaveBeenCalledOnce();
    expect(staffApi.registerStaff).not.toHaveBeenCalled();
  });

  it("validates staff passwords, completes registration and returns after success", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    window.history.replaceState({}, "", "/confirm-staff?token=invite-1");
    vi.mocked(staffApi.registerStaff).mockResolvedValue({} as never);
    const onBack = vi.fn();
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    render(<ConfirmStaffScreen onBackToLogin={onBack} />);
    await user.type(screen.getByLabelText("Nombre completo"), "Ana García");
    await user.type(screen.getByLabelText("Contraseña"), "secret");
    await user.type(screen.getByLabelText("Confirmar contraseña"), "different");
    await user.click(screen.getByRole("button", { name: "Confirmar registro" }));
    expect(await screen.findByText("Las contraseñas no coinciden.")).toBeTruthy();
    await user.clear(screen.getByLabelText("Confirmar contraseña"));
    await user.type(screen.getByLabelText("Confirmar contraseña"), "secret");
    await user.click(screen.getByRole("button", { name: "Confirmar registro" }));
    expect(await screen.findByText("Registro completado exitosamente. Ya puedes iniciar sesión en Clinerya.")).toBeTruthy();
    expect(staffApi.registerStaff).toHaveBeenCalledWith({ token: "invite-1", fullName: "Ana García", password: "secret" });
    await act(async () => { vi.advanceTimersByTime(3000); });
    await waitFor(() => expect(onBack).toHaveBeenCalledOnce());
  });
});
