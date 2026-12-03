// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { UserProfile } from "@modules/auth/types";
import { authApi, sessionStore } from "@shared/api/api";
import { AuthScreen } from "./AuthScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    authApi: {
      login: vi.fn(), register: vi.fn(), me: vi.fn(), verifyEmail: vi.fn(), resendVerification: vi.fn(),
      requestPasswordReset: vi.fn()
    },
    sessionStore: { setTokens: vi.fn(), setUser: vi.fn() }
  };
});

const profile: UserProfile = {
  id: "u1", email: "ana@example.test", fullName: "Ana García", emailVerified: true,
  themePreference: "SYSTEM", active: true, clinics: [{ id: "c1", name: "Clínica Norte", role: "OWNER" }]
};
const loginResponse = { token: "access", tokenType: "Bearer", user: profile };

describe("AuthScreen flows", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.history.replaceState({}, "", "/");
  });
  afterEach(cleanup);

  it("authenticates with email and password, saves session and reports the user", async () => {
    vi.mocked(authApi.login).mockResolvedValue(loginResponse);
    vi.mocked(authApi.me).mockResolvedValue(profile);
    const onAuthenticated = vi.fn();
    render(<AuthScreen onAuthenticated={onAuthenticated} onVerifiedAndAuthenticated={vi.fn()} />);
    await userEvent.type(screen.getByLabelText("Correo electrónico"), "ana@example.test");
    await userEvent.type(screen.getByLabelText("Contraseña"), "secret");
    await userEvent.click(screen.getByRole("button", { name: "Iniciar sesión" }));
    await waitFor(() => expect(onAuthenticated).toHaveBeenCalledWith(profile));
    expect(authApi.login).toHaveBeenCalledWith({ email: "ana@example.test", password: "secret" });
    expect(sessionStore.setTokens).toHaveBeenCalledWith(loginResponse);
    expect(sessionStore.setUser).toHaveBeenCalledWith(profile);
  });

  it("registers, resends verification and authenticates after verifying", async () => {
    vi.mocked(authApi.register).mockResolvedValue({} as never);
    vi.mocked(authApi.resendVerification).mockResolvedValue({} as never);
    vi.mocked(authApi.verifyEmail).mockResolvedValue({} as never);
    vi.mocked(authApi.login).mockResolvedValue({ ...loginResponse, token: "verified" });
    vi.mocked(authApi.me).mockResolvedValue(profile);
    const onVerified = vi.fn();
    render(<AuthScreen onAuthenticated={vi.fn()} onVerifiedAndAuthenticated={onVerified} />);
    await userEvent.click(screen.getByRole("button", { name: "Regístrate" }));
    await userEvent.type(screen.getByLabelText("Nombre completo"), "Ana García");
    await userEvent.type(screen.getByLabelText("Correo electrónico"), "ana@example.test");
    await userEvent.type(screen.getByLabelText("Nombre de la clínica"), "Clínica Norte");
    await userEvent.type(screen.getByLabelText("Contraseña"), "secret");
    await userEvent.click(screen.getByRole("button", { name: "Registrar" }));
    await screen.findByText("Te enviamos un código de verificación a ana@example.test.");
    expect(authApi.register).toHaveBeenCalledWith({ fullName: "Ana García", email: "ana@example.test", password: "secret", clinicName: "Clínica Norte" });
    await userEvent.click(screen.getByRole("button", { name: "Reenviar código" }));
    expect(await screen.findByText("Solicitamos un nuevo código para ana@example.test.")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Código de verificación"), "123456");
    await userEvent.click(screen.getByRole("button", { name: "Verificar correo" }));
    await waitFor(() => expect(onVerified).toHaveBeenCalledWith(profile));
    expect(authApi.verifyEmail).toHaveBeenCalledWith("ana@example.test", "123456");
  });

  it("requests a password reset and returns to login", async () => {
    vi.mocked(authApi.requestPasswordReset).mockResolvedValue({} as never);
    render(<AuthScreen onAuthenticated={vi.fn()} onVerifiedAndAuthenticated={vi.fn()} />);
    await userEvent.click(screen.getByRole("button", { name: "¿Olvidaste tu contraseña?" }));
    await userEvent.type(screen.getByLabelText("Correo electrónico"), "ana@example.test");
    await userEvent.click(screen.getByRole("button", { name: "Enviar enlace" }));
    expect(await screen.findByText("Si existe una cuenta con ese correo, te enviaremos un enlace de recuperación.")).toBeTruthy();
    expect(authApi.requestPasswordReset).toHaveBeenCalledWith("ana@example.test");
    await userEvent.click(screen.getByRole("button", { name: "Volver a iniciar sesión" }));
    expect(screen.getByRole("heading", { name: "Inicio de sesión" })).toBeTruthy();
  });

  it("shows a friendly registration error and supports the register query parameter", async () => {
    window.history.replaceState({}, "", "/?register=true");
    vi.mocked(authApi.register).mockRejectedValue(new Error("offline"));
    render(<AuthScreen onAuthenticated={vi.fn()} onVerifiedAndAuthenticated={vi.fn()} />);
    expect(screen.getByRole("heading", { name: "Registro de usuario" })).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Nombre completo"), "Ana García");
    await userEvent.type(screen.getByLabelText("Correo electrónico"), "ana@example.test");
    await userEvent.type(screen.getByLabelText("Nombre de la clínica"), "Clínica Norte");
    await userEvent.type(screen.getByLabelText("Contraseña"), "secret");
    await userEvent.click(screen.getByRole("button", { name: "Registrar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
