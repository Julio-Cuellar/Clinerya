// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { UserProfile } from "@modules/auth/types";
import { SettingsScreen } from "./SettingsScreen";

const peyCard = vi.hoisted(() => vi.fn());

vi.mock("@modules/payments/components/PeyPaymentsCard", () => ({
  PeyPaymentsCard: (props: { clinicId: string; canManage: boolean }) => {
    peyCard(props);
    return <div>Cobros con Pey (CoDi)</div>;
  }
}));

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    staffApi: { ...actual.staffApi, list: vi.fn() },
    integrationsApi: {
      ...actual.integrationsApi,
      getGoogleCalendarStatus: vi.fn(), getGoogleCalendarAuthorizationUrl: vi.fn(),
      disconnectGoogleCalendar: vi.fn(), updateGoogleCalendarPreferences: vi.fn()
    },
    authApi: { ...actual.authApi, changePassword: vi.fn(), updateTheme: vi.fn() },
    systemConfigsApi: { ...actual.systemConfigsApi, getConfig: vi.fn(), updateConfig: vi.fn(), downloadBackup: vi.fn() }
  };
});

vi.mock("@modules/clinics/components/ClinicConfigurationPanel", () => ({
  ClinicConfigurationPanel: ({ clinicId }: { clinicId?: string }) => <div>Clinic panel {clinicId}</div>
}));

const user = {
  id: "u1", fullName: "Ana Díaz", email: "ana@example.com", phone: "5550102030", active: true,
  clinics: [{ id: "c1", name: "Clínica Central" }]
} as UserProfile;

function renderSettings(profile = user) {
  const setTheme = vi.fn();
  const setColorPalette = vi.fn();
  render(<SettingsScreen clinicId="c1" userId="u1" user={profile} theme="light" setTheme={setTheme} colorPalette="default" setColorPalette={setColorPalette} />);
  return { setTheme, setColorPalette };
}

