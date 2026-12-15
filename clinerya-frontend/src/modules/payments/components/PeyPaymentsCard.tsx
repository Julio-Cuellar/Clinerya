import { useEffect, useId, useState, type FormEvent } from "react";
import { IconCopy, IconCreditCard } from "@tabler/icons-react";
import { ApiClientError, peySettingsApi } from "@shared/api/api";
import { publicWebhookUrl } from "@shared/utils/publicWebhookUrl";
import { peySettingsControls, peySettingsStatus, validatePeyCredentials } from "../logic/peySettings";
import type { PeyBankAccount, PeyConnectionTestResult, PeySecretKind, PeySettingsView } from "../types";
import { DepositPolicyForm } from "./DepositPolicyForm";

const connectionMessages: Record<PeyConnectionTestResult["status"], string> = {
  OK: "Pey aceptó la API key.",
  INVALID_KEY: "Pey rechazó la API key. Revisa la clave y vuelve a guardarla.",
  UNREACHABLE: "No se pudo contactar a Pey. Intenta de nuevo en unos minutos.",
  NOT_CONFIGURED: "Guarda una API key antes de probar la conexión."
};

function SecretField({ label, status, configured, value, onChange, removeLabel, onRemove, canManage, busy }: {
  label: string;
  status: string;
  configured: boolean;
  value: string;
  onChange: (value: string) => void;
  removeLabel: string;
  onRemove: () => void;
  canManage: boolean;
  busy: boolean;
}) {
  const id = useId();
  return (
    <div>
      <div className="pey-field-row">
        {canManage ? (
          <label className="field">
            <span>{label}</span>
            <input type="password" autoComplete="new-password" value={value} aria-describedby={id}
              disabled={busy} onChange={(event) => onChange(event.target.value)} />
          </label>
        ) : <strong>{label}</strong>}
        {canManage && configured && (
          <button className="btn ghost" type="button" aria-label={removeLabel} disabled={busy} onClick={onRemove}>
            Quitar
          </button>
        )}
      </div>
      <p id={id} className="wa-help">{status}</p>
    </div>
  );
}

export function PeyPaymentsCard({ clinicId, canManage }: { clinicId: string; canManage: boolean }) {
  // Al cambiar de clínica o permisos se descartan los borradores y las respuestas pendientes.
  return <PeyPaymentsSettings key={`${clinicId}:${canManage}`} clinicId={clinicId} canManage={canManage} />;
}

