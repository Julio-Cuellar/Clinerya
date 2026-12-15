import { useId, useState } from "react";
import { ApiClientError, whatsAppSettingsApi } from "@shared/api/api";
import type { AgentProvider, AgentSettings, ChannelSettingsView } from "../types";

/** Solo para lectores de pantalla: la app no define `.sr-only`, así que el estilo va en línea. */
const SR_ONLY = { position: "absolute", width: 1, height: 1, margin: -1, padding: 0, overflow: "hidden", clip: "rect(0 0 0 0)", whiteSpace: "nowrap", border: 0 } as const;

const SECRET_KIND: Record<AgentProvider, "GEMINI_API_KEY" | "DEEPSEEK_API_KEY" | "OPENROUTER_API_KEY"> = {
  GEMINI: "GEMINI_API_KEY", DEEPSEEK: "DEEPSEEK_API_KEY", OPENROUTER: "OPENROUTER_API_KEY"
};
const PROVIDERS: AgentProvider[] = ["GEMINI", "DEEPSEEK", "OPENROUTER"];
const apiMessage = (caught: unknown, fallback: string) =>
  caught instanceof ApiClientError && caught.message.trim() ? caught.message : fallback;

export function AgentSelector({ clinicId, view, canManage, onSaved }: {
  clinicId: string; view: ChannelSettingsView; canManage: boolean; onSaved: (view: ChannelSettingsView) => void;
}) {
  const agents = Array.isArray(view.agents) ? view.agents : [];
  const noticeId = useId();
  const providerHelpId = useId();
  const secretHelpId = useId();
  const [provider, setProvider] = useState<AgentProvider | "">(view.activeAgent ?? "");
  const [models, setModels] = useState<Record<AgentProvider, string>>(() => Object.fromEntries(PROVIDERS.map((provider) => {
    const agent = agents.find((candidate) => candidate.provider === provider);
    return [provider, agent?.model ?? agent?.defaultModel ?? ""];
  })) as Record<AgentProvider, string>);
  const [keys, setKeys] = useState<Record<AgentProvider, string>>({ GEMINI: "", DEEPSEEK: "", OPENROUTER: "" });
  const [accepted, setAccepted] = useState<Record<AgentProvider, boolean>>({ GEMINI: false, DEEPSEEK: false, OPENROUTER: false });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [status, setStatus] = useState("");
  const agent = provider ? agents.find((item) => item.provider === provider) : undefined;

  const save = async () => {
    if (!agent || !canManage || busy) return;
    if (agent.requiresDataNotice && !agent.dataNoticeAcceptedAt && !accepted[agent.provider]) {
      setError("Acepta el aviso de transferencia de datos antes de guardar.");
      return;
    }
    setBusy(true); setError(""); setStatus("");
    try {
      const next = await whatsAppSettingsApi.updateAgent(clinicId, {
        provider: agent.provider,
        model: models[agent.provider],
        ...(keys[agent.provider] ? { apiKey: keys[agent.provider] } : {}),
        ...(agent.requiresDataNotice && !agent.dataNoticeAcceptedAt ? { acceptDataNotice: true } : {})
      });
      setKeys((current) => ({ ...current, [agent.provider]: "" }));
      setStatus("Agente guardado. Vuelve a probar la conexión antes de activarlo.");
      onSaved(next);
    } catch (caught) { setError(apiMessage(caught, "No se pudo guardar el agente. Revisa la selección e intenta de nuevo.")); }
    finally { setBusy(false); }
  };

  const removeKey = async () => {
    if (!agent || !canManage || busy) return;
    setBusy(true); setError(""); setStatus("");
    try {
      onSaved(await whatsAppSettingsApi.removeSecret(clinicId, SECRET_KIND[agent.provider]));
      setKeys((current) => ({ ...current, [agent.provider]: "" }));
      setStatus("Clave eliminada.");
    } catch (caught) { setError(apiMessage(caught, "No se pudo quitar la clave del agente.")); }
    finally { setBusy(false); }
  };

  return (
    <section className="wa-card" aria-labelledby="agent-selector-title">
      <h3 id="agent-selector-title">Agente de IA</h3>
      {error && <p role="alert" className="alert error">{error}</p>}
      {status && <p role="status" className="alert success">{status}</p>}
      {agents.length === 0 && <p role="status" className="alert warning">El servidor no devolvió proveedores de IA. La sección de canales sigue disponible, pero revisa la versión del backend.</p>}
      <div className="wa-grid">
        <label className="field">
          <span>Seleccionar agente</span>
          <select value={provider} aria-describedby={providerHelpId} disabled={!canManage || busy} onChange={(event) => setProvider(event.target.value as AgentProvider | "")}>
            <option value="">Seleccionar agente</option>
            {agents.map((item) => <option key={item.provider} value={item.provider}>{item.displayName}</option>)}
          </select>
        </label>
        <span id={providerHelpId} style={SR_ONLY}>Elige un agente; sus modelos y claves se mantienen separados.</span>
        {agent && <AgentFields agent={agent} model={models[agent.provider]} onModelChange={(model) => setModels((old) => ({ ...old, [agent.provider]: model }))}
          apiKey={keys[agent.provider]} onKeyChange={(apiKey) => setKeys((old) => ({ ...old, [agent.provider]: apiKey }))}
          disabled={!canManage || busy} secretHelpId={secretHelpId} noticeId={noticeId}
          onRemove={removeKey}
          accepted={accepted[agent.provider] || Boolean(agent.dataNoticeAcceptedAt)}
          onAccept={(value) => setAccepted((old) => ({ ...old, [agent.provider]: value }))} />}
      </div>
    {agent && canManage && <div className="wa-row end"><button className="btn primary" type="button" disabled={busy} onClick={() => void save()}>Guardar agente</button></div>}
    </section>
  );
}

