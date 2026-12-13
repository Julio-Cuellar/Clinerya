// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiClientError, depositPolicyApi, peySettingsApi } from "@shared/api/api";
import type { PeySettingsView } from "../types";
import { PeyPaymentsCard } from "./PeyPaymentsCard";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  peySettingsApi: {
    get: vi.fn(),
    listBankAccounts: vi.fn(),
    updateCredentials: vi.fn(),
    updateAccount: vi.fn(),
    removeSecret: vi.fn(),
    rotateWebhookKey: vi.fn(),
    testConnection: vi.fn()
  },
  depositPolicyApi: {
    get: vi.fn(), save: vi.fn()
  }
}));

const empty: PeySettingsView = {
  hasApiKey: false, apiKeyHint: null, hasWebhookSecret: false, webhookPath: null,
  peyAccountRef: null, cashBankAccountId: null, active: false, canActivate: false,
  connectionVerifiedAt: null, webhookVerifiedAt: null
};
const webhookPath = "/api/v1/public/payments/pey/webhook/" + "a".repeat(43);
const bank = { id: "00000000-0000-4000-8000-000000000001", name: "Cuenta CoDi de prueba" };
const credentialsSaved = { ...empty, hasApiKey: true, apiKeyHint: "****ab12", hasWebhookSecret: true, webhookPath };
const ready = { ...credentialsSaved, cashBankAccountId: bank.id, canActivate: true };
const button = (name: string) => screen.getByRole<HTMLButtonElement>("button", { name });