function PeyPaymentsSettings({ clinicId, canManage }: { clinicId: string; canManage: boolean }) {
  const titleId = useId();
  const activationHelpId = useId();
  const [view, setView] = useState<PeySettingsView | null>(null);
  const [bankAccounts, setBankAccounts] = useState<PeyBankAccount[] | null>(null);
  const [bankError, setBankError] = useState(false);
  const [forbidden, setForbidden] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [connectionTest, setConnectionTest] = useState<PeyConnectionTestResult["status"] | null>(null);
  const [apiKey, setApiKey] = useState("");
  const [webhookSecret, setWebhookSecret] = useState("");
  const [account, setAccount] = useState({ cashBankAccountId: "", peyAccountRef: "" });

  function adoptAccount(next: PeySettingsView) {
    setAccount({ cashBankAccountId: next.cashBankAccountId ?? "", peyAccountRef: next.peyAccountRef ?? "" });
  }

  useEffect(() => {
    let current = true;
    peySettingsApi.get(clinicId).then((next) => {
      if (!current) return;
      setView(next);
      adoptAccount(next);
      peySettingsApi.listBankAccounts(clinicId)
        .then((banks) => { if (current) setBankAccounts(banks); })
        .catch(() => { if (current) setBankError(true); });
    }).catch((caught) => {
      if (!current) return;
      if (caught instanceof ApiClientError && caught.status === 403) setForbidden(true);
      else setError("No se pudo cargar la configuración de Pey.");
    });
    return () => { current = false; };
  }, [clinicId]);

  async function run(action: () => Promise<void>, failure: string) {
    if (!canManage || busy) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      await action();
    } catch (caught) {
      setError(caught instanceof ApiClientError && caught.status === 403
        ? "Solo quien administra las integraciones puede cambiar esta configuración."
        : failure);
    } finally {
      setBusy(false);
    }
  }

  const header = (
    <div className="wa-row">
      <IconCreditCard size={24} stroke={1.6} aria-hidden="true" />
      <h3 id={titleId}>Cobros con Pey (CoDi)</h3>
    </div>
  );

  if (!view) {
    return (
      <section className="wa-card pey-settings" aria-labelledby={titleId}>
        {header}
        {forbidden ? <p role="status">Solo quien administra las integraciones puede consultar esta configuración.</p>
          : error ? <p className="alert error" role="alert">{error}</p>
          : <p role="status">Cargando la configuración de Pey…</p>}
      </section>
    );
  }

  const editable = canManage && !busy;
  const { active: savedActive, cashBankAccountId: savedBankId, peyAccountRef: savedPeyAccountRef } = view;
  const selectedBank = bankAccounts?.find(({ id }) => id === account.cashBankAccountId);
  const { canSaveAccount, canChangeActive, canTestConnection } = peySettingsControls(view, canManage, busy, Boolean(selectedBank));
  const status = peySettingsStatus(view);
  const webhookUrl = view.webhookPath ? publicWebhookUrl(view.webhookPath) : null;
  const storedBankUnavailable = account.cashBankAccountId && !selectedBank;
  const accountChanged = account.cashBankAccountId !== (savedBankId ?? "")
    || account.peyAccountRef.trim() !== (savedPeyAccountRef ?? "");
  let activationHelp = "";
  if (canManage && !view.canActivate) {
    activationHelp = "Para activar los cobros, guarda la API key, el secreto del webhook y la cuenta bancaria CoDi.";
  } else if (canManage && accountChanged) {
    activationHelp = "El interruptor usa la cuenta guardada. Guarda los cambios de cuenta para aplicarlos.";
  }

  function saveCredentials(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editable) return;
    const validation = validatePeyCredentials(apiKey, webhookSecret);
    if ("error" in validation) {
      setNotice("");
      setError(validation.error);
      return;
    }
    const { body } = validation;
    void run(async () => {
      try {
        setView(await peySettingsApi.updateCredentials(clinicId, body));
        setApiKey("");
        setWebhookSecret("");
        if (body.apiKey) setConnectionTest(null);
        setNotice("Credenciales guardadas.");
      } catch (caught) {
        if (caught instanceof ApiClientError && caught.status === 409) {
          setError("Esa API key ya está registrada en otra clínica.");
        } else if (caught instanceof ApiClientError && caught.status === 400) {
          setError("El formato de las credenciales no es válido. Revisa los campos y vuelve a guardar.");
        } else {
          throw caught;
        }
      }
    }, "No se pudieron guardar las credenciales.");
  }

  function saveAccount(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!canSaveAccount) return;
    const peyAccountRef = account.peyAccountRef.trim();
    void run(async () => {
      const next = await peySettingsApi.updateAccount(clinicId, {
        cashBankAccountId: account.cashBankAccountId,
        ...(peyAccountRef ? { peyAccountRef } : {}),
        active: savedActive
      });
      setView(next);
      adoptAccount(next);
      setNotice("Cuenta guardada.");
    }, "No se pudo guardar la cuenta CoDi. Revisa la cuenta seleccionada.");
  }

  function changeActive(active: boolean) {
    if (!canChangeActive || !savedBankId) return;
    void run(async () => {
      const next = await peySettingsApi.updateAccount(clinicId, {
        cashBankAccountId: savedBankId,
        ...(savedPeyAccountRef ? { peyAccountRef: savedPeyAccountRef } : {}),
        active
      });
      setView(next);
      setNotice(next.active ? "Cobros activados." : "Cobros desactivados.");
    }, "No se pudo cambiar el estado de los cobros.");
  }

  function testConnection() {
    if (!canTestConnection) return;
    setConnectionTest(null);
    void run(async () => {
      const result = await peySettingsApi.testConnection(clinicId);
      setConnectionTest(result.status);
      try {
        setView(await peySettingsApi.get(clinicId));
      } catch {
        setError("No se pudo actualizar el estado de verificación.");
      }
    }, "No se pudo completar la prueba de conexión.");
  }

  function removeSecret(kind: PeySecretKind) {
    if (!editable) return;
    const apiKeyRemoval = kind === "API_KEY";
    const question = apiKeyRemoval
      ? "¿Quitar la API key de Pey? Los cobros se desactivarán."
      : "¿Quitar el secreto del webhook? Ya no se podrán verificar los avisos de Pey.";
    if (!window.confirm(question)) return;
    void run(async () => {
      setView(await peySettingsApi.removeSecret(clinicId, kind));
      if (apiKeyRemoval) {
        setApiKey("");
        setConnectionTest(null);
      } else {
        setWebhookSecret("");
      }
      setNotice(apiKeyRemoval ? "API key eliminada. Los cobros quedaron desactivados." : "Secreto del webhook eliminado.");
    }, "No se pudo quitar la credencial.");
  }

  function rotateUrl() {
    if (!editable || !webhookUrl) return;
    if (!window.confirm("¿Rotar la URL del webhook? La URL actual dejará de funcionar. Pega la nueva en el portal de Pey.")) return;
    void run(async () => {
      setView(await peySettingsApi.rotateWebhookKey(clinicId));
      setNotice("URL renovada. Pega la nueva URL en el portal de Pey.");
    }, "No se pudo rotar la URL del webhook.");
  }

  async function copyUrl() {
    if (!webhookUrl) return;
    setError("");
    setNotice("");
    try {
      await navigator.clipboard.writeText(webhookUrl);
      setNotice("URL copiada.");
    } catch {
      setError("No se pudo copiar la URL. Selecciona el texto y cópialo a mano.");
    }
  }

  const keyStatus = view.hasApiKey ? `Configurada${view.apiKeyHint ? ` · ${view.apiKeyHint}` : ""}` : "Sin configurar";

  return (
    <section className="wa-card pey-settings" aria-labelledby={titleId}>
      {header}
      <div className="wa-actions" role="status">
        <span className={`wa-pill ${view.connectionVerifiedAt ? "ok" : "off"}`}>{status.connection}</span>
        <span className={`wa-pill ${view.webhookVerifiedAt ? "ok" : "off"}`}>{status.webhook}</span>
      </div>
      {!canManage && <p className="wa-help">Solo lectura.</p>}
      <div role="status">{busy ? "Procesando…" : notice}</div>
      {error && <p className="alert error" role="alert">{error}</p>}

      <form className="pey-settings-section" onSubmit={saveCredentials}>
        <h4>Credenciales de Pey</h4>
        {canManage && (
          <p className="wa-help">
            Crea una API key en el portal de Pey y guárdala aquí. Configura el webhook en esa key con la URL de abajo
            y pega aquí el secreto que te da Pey.
          </p>
        )}
        <div className="wa-grid">
          <SecretField label="API key de Pey" status={keyStatus} configured={view.hasApiKey}
            value={apiKey} onChange={setApiKey} removeLabel="Quitar API key de Pey" onRemove={() => removeSecret("API_KEY")}
            canManage={canManage} busy={busy} />
          <SecretField label="Secreto del webhook" status={view.hasWebhookSecret ? "Configurado" : "Sin configurar"}
            configured={view.hasWebhookSecret} value={webhookSecret} onChange={setWebhookSecret}
            removeLabel="Quitar secreto del webhook" onRemove={() => removeSecret("WEBHOOK_SECRET")}
            canManage={canManage} busy={busy} />
        </div>
        {canManage && (
          <div className="wa-actions">
            <button className="btn primary" type="submit" disabled={busy}>Guardar credenciales</button>
            <button className="btn" type="button" disabled={!canTestConnection} onClick={testConnection}>Probar conexión</button>
          </div>
        )}
        <div role="status">
          {connectionTest && (
            <p className={`wa-result${connectionTest === "OK" ? "" : " bad"}`}>{connectionMessages[connectionTest]}</p>
          )}
        </div>
      </form>

      <DepositPolicyForm clinicId={clinicId} canManage={canManage} peyAccountActive={view.active} />

      <div className="pey-settings-section">
        <h4>Webhook</h4>
        {webhookUrl ? (
          <div className="pey-field-row">
            <label className="field">
              <span>URL del webhook</span>
              <input className="wa-mono" value={webhookUrl} readOnly />
            </label>
            <button className="btn" type="button" disabled={busy} onClick={copyUrl}>
              <IconCopy size={15} aria-hidden="true" /> Copiar URL
            </button>
            {canManage && <button className="btn ghost" type="button" disabled={busy} onClick={rotateUrl}>Rotar URL</button>}
          </div>
        ) : <p className="wa-help">{canManage ? "Guarda la API key para generar la URL del webhook." : "URL pendiente de generar."}</p>}
      </div>

      <form className="pey-settings-section" onSubmit={saveAccount}>
        <h4>Cuenta para cobros CoDi</h4>
        {bankError && <p className="wa-help" role="alert">No se pudieron cargar las cuentas bancarias CoDi.</p>}
        {!bankAccounts && !bankError && <p className="wa-help" role="status">Cargando cuentas bancarias CoDi…</p>}
        {bankAccounts?.length === 0 && <p className="wa-help" role="status">No hay cuentas bancarias CoDi elegibles en Contabilidad.</p>}
        <div className="wa-grid">
          <label className="field">
            <span>Cuenta bancaria CoDi</span>
            <select value={account.cashBankAccountId} disabled={!editable || !bankAccounts?.length}
              onChange={(event) => setAccount({ ...account, cashBankAccountId: event.target.value })}>
              <option value="">Selecciona una cuenta</option>
              {storedBankUnavailable && (
                <option value={account.cashBankAccountId} disabled>
                  {bankAccounts ? "Cuenta guardada no elegible" : "Cuenta guardada"}
                </option>
              )}
              {bankAccounts?.map((bank) => <option key={bank.id} value={bank.id}>{bank.name}</option>)}
            </select>
          </label>
          <label className="field">
            <span>Cuenta de Pey (opcional)</span>
            <input value={account.peyAccountRef} disabled={!editable}
              onChange={(event) => setAccount({ ...account, peyAccountRef: event.target.value })} />
          </label>
        </div>
        {canManage && (
          <div className="wa-actions">
            <button className="btn primary" type="submit" disabled={!canSaveAccount}>Guardar cuenta</button>
          </div>
        )}
      </form>

      <div className="pey-settings-section">
        <div className="wa-actions">
          <label className="wa-switch">
            <input type="checkbox" role="switch" checked={view.active} disabled={!canChangeActive}
              aria-describedby={activationHelp ? activationHelpId : undefined}
              onChange={(event) => changeActive(event.target.checked)} />
            <span className="wa-switch-track" aria-hidden="true" />
            Cobros activos
          </label>
          <span className={`wa-pill ${view.active ? "ok" : "off"}`} role="status">{view.active ? "Activos" : "Desactivados"}</span>
        </div>
        {activationHelp && <p className="wa-help" id={activationHelpId}>{activationHelp}</p>}
      </div>
    </section>
  );
}
