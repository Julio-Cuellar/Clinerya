import type { PeyCredentialsUpdate, PeySettingsView } from "../types";

export function peySettingsStatus(view: PeySettingsView) {
  return {
    connection: view.connectionVerifiedAt ? "Conexión verificada" : "Sin verificar",
    webhook: view.webhookVerifiedAt ? "Webhook recibido" : "Esperando el primer aviso"
  };
}

function validWebhookSecret(value: string) {
  const prefix = "whsec_";
  if (!value.startsWith(prefix) || value.length === prefix.length) return false;
  try {
    atob(value.slice(prefix.length));
    return true;
  } catch {
    return false;
  }
}

export function validatePeyCredentials(
  apiKey: string,
  webhookSecret: string
): { body: PeyCredentialsUpdate } | { error: string } {
  if (!apiKey && !webhookSecret) return { error: "Escribe al menos una credencial." };
  if (/\s/.test(apiKey)) return { error: "La API key no puede contener espacios." };
  if (/\s/.test(webhookSecret)) return { error: "El secreto del webhook no puede contener espacios." };
  if (webhookSecret && !validWebhookSecret(webhookSecret)) {
    return { error: "El secreto del webhook debe empezar con whsec_ y contener un valor en Base64 válido." };
  }
  if (!apiKey) return { body: { webhookSecret } };
  return { body: webhookSecret ? { apiKey, webhookSecret } : { apiKey } };
}

export function peySettingsControls(
  view: PeySettingsView,
  canManage: boolean,
  busy: boolean,
  hasEligibleSelection: boolean
) {
  const editable = canManage && !busy;
  return {
    canSaveAccount: editable && hasEligibleSelection,
    canChangeActive: editable && view.canActivate && Boolean(view.cashBankAccountId),
    canTestConnection: editable && view.hasApiKey
  };
}