describe("PeyPaymentsCard", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    vi.mocked(peySettingsApi.get).mockResolvedValue(empty);
    vi.mocked(peySettingsApi.listBankAccounts).mockResolvedValue([bank]);
    vi.mocked(depositPolicyApi.get).mockResolvedValue({ enabled: false, mode: "FIXED", fixedAmountCents: null,
      percentBasisPoints: null, qrTtlSeconds: 900, maxFixedAmountCents: 500000,
      minQrTtlSeconds: 360, maxQrTtlSeconds: 1800 });
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it("validates write-only inputs, clears them after saving and exposes the returned webhook URL", async () => {
    vi.mocked(peySettingsApi.updateCredentials).mockResolvedValue(credentialsSaved);
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    expect(screen.getByRole("status").textContent).toContain("Cargando");
    const apiKey = await screen.findByLabelText<HTMLInputElement>("API key de Pey");
    const secret = screen.getByLabelText<HTMLInputElement>("Secreto del webhook");
    expect(apiKey.type).toBe("password");
    expect(secret.type).toBe("password");
    expect(screen.queryByLabelText("URL del webhook")).toBeNull();

    fireEvent.click(button("Guardar credenciales"));
    expect(screen.getByRole("alert").textContent).toContain("Escribe al menos una credencial.");
    fireEvent.change(apiKey, { target: { value: "pey_test_clave_ab12" } });
    fireEvent.change(secret, { target: { value: "dGVzdA==" } });
    fireEvent.click(button("Guardar credenciales"));
    expect(screen.getByRole("alert").textContent).toContain("whsec_");
    expect(peySettingsApi.updateCredentials).not.toHaveBeenCalled();

    fireEvent.change(secret, { target: { value: "whsec_dGVzdA==" } });
    fireEvent.click(button("Guardar credenciales"));
    expect(peySettingsApi.updateCredentials).toHaveBeenCalledWith(
      "clinic-test", { apiKey: "pey_test_clave_ab12", webhookSecret: "whsec_dGVzdA==" }
    );
    const url = await screen.findByLabelText<HTMLInputElement>("URL del webhook");
    expect(url.value).toBe(window.location.origin + webhookPath);
    expect(apiKey.value).toBe("");
    expect(secret.value).toBe("");
    expect(screen.getByText(/Configurada.*ab12/)).toBeTruthy();
    expect(screen.getByText("Configurado")).toBeTruthy();
  });

  it("saves the eligible accounting account and activates or pauses with the saved data", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValue(credentialsSaved);
    vi.mocked(peySettingsApi.updateAccount)
      .mockResolvedValueOnce(ready)
      .mockResolvedValueOnce({ ...ready, active: true })
      .mockResolvedValueOnce(ready);
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    const bankSelect = await screen.findByLabelText("Cuenta bancaria CoDi");
    const active = screen.getByRole<HTMLInputElement>("switch", { name: "Cobros activos" });
    expect(active.disabled).toBe(true);
    expect(button("Guardar cuenta").disabled).toBe(true);

    await screen.findByRole("option", { name: bank.name });
    fireEvent.change(bankSelect, { target: { value: bank.id } });
    expect(active.disabled).toBe(true);
    fireEvent.click(button("Guardar cuenta"));
    await waitFor(() => expect(active.disabled).toBe(false));
    expect(peySettingsApi.updateAccount).toHaveBeenNthCalledWith(1, "clinic-test", {
      cashBankAccountId: bank.id, active: false
    });

    fireEvent.change(screen.getByLabelText("Cuenta de Pey (opcional)"), { target: { value: "cuenta-borrador" } });
    const unsavedHelp = screen.getByText("El interruptor usa la cuenta guardada. Guarda los cambios de cuenta para aplicarlos.");
    expect(active.getAttribute("aria-describedby")).toBe(unsavedHelp.id);
    fireEvent.click(active);
    await waitFor(() => expect(active.checked).toBe(true));
    expect(peySettingsApi.updateAccount).toHaveBeenNthCalledWith(2, "clinic-test", {
      cashBankAccountId: bank.id, active: true
    });
    expect(screen.getByLabelText<HTMLInputElement>("Cuenta de Pey (opcional)").value).toBe("cuenta-borrador");

    fireEvent.click(active);
    await waitFor(() => expect(active.checked).toBe(false));
    expect(peySettingsApi.updateAccount).toHaveBeenNthCalledWith(3, "clinic-test", {
      cashBankAccountId: bank.id, active: false
    });
  });

  it("tests the stored API key and refreshes verification from the server", async () => {
    vi.mocked(peySettingsApi.get)
      .mockResolvedValueOnce({ ...ready, hasWebhookSecret: false, canActivate: false })
      .mockResolvedValueOnce({ ...ready, connectionVerifiedAt: "2026-12-12T18:00:00Z" });
    vi.mocked(peySettingsApi.testConnection).mockResolvedValue({ status: "OK", message: "Prueba local" });
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.click(await screen.findByRole("button", { name: "Probar conexión" }));
    expect(peySettingsApi.testConnection).toHaveBeenCalledWith("clinic-test");
    expect(await screen.findByText("Conexión verificada")).toBeTruthy();
    expect(screen.getByText("Esperando el primer aviso")).toBeTruthy();
    expect(screen.getByText("Pey aceptó la API key.").closest('[role="status"]')).toBeTruthy();
  });

  it("keeps a successful test result when refreshing verification fails", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValueOnce(ready).mockRejectedValueOnce(new Error("offline"));
    vi.mocked(peySettingsApi.testConnection).mockResolvedValue({ status: "OK", message: "Prueba local" });
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.click(await screen.findByRole("button", { name: "Probar conexión" }));
    expect(await screen.findByText("Pey aceptó la API key.")).toBeTruthy();
    expect((await screen.findByRole("alert")).textContent).toBe("No se pudo actualizar el estado de verificación.");
  });

  it.each([
    ["INVALID_KEY", "Pey rechazó la API key. Revisa la clave y vuelve a guardarla."],
    ["UNREACHABLE", "No se pudo contactar a Pey. Intenta de nuevo en unos minutos."],
    ["NOT_CONFIGURED", "Guarda una API key antes de probar la conexión."]
  ] as const)("announces a safe message when the connection result is %s", async (status, message) => {
    vi.mocked(peySettingsApi.get).mockResolvedValue(ready);
    vi.mocked(peySettingsApi.testConnection).mockResolvedValue({ status, message: "pey_test_no_mostrar" });
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.click(await screen.findByRole("button", { name: "Probar conexión" }));
    expect((await screen.findByText(message)).closest('[role="status"]')).toBeTruthy();
    expect(screen.queryByText("pey_test_no_mostrar")).toBeNull();
  });

  it("copies the URL and rotates it only after confirmation", async () => {
    const newPath = webhookPath.replace(/a{43}$/, "b".repeat(43));
    vi.mocked(peySettingsApi.get).mockResolvedValue(ready);
    vi.mocked(peySettingsApi.rotateWebhookKey).mockResolvedValue({ ...ready, webhookPath: newPath });
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    const writeText = vi.fn().mockResolvedValue(undefined);
    const savedClipboard = Object.getOwnPropertyDescriptor(navigator, "clipboard");
    Object.defineProperty(navigator, "clipboard", { configurable: true, value: { writeText } });
    try {
      render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
      const url = await screen.findByLabelText<HTMLInputElement>("URL del webhook");
      fireEvent.click(button("Copiar URL"));
      expect(writeText).toHaveBeenCalledWith(window.location.origin + webhookPath);
      expect(await screen.findByText("URL copiada.")).toBeTruthy();
      fireEvent.click(button("Rotar URL"));
      expect(peySettingsApi.rotateWebhookKey).not.toHaveBeenCalled();
      fireEvent.click(button("Rotar URL"));
      expect(confirm).toHaveBeenLastCalledWith(expect.stringContaining("dejará de funcionar"));
      await waitFor(() => expect(url.value).toBe(window.location.origin + newPath));
    } finally {
      if (savedClipboard) Object.defineProperty(navigator, "clipboard", savedClipboard);
      else Reflect.deleteProperty(navigator, "clipboard");
    }
  });

  it("requires confirmation for each secret and adopts the deactivated state after deleting the API key", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValue({ ...ready, active: true });
    vi.mocked(peySettingsApi.removeSecret)
      .mockResolvedValueOnce({ ...ready, hasApiKey: false, apiKeyHint: null, canActivate: false })
      .mockResolvedValueOnce({ ...empty, webhookPath, cashBankAccountId: bank.id });
    vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValue(true);
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    const removeKey = await screen.findByRole("button", { name: "Quitar API key de Pey" });
    fireEvent.click(removeKey);
    expect(peySettingsApi.removeSecret).not.toHaveBeenCalled();
    fireEvent.click(removeKey);
    expect(peySettingsApi.removeSecret).toHaveBeenCalledWith("clinic-test", "API_KEY");
    const active = screen.getByRole<HTMLInputElement>("switch", { name: "Cobros activos" });
    await waitFor(() => expect(active.checked).toBe(false));
    expect(active.disabled).toBe(true);
    fireEvent.click(button("Quitar secreto del webhook"));
    expect(peySettingsApi.removeSecret).toHaveBeenCalledWith("clinic-test", "WEBHOOK_SECRET");
    expect(await screen.findByText("Secreto del webhook eliminado.")).toBeTruthy();
  });

  it("announces duplicate keys without displaying server error details", async () => {
    vi.mocked(peySettingsApi.updateCredentials).mockRejectedValue(new ApiClientError("pey_test_no_mostrar", 409));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("API key de Pey"), { target: { value: "pey_test_otra" } });
    fireEvent.click(button("Guardar credenciales"));
    expect((await screen.findByRole("alert")).textContent).toBe("Esa API key ya está registrada en otra clínica.");
    expect(screen.queryByText("pey_test_no_mostrar")).toBeNull();
  });

  it.each([
    [400, "El formato de las credenciales no es válido. Revisa los campos y vuelve a guardar."],
    [403, "Solo quien administra las integraciones puede cambiar esta configuración."],
    [500, "No se pudieron guardar las credenciales."]
  ])("announces a safe message when saving credentials returns %s", async (status, message) => {
    vi.mocked(peySettingsApi.updateCredentials).mockRejectedValue(new ApiClientError("pey_test_no_mostrar", status));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("API key de Pey"), { target: { value: "pey_test_nueva" } });
    fireEvent.click(button("Guardar credenciales"));
    expect((await screen.findByRole("alert")).textContent).toBe(message);
    expect(screen.queryByText("pey_test_no_mostrar")).toBeNull();
  });

  it("renders a read-only view without credential inputs or editing actions", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValue(ready);
    render(<PeyPaymentsCard clinicId="clinic-test" canManage={false} />);
    expect(await screen.findByText("Solo lectura.")).toBeTruthy();
    expect(screen.getByText(/Configurada.*ab12/)).toBeTruthy();
    expect(screen.queryByLabelText("API key de Pey")).toBeNull();
    expect(screen.queryByLabelText("Secreto del webhook")).toBeNull();
    expect(screen.queryByRole("button", { name: /Guardar|Quitar|Rotar|Probar/ })).toBeNull();
    expect(screen.getByRole<HTMLInputElement>("switch", { name: "Cobros activos" }).disabled).toBe(true);
  });

  it("shows the permission message on 403 and does not request bank accounts", async () => {
    vi.mocked(peySettingsApi.get).mockRejectedValue(new ApiClientError("forbidden", 403));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage={false} />);
    expect(await screen.findByText("Solo quien administra las integraciones puede consultar esta configuración.")).toBeTruthy();
    expect(peySettingsApi.listBankAccounts).not.toHaveBeenCalled();
    expect(screen.queryByLabelText("URL del webhook")).toBeNull();
  });

  it("keeps credentials editable when bank accounts cannot load", async () => {
    vi.mocked(peySettingsApi.listBankAccounts).mockRejectedValue(new Error("offline"));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    expect(await screen.findByText("No se pudieron cargar las cuentas bancarias CoDi.")).toBeTruthy();
    expect(button("Guardar cuenta").disabled).toBe(true);
    expect(button("Guardar credenciales").disabled).toBe(false);
  });

  it("labels a previously saved bank account that is no longer eligible", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValue({ ...ready, canActivate: false });
    vi.mocked(peySettingsApi.listBankAccounts).mockResolvedValue([]);
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    expect(await screen.findByText("No hay cuentas bancarias CoDi elegibles en Contabilidad.")).toBeTruthy();
    const stored = screen.getByRole<HTMLOptionElement>("option", { name: "Cuenta guardada no elegible" });
    expect(stored.selected).toBe(true);
    expect(stored.disabled).toBe(true);
    expect(button("Guardar cuenta").disabled).toBe(true);
  });

  it("announces load errors without displaying server details", async () => {
    vi.mocked(peySettingsApi.get).mockRejectedValue(new ApiClientError("pey_test_no_mostrar", 500));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    expect((await screen.findByRole("alert")).textContent).toBe("No se pudo cargar la configuración de Pey.");
    expect(peySettingsApi.listBankAccounts).not.toHaveBeenCalled();
  });

  it("clears credential drafts when switching clinics", async () => {
    const { rerender } = render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("API key de Pey"), { target: { value: "pey_test_clinica_uno" } });
    rerender(<PeyPaymentsCard clinicId="clinic-test-2" canManage />);
    expect((await screen.findByLabelText<HTMLInputElement>("API key de Pey")).value).toBe("");
    expect(peySettingsApi.get).toHaveBeenLastCalledWith("clinic-test-2");
  });

  it("renders the deposit form, disables enabling without the active CoDi account, and displays backend errors", async () => {
    vi.mocked(depositPolicyApi.save).mockRejectedValue(new ApiClientError("Primero guarda la cuenta bancaria CoDi de la clínica.", 400));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    const toggle = await screen.findByRole<HTMLInputElement>("switch", { name: "Exigir anticipo" });
    expect(toggle.disabled).toBe(true);
    expect(screen.getByText("El anticipo genera cobros reales con tu cuenta de Pey.")).toBeTruthy();
    expect(screen.getByText("Guarda y activa la cuenta bancaria CoDi de la clínica para habilitar el anticipo.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Monto (MXN)"), { target: { value: "150.50" } });
    fireEvent.click(button("Guardar anticipo"));
    expect(await screen.findByText("Primero guarda la cuenta bancaria CoDi de la clínica.")).toBeTruthy();
  });

  it("converts fixed pesos and percentage to integer API units", async () => {
    vi.mocked(peySettingsApi.get).mockResolvedValue(ready);
    vi.mocked(depositPolicyApi.save).mockImplementation(async (_clinic, body) => ({
      enabled: body.enabled, mode: body.mode, fixedAmountCents: body.fixedAmountCents,
      percentBasisPoints: body.percentBasisPoints, qrTtlSeconds: body.qrTtlSeconds,
      maxFixedAmountCents: 500000, minQrTtlSeconds: 360, maxQrTtlSeconds: 1800
    }));
    render(<PeyPaymentsCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("Monto (MXN)"), { target: { value: "150.50" } });
    fireEvent.click(button("Guardar anticipo"));
    await waitFor(() => expect(depositPolicyApi.save).toHaveBeenCalledWith("clinic-test", expect.objectContaining({ fixedAmountCents: 15050, qrTtlSeconds: 900 })));
    fireEvent.change(screen.getByLabelText("Modo"), { target: { value: "PERCENT" } });
    fireEvent.change(screen.getByLabelText("Porcentaje (%)"), { target: { value: "12.5" } });
    fireEvent.click(button("Guardar anticipo"));
    await waitFor(() => expect(depositPolicyApi.save).toHaveBeenLastCalledWith("clinic-test", expect.objectContaining({ percentBasisPoints: 1250, fixedAmountCents: null })));
  });
});