describe("SettingsScreen workflows", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.staffApi.list).mockResolvedValue([{ staffId: "s1", userId: "u1" }] as never);
    vi.mocked(api.integrationsApi.getGoogleCalendarStatus).mockResolvedValue({ connected: false } as never);
    vi.mocked(api.authApi.changePassword).mockResolvedValue(undefined as never);
    vi.mocked(api.authApi.updateTheme).mockResolvedValue(undefined as never);
    vi.mocked(api.systemConfigsApi.getConfig).mockResolvedValue({ value: "180" } as never);
    vi.mocked(api.systemConfigsApi.updateConfig).mockResolvedValue(undefined as never);
    vi.mocked(api.systemConfigsApi.downloadBackup).mockResolvedValue(new Blob(["backup"]));
  });
  afterEach(cleanup);

  it("shows account details, changes theme and selects a color palette", async () => {
    const { setTheme, setColorPalette } = renderSettings();
    expect(screen.getByText("Ana Díaz")).toBeTruthy();
    expect(screen.getByText("ana@example.com")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Apariencia" }));
    await userEvent.click(screen.getByRole("button", { name: /Oscuro/ }));
    await userEvent.click(screen.getByRole("button", { name: /Azul Real/ }));
    expect(setTheme).toHaveBeenCalledWith("dark");
    expect(api.authApi.updateTheme).toHaveBeenCalledWith("DARK");
    expect(setColorPalette).toHaveBeenCalledWith("blue");
  });

  it("validates new passwords and updates them when they match", async () => {
    renderSettings();
    await userEvent.click(screen.getByRole("button", { name: "Seguridad" }));
    let [currentPassword, newPassword, confirmPassword] = Array.from(document.querySelectorAll<HTMLInputElement>('input[type="password"]'));
    await userEvent.type(currentPassword, "old-password");
    await userEvent.type(newPassword, "short");
    await userEvent.type(confirmPassword, "different");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar Contraseña" }));
    expect(screen.getByText("Las contraseñas nuevas no coinciden.")).toBeTruthy();
    expect(api.authApi.changePassword).not.toHaveBeenCalled();

    [currentPassword, newPassword, confirmPassword] = Array.from(document.querySelectorAll<HTMLInputElement>('input[type="password"]'));
    await userEvent.clear(currentPassword);
    await userEvent.clear(newPassword);
    await userEvent.clear(confirmPassword);
    await userEvent.type(currentPassword, "old-password");
    await userEvent.type(newPassword, "new-password");
    await userEvent.type(confirmPassword, "new-password");
    await userEvent.click(screen.getByRole("button", { name: "Actualizar Contraseña" }));
    await waitFor(() => expect(api.authApi.changePassword).toHaveBeenCalledWith({ currentPassword: "old-password", newPassword: "new-password" }));
    expect(await screen.findByText("Contraseña cambiada exitosamente.")).toBeTruthy();
  });

  it("loads and saves backup retention and starts a manual backup", async () => {
    renderSettings();
    await userEvent.click(screen.getByRole("button", { name: "Respaldos del Sistema" }));
    await waitFor(() => expect(api.systemConfigsApi.getConfig).toHaveBeenCalledWith("backup_retention_days"));
    await userEvent.selectOptions(await screen.findByLabelText("Días de retención de respaldos"), "730");
    await userEvent.click(screen.getByRole("button", { name: "Guardar Configuración" }));
    await waitFor(() => expect(api.systemConfigsApi.updateConfig).toHaveBeenCalledWith("backup_retention_days", "730", "Días de retención para backups locales"));
    expect(await screen.findByText("Configuración de respaldos guardada exitosamente.")).toBeTruthy();
    const createUrl = vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:backup");
    const revokeUrl = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);
    await userEvent.click(screen.getByRole("button", { name: "Generar y Descargar Respaldo Ahora" }));
    await waitFor(() => expect(api.systemConfigsApi.downloadBackup).toHaveBeenCalled());
    expect(createUrl).toHaveBeenCalled();
    expect(revokeUrl).toHaveBeenCalledWith("blob:backup");
  });

  it("updates connected Google Calendar preferences and disconnects", async () => {
    vi.mocked(api.integrationsApi.getGoogleCalendarStatus).mockResolvedValue({ connected: true, email: "calendar@example.com", importPastEvents: false } as never);
    renderSettings();
    await userEvent.click(screen.getByRole("button", { name: "Integraciones" }));
    expect(await screen.findByText("Sincronizado con la cuenta: calendar@example.com")).toBeTruthy();
    const importToggle = screen.getByLabelText("Importar citas históricas/pasadas desde Google Calendar");
    await userEvent.click(importToggle);
    await waitFor(() => expect(api.integrationsApi.updateGoogleCalendarPreferences).toHaveBeenCalledWith("c1", "s1", { importPastEvents: true }));
    await userEvent.click(screen.getByRole("button", { name: "Desconectar" }));
    await waitFor(() => expect(api.integrationsApi.disconnectGoogleCalendar).toHaveBeenCalledWith("c1", "s1"));
    expect(await screen.findByText("Vincula tu agenda médica de la clínica con tu cuenta de Google Calendar.")).toBeTruthy();
  });

  it.each([
    ["MANAGE_INTEGRATIONS", true],
    ["MANAGE_CODI_PAYMENTS", false],
    ["MANAGE_AGENDA", false]
  ])("mounts Pey in clinic integrations with %s (canManage = %s)", async (permission, canManage) => {
    const permissions = [permission];
    renderSettings({ ...user, clinics: [{ ...user.clinics[0], permissions }] });
    expect(peyCard).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Integraciones" }));
    expect(peyCard).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: /Pagos y cobros/ }));
    expect(screen.getByText("Cobros con Pey (CoDi)")).toBeTruthy();
    expect(peyCard).toHaveBeenLastCalledWith({ clinicId: "c1", canManage });
  });

  it("offers Google Calendar connection options and displays authorization errors", async () => {
    vi.mocked(api.integrationsApi.getGoogleCalendarAuthorizationUrl).mockRejectedValue(new Error("oauth unavailable"));
    renderSettings();
    await userEvent.click(screen.getByRole("button", { name: "Integraciones" }));
    await userEvent.click(await screen.findByRole("button", { name: "Conectar" }));
    await userEvent.click(screen.getByRole("button", { name: /Solo citas próximas/ }));
    // El panel de WhatsApp (sin mocks aqui) tambien muestra el mensaje generico: se busca la alerta de Google.
    const messages = await screen.findAllByText("Ocurrió un error inesperado.");
    expect(messages.some((node) => node.classList.contains("alert"))).toBe(true);
    expect(api.integrationsApi.getGoogleCalendarAuthorizationUrl).toHaveBeenCalledWith("c1", "s1", false);
  });
});