function AgentFields({ agent, model, onModelChange, apiKey, onKeyChange, disabled, secretHelpId, noticeId, accepted, onAccept, onRemove }: {
  agent: AgentSettings; model: string; onModelChange: (value: string) => void; apiKey: string; onKeyChange: (value: string) => void;
  disabled: boolean; secretHelpId: string; noticeId: string; accepted: boolean; onAccept: (value: boolean) => void; onRemove: () => void;
}) {
  const modelHelpId = useId();
  const agentModels = Array.isArray(agent.models) ? agent.models : [];
  const knownModel = agentModels.some((option) => option.id === model);
  return <>
    <label className="field"><span>Modelo</span>
      <select value={model} aria-describedby={modelHelpId} disabled={disabled} onChange={(event) => onModelChange(event.target.value)}>
        {!knownModel && model && <option value={model}>{model} (anterior)</option>}
        {agentModels.map((option) => <option key={option.id} value={option.id}>{option.displayName}</option>)}
      </select>
      {!agent.modelListed && <span className="wa-help">El modelo guardado ya no está en el catálogo. Al guardar debes elegir uno de la lista.</span>}
    </label>
    <span id={modelHelpId} style={SR_ONLY}>Modelos disponibles para {agent.displayName}.</span>
    <div>
      <div className="wa-row" style={{ alignItems: "flex-end" }}>
        <label className="field"><span>Clave de API</span>
          <input type="password" autoComplete="new-password" value={apiKey} disabled={disabled} aria-describedby={secretHelpId}
            onChange={(event) => onKeyChange(event.target.value)} />
        </label>
        {agent.hasApiKey && !disabled && <button className="btn ghost" type="button" aria-label="Quitar clave" onClick={onRemove}>Quitar</button>}
      </div>
      <p className="wa-help" id={secretHelpId}>{agent.hasApiKey ? `Configurada · ${agent.apiKeyHint ?? "terminación oculta"}` : "Sin configurar"}. La clave no se vuelve a mostrar.</p>
    </div>
    {agent.requiresDataNotice && !agent.dataNoticeAcceptedAt && <label className="wa-check" style={{ alignItems: "flex-start" }}>
      <input type="checkbox" checked={accepted} disabled={disabled} aria-describedby={noticeId} onChange={(event) => onAccept(event.target.checked)} />
      <span id={noticeId}>Los mensajes de los pacientes se envían a {agent.displayName}, un proveedor externo.{agent.provider === "OPENROUTER" ? " OpenRouter puede reenviar los mensajes a proveedores de modelos de terceros." : ""} Incluye esto en tu aviso de privacidad.</span>
    </label>}
  </>;
}
