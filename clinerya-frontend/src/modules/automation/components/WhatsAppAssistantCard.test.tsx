// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { telegramSettingsApi, whatsAppSettingsApi } from "@shared/api/api";
import type { ChannelSettingsView } from "../types";
import { WhatsAppAssistantCard } from "./WhatsAppAssistantCard";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  whatsAppSettingsApi: { get: vi.fn(), testConnection: vi.fn(), updateWhatsApp: vi.fn(), updateAssistant: vi.fn(), updateTemplates: vi.fn(), setEnabled: vi.fn(), removeSecret: vi.fn(), regenerateVerifyToken: vi.fn() },
  telegramSettingsApi: { get: vi.fn() }
}));
vi.mock("./DoctorChannelsSection", () => ({ DoctorChannelsSection: () => null }));
vi.mock("./AssistantProfileSection", () => ({ AssistantProfileSection: () => null }));

const view: ChannelSettingsView = {
  whatsappPhoneNumberId: null, whatsappBusinessAccountId: null, accessTokenHint: null, appSecretHint: null,
  activeAgent: "DEEPSEEK", agents: [
    { provider: "GEMINI", displayName: "Gemini", defaultModel: "gemini-4-hydrogen", models: [], hasApiKey: false, apiKeyHint: null, model: null, modelListed: true, verifiedAt: null, requiresDataNotice: false, dataNoticeAcceptedAt: null },
    { provider: "DEEPSEEK", displayName: "DeepSeek", defaultModel: "deepseek-flash", models: [], hasApiKey: true, apiKeyHint: "…TEST", model: "deepseek-flash", modelListed: true, verifiedAt: null, requiresDataNotice: true, dataNoticeAcceptedAt: "2026-12-15T10:00:00" }
  ],
  promptMode: "DEFAULT", customPrompt: null, defaultPrompt: "Asistente", webhookPath: "/webhook", verifyToken: null,
  chatRetentionMonths: 12, enabled: false, whatsappVerifiedAt: null, missingToEnable: ["conectar WhatsApp o Telegram"],
  patientTemplateName: null, doctorTemplateName: null, templateLanguage: "es_MX"
};

describe("WhatsAppAssistantCard", () => {
  afterEach(() => { cleanup(); vi.resetAllMocks(); });

  it("adds channel cards, displays only tested results and shows activation requirements", async () => {
    vi.mocked(whatsAppSettingsApi.get).mockResolvedValue(view);
    vi.mocked(telegramSettingsApi.get).mockResolvedValue({ configured: false, botTokenHint: null, botUsername: null, webhookPath: null, webhookRegistered: false, verifiedAt: null, webhookVerifiedAt: null });
    vi.mocked(whatsAppSettingsApi.testConnection).mockResolvedValue({
      whatsappTested: false, whatsappOk: false, whatsappDetail: "", agentProvider: "DEEPSEEK", agentOk: true, agentDetail: "Prueba local"
    });
    render(<WhatsAppAssistantCard clinicId="clinic-test" canManage />);
    fireEvent.change(await screen.findByLabelText("Agregar canal"), { target: { value: "WHATSAPP" } });
    expect(await screen.findByLabelText("Phone Number ID")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Agregar canal"), { target: { value: "TELEGRAM" } });
    expect(await screen.findByRole("heading", { name: "Telegram" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Probar conexión" }));
    await waitFor(() => expect(whatsAppSettingsApi.testConnection).toHaveBeenCalledWith("clinic-test"));
    expect(await screen.findByText("DeepSeek conectado")).toBeTruthy();
    expect(screen.getByText("Prueba local")).toBeTruthy();
    expect(screen.queryByText(/WhatsApp conectado/)).toBeNull();
    expect(screen.getByText("Conectar WhatsApp o Telegram").closest("li")).toBeTruthy();
  });
});
