// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiClientError, telegramSettingsApi } from "@shared/api/api";
import { TelegramChannelCard } from "./TelegramChannelCard";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  telegramSettingsApi: { get: vi.fn(), updateCredentials: vi.fn(), connect: vi.fn(), testConnection: vi.fn(), rotateWebhookKey: vi.fn(), remove: vi.fn() }
}));

const empty = { configured: false, botTokenHint: null, botUsername: null, webhookPath: null, webhookRegistered: false, verifiedAt: null, webhookVerifiedAt: null };

describe("TelegramChannelCard", () => {
  afterEach(() => { cleanup(); vi.resetAllMocks(); });

  it("saves a write-only token, connects and rotates the webhook URL after confirmation", async () => {
    vi.mocked(telegramSettingsApi.get).mockResolvedValue(empty);
    const webhookPath = `/api/v1/public/telegram/webhook/${"a".repeat(43)}`;
    vi.mocked(telegramSettingsApi.updateCredentials).mockResolvedValue({ ...empty, configured: true, botTokenHint: "…TEST", botUsername: "@test_bot", webhookPath });
    vi.mocked(telegramSettingsApi.connect).mockResolvedValue({ ...empty, configured: true, botTokenHint: "…TEST", botUsername: "@test_bot", webhookPath, webhookRegistered: true });
    vi.mocked(telegramSettingsApi.testConnection).mockResolvedValue({ ok: true, detail: "@test_bot conectado y con webhook activo" });
    vi.mocked(telegramSettingsApi.rotateWebhookKey).mockResolvedValue({ ...empty, configured: true, botTokenHint: "…TEST", botUsername: "@test_bot", webhookPath: webhookPath.replace(/a{43}$/, "b".repeat(43)), webhookRegistered: true });
    vi.mocked(telegramSettingsApi.remove).mockResolvedValue(empty);
    vi.spyOn(window, "confirm").mockReturnValue(true);
    const writeText = vi.fn().mockResolvedValue(undefined);
    const savedClipboard = Object.getOwnPropertyDescriptor(navigator, "clipboard");
    Object.defineProperty(navigator, "clipboard", { configurable: true, value: { writeText } });
    try {
    render(<TelegramChannelCard clinicId="clinic-test" canManage />);
    const token = await screen.findByLabelText("Token del bot");
    expect(token.getAttribute("type")).toBe("password");
    fireEvent.change(token, { target: { value: "123456:TEST-fake" } });
    fireEvent.click(screen.getByRole("button", { name: "Guardar token" }));
    await waitFor(() => expect(telegramSettingsApi.updateCredentials).toHaveBeenCalledWith("clinic-test", { botToken: "123456:TEST-fake" }));
    expect(await screen.findByLabelText("URL del webhook de Telegram")).toHaveProperty("value", window.location.origin + webhookPath);
    expect(screen.queryByText("123456:TEST-fake")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Copiar URL" }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(window.location.origin + webhookPath));
    fireEvent.click(screen.getByRole("button", { name: "Conectar" }));
    await waitFor(() => expect(telegramSettingsApi.connect).toHaveBeenCalledWith("clinic-test"));
    fireEvent.click(screen.getByRole("button", { name: "Probar conexión" }));
    expect(await screen.findByRole("status")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Rotar URL" }));
    expect(window.confirm).toHaveBeenCalled();
    await waitFor(() => expect(telegramSettingsApi.rotateWebhookKey).toHaveBeenCalledWith("clinic-test"));
    fireEvent.click(screen.getByRole("button", { name: "Quitar" }));
    await waitFor(() => expect(telegramSettingsApi.remove).toHaveBeenCalledWith("clinic-test"));
    } finally {
      if (savedClipboard) Object.defineProperty(navigator, "clipboard", savedClipboard);
      else Reflect.deleteProperty(navigator, "clipboard");
    }
  });

  it("shows a safe API message when saving a token fails", async () => {
    vi.mocked(telegramSettingsApi.get).mockResolvedValue(empty);
    vi.mocked(telegramSettingsApi.updateCredentials).mockRejectedValue(new ApiClientError(
      "Telegram rechazó el token del bot. Revisa que sea el que te dio @BotFather.", 400
    ));
    render(<TelegramChannelCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("Token del bot"), { target: { value: "123456:TEST-fake" } });
    fireEvent.click(screen.getByRole("button", { name: "Guardar token" }));
    expect((await screen.findByRole("alert")).textContent).toBe("Telegram rechazó el token del bot. Revisa que sea el que te dio @BotFather.");
  });
});
