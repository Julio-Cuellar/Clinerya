// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiClientError, whatsAppSettingsApi } from "@shared/api/api";
import type { AgentSettings, ChannelSettingsView } from "../types";
import { AgentSelector } from "./AgentSelector";

vi.mock("@shared/api/api", async (importOriginal) => ({
  ...await importOriginal<typeof import("@shared/api/api")>(),
  whatsAppSettingsApi: { ...await importOriginal<typeof import("@shared/api/api")>().then((m) => m.whatsAppSettingsApi), updateAgent: vi.fn(), removeSecret: vi.fn() }
}));

const agents: AgentSettings[] = [
  { provider: "GEMINI", displayName: "Gemini", defaultModel: "gemini-4-hydrogen", models: [{ id: "gemini-4-hydrogen", displayName: "Gemini 4 Hydrogen" }], hasApiKey: true, apiKeyHint: "…ABCD", model: "gemini-2.5-flash", modelListed: false, verifiedAt: null, requiresDataNotice: false, dataNoticeAcceptedAt: null },
  { provider: "DEEPSEEK", displayName: "DeepSeek", defaultModel: "deepseek-flash", models: [{ id: "deepseek-flash", displayName: "DeepSeek Flash" }], hasApiKey: false, apiKeyHint: null, model: null, modelListed: true, verifiedAt: null, requiresDataNotice: true, dataNoticeAcceptedAt: null },
  { provider: "OPENROUTER", displayName: "OpenRouter", defaultModel: "meta-llama/llama-3.1-8b-instruct", models: [{ id: "meta-llama/llama-3.1-8b-instruct", displayName: "Llama 3.1 8B" }], hasApiKey: false, apiKeyHint: null, model: null, modelListed: true, verifiedAt: null, requiresDataNotice: true, dataNoticeAcceptedAt: null }
];
const view = { agents, activeAgent: null } as ChannelSettingsView;

describe("AgentSelector", () => {
  afterEach(() => { cleanup(); vi.resetAllMocks(); });

  it("shows only the chosen provider models and keeps write-only drafts separate", async () => {
    const onSaved = vi.fn();
    vi.mocked(whatsAppSettingsApi.updateAgent).mockResolvedValue(view);
    render(<AgentSelector clinicId="clinic-test" view={view} canManage onSaved={onSaved} />);
    const provider = screen.getByLabelText("Seleccionar agente");
    expect(Array.from((provider as HTMLSelectElement).options).map((option) => option.textContent)).toEqual(["Seleccionar agente", "Gemini", "DeepSeek", "OpenRouter"]);
    fireEvent.change(provider, { target: { value: "GEMINI" } });
    expect(screen.getByRole("option", { name: "gemini-2.5-flash (anterior)" })).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Clave de API"), { target: { value: "gemini_test_private" } });
    fireEvent.change(provider, { target: { value: "DEEPSEEK" } });
    expect(screen.getByLabelText<HTMLInputElement>("Clave de API").value).toBe("");
    fireEvent.change(provider, { target: { value: "GEMINI" } });
    expect(screen.getByLabelText<HTMLInputElement>("Clave de API").value).toBe("gemini_test_private");
    fireEvent.change(provider, { target: { value: "DEEPSEEK" } });
    fireEvent.change(screen.getByLabelText("Clave de API"), { target: { value: "deepseek_test_private" } });
    fireEvent.click(screen.getByRole("button", { name: "Guardar agente" }));
    expect(whatsAppSettingsApi.updateAgent).not.toHaveBeenCalled();
    fireEvent.click(screen.getByLabelText(/Los mensajes de los pacientes se envían a DeepSeek/));
    fireEvent.click(screen.getByRole("button", { name: "Guardar agente" }));
    expect(whatsAppSettingsApi.updateAgent).toHaveBeenCalledWith("clinic-test", {
      provider: "DEEPSEEK", model: "deepseek-flash", apiKey: "deepseek_test_private", acceptDataNotice: true
    });
    await waitFor(() => expect(onSaved).toHaveBeenCalledWith(view));
    expect(screen.queryByText("deepseek_test_private")).toBeNull();
  });

  it("uses catalog display names in the selector and data notice per agent", () => {
    render(<AgentSelector clinicId="clinic-test" view={view} canManage onSaved={vi.fn()} />);
    fireEvent.change(screen.getByLabelText("Seleccionar agente"), { target: { value: "OPENROUTER" } });
    expect(screen.getByText(/OpenRouter, un proveedor externo/)).toBeTruthy();
    expect(screen.getByText(/proveedores de modelos de terceros/)).toBeTruthy();
    expect(screen.queryByText(/se envían a DeepSeek/)).toBeNull();
  });

  it("hides provider errors and removes a configured key through the secret endpoint", async () => {
    const configured = { ...view, activeAgent: "GEMINI" as const, agents: [{ ...agents[0], hasApiKey: true }, agents[1]] };
    vi.mocked(whatsAppSettingsApi.updateAgent).mockRejectedValue(new Error("gemini_test_must_not_render"));
    vi.mocked(whatsAppSettingsApi.removeSecret).mockResolvedValue(configured);
    render(<AgentSelector clinicId="clinic-test" view={configured} canManage onSaved={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Guardar agente" }));
    expect((await screen.findByRole("alert")).textContent).toContain("No se pudo guardar el agente.");
    expect(screen.queryByText("gemini_test_must_not_render")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Quitar clave" }));
    await waitFor(() => expect(whatsAppSettingsApi.removeSecret).toHaveBeenCalledWith("clinic-test", "GEMINI_API_KEY"));
    expect((await screen.findByRole("status")).textContent).toContain("Clave eliminada.");
  });

  it("shows a safe API message when saving an agent fails", async () => {
    vi.mocked(whatsAppSettingsApi.updateAgent).mockRejectedValue(new ApiClientError("La conexión con DeepSeek no respondió.", 400));
    render(<AgentSelector clinicId="clinic-test" view={view} canManage onSaved={vi.fn()} />);
    fireEvent.change(screen.getByLabelText("Seleccionar agente"), { target: { value: "GEMINI" } });
    fireEvent.click(screen.getByRole("button", { name: "Guardar agente" }));
    expect((await screen.findByRole("alert")).textContent).toBe("La conexión con DeepSeek no respondió.");
  });
});
