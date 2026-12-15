import { useEffect, useId, useState } from "react";
import { IconCopy } from "@tabler/icons-react";
import { ApiClientError, telegramSettingsApi } from "@shared/api/api";
import { publicWebhookUrl } from "@shared/utils/publicWebhookUrl";
import type { TelegramConnectionTestResult, TelegramSettingsView } from "../types";

const empty: TelegramSettingsView = {
  configured: false, botTokenHint: null, botUsername: null, webhookPath: null,
  webhookRegistered: false, verifiedAt: null, webhookVerifiedAt: null
};
const apiMessage = (caught: unknown, fallback: string) =>
  caught instanceof ApiClientError && caught.message.trim() ? caught.message : fallback;

export function TelegramChannelCard({ clinicId, canManage }: { clinicId: string; canManage: boolean }) {
  const tokenHelpId = useId();
  const [view, setView] = useState<TelegramSettingsView | null>(null);
  const [token, setToken] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [test, setTest] = useState<TelegramConnectionTestResult | null>(null);

  const refresh = async () => setView(await telegramSettingsApi.get(clinicId));
  useEffect(() => {
    let current = true;
    telegramSettingsApi.get(clinicId).then((next) => { if (current) setView(next); })
      .catch(() => { if (current) setError("No se pudo cargar Telegram."); });
    return () => { current = false; };
  }, [clinicId]);

  const run = async (action: () => Promise<unknown>, success: string) => {
    if (!canManage || busy) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const result = await action();
      if (result && typeof result === "object" && "configured" in result) setView(result as TelegramSettingsView);
      else await refresh();
      setNotice(success);
    } catch (caught) { setError(apiMessage(caught, "No se pudo completar la operación de Telegram. Revisa la configuración e intenta de nuevo.")); }
    finally { setBusy(false); }
  };

  const saveToken = () => {
    if (!token) { setError("Escribe el token del bot."); return; }
    void run(async () => {
      const next = await telegramSettingsApi.updateCredentials(clinicId, { botToken: token });
      setToken(""); setTest(null); return next;
    }, "Token guardado. Conecta el webhook.");
  };
  const connect = () => void run(() => telegramSettingsApi.connect(clinicId), "Webhook conectado.");
  const rotate = () => {
    if (!window.confirm("La URL actual dejará de funcionar. Tendrás que actualizar el webhook. ¿Rotar URL?")) return;
    void run(() => telegramSettingsApi.rotateWebhookKey(clinicId), "URL rotada y webhook actualizado.");
  };
  const remove = () => {
    if (!window.confirm("Se quitará el bot y se eliminará su webhook. ¿Continuar?")) return;
    void run(() => telegramSettingsApi.remove(clinicId), "Canal de Telegram eliminado.");
  };
  const testConnection = async () => {
    setBusy(true); setError(""); setNotice("");
    try { setTest(await telegramSettingsApi.testConnection(clinicId)); }
    catch (caught) { setError(apiMessage(caught, "No se pudo probar Telegram. Intenta de nuevo.")); }
    finally { setBusy(false); }
  };
  const copyWebhook = async () => {
    try {
      await navigator.clipboard.writeText(webhookUrl);
      setNotice("URL copiada."); setError("");
    } catch { setError("No se pudo copiar; selecciona la URL y cópiala a mano."); }
  };
  const webhookUrl = view?.webhookPath ? publicWebhookUrl(view.webhookPath) : "";
  const status = !view?.configured ? "Sin configurar" : view.webhookVerifiedAt ? "Webhook recibido" : view.webhookRegistered && (view.verifiedAt || test?.ok) ? "Conectado" : "Sin configurar";

  if (!view) return <section className="wa-card" aria-label="Canal Telegram"><p role="status">{error || "Cargando Telegram…"}</p></section>;
  return <section className="wa-card" aria-labelledby="telegram-title">
    <div className="wa-card-head"><div><h3 id="telegram-title">Telegram</h3><p className="wa-help">Conecta un bot de Telegram con el asistente de la clínica.</p></div><span className="wa-pill info">{status}</span></div>
    {error && <p className="alert error" role="alert">{error}</p>}
    {notice && <p className="alert success" role="status">{notice}</p>}
    {canManage && <div className="wa-grid">
      <div>
        <div className="wa-row" style={{ alignItems: "flex-end" }}>
          <label className="field"><span>Token del bot</span><input type="password" autoComplete="new-password" value={token} disabled={busy} aria-describedby={tokenHelpId} onChange={(event) => setToken(event.target.value)} /></label>
          {view.configured && <button className="btn ghost" type="button" disabled={busy} onClick={remove}>Quitar</button>}
        </div>
        <p className="wa-help" id={tokenHelpId}>{view.configured ? `Configurado${view.botTokenHint ? ` · ${view.botTokenHint}` : ""}${view.botUsername ? ` · ${view.botUsername}` : ""}. El token no se vuelve a mostrar.` : "Sin configurar. El token no se volverá a mostrar."}</p>
        <div className="wa-row end"><button className="btn primary" type="button" disabled={busy || !token} onClick={saveToken}>Guardar token</button></div>
      </div>
      {webhookUrl && <div className="wa-row" style={{ alignItems: "flex-end", flexWrap: "wrap" }}>
        <label className="field"><span>URL del webhook de Telegram</span><input className="wa-mono" readOnly value={webhookUrl} /></label>
        <button className="btn" type="button" disabled={busy} onClick={() => void copyWebhook()}><IconCopy size={15} aria-hidden="true" /> Copiar URL</button>
      </div>}
    </div>}
    {canManage && view.configured && <div className="wa-row end" style={{ flexWrap: "wrap" }}>
      <button className="btn" type="button" disabled={busy} onClick={connect}>Conectar</button>
      <button className="btn primary" type="button" disabled={busy || !view.webhookRegistered} onClick={() => void testConnection()}>Probar conexión</button>
      <button className="btn ghost" type="button" disabled={busy} onClick={rotate}>Rotar URL</button>
    </div>}
    {test && <div className={`wa-result${test.ok ? "" : " bad"}`} role="status"><strong>{test.ok ? "Conectado" : "Telegram no respondió bien"}</strong><span className="wa-sub">{test.detail}</span></div>}
    {!canManage && <p className="wa-help">Solo quien administra las integraciones puede cambiar esta configuración.</p>}
  </section>;
}
