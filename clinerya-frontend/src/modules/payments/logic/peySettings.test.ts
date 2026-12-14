import { describe, expect, it } from "vitest";
import type { PeySettingsView } from "../types";
import { peySettingsControls, peySettingsStatus, validatePeyCredentials } from "./peySettings";

const initial: PeySettingsView = {
  hasApiKey: false,
  apiKeyHint: null,
  hasWebhookSecret: false,
  webhookPath: null,
  peyAccountRef: null,
  cashBankAccountId: null,
  active: false,
  canActivate: false,
  connectionVerifiedAt: null,
  webhookVerifiedAt: null
};

describe("peySettingsStatus", () => {
  it("labels connection and webhook verification independently", () => {
    const verifiedAt = "2026-12-12T18:00:00Z";
    expect(peySettingsStatus(initial)).toEqual({
      connection: "Sin verificar",
      webhook: "Esperando el primer aviso"
    });
    expect(peySettingsStatus({ ...initial, connectionVerifiedAt: verifiedAt })).toEqual({
      connection: "Conexión verificada",
      webhook: "Esperando el primer aviso"
    });
    expect(peySettingsStatus({ ...initial, webhookVerifiedAt: verifiedAt })).toEqual({
      connection: "Sin verificar",
      webhook: "Webhook recibido"
    });
  });
});

describe("validatePeyCredentials", () => {
  it("requires a change and rejects whitespace without trimming credentials", () => {
    expect(validatePeyCredentials("", "")).toMatchObject({ error: "Escribe al menos una credencial." });
    expect(validatePeyCredentials("pey_test_ clave", "")).toMatchObject({
      error: "La API key no puede contener espacios."
    });
    expect(validatePeyCredentials("", " whsec_dGVzdA==")).toMatchObject({
      error: "El secreto del webhook no puede contener espacios."
    });
  });

  it.each(["dGVzdA==", "whsec_", "whsec_A", "whsec_dGVz#A=="])(
    "rejects invalid webhook secret format (%s)",
    (secret) => {
      expect(validatePeyCredentials("", secret)).toMatchObject({
        error: "El secreto del webhook debe empezar con whsec_ y contener un valor en Base64 válido."
      });
    }
  );

  it("includes only the entered fields in the update", () => {
    const apiKey = "pey_test_clave";
    const webhookSecret = "whsec_dGVzdA==";
    expect(validatePeyCredentials(apiKey, "")).toEqual({ body: { apiKey } });
    expect(validatePeyCredentials("", webhookSecret)).toEqual({ body: { webhookSecret } });
    expect(validatePeyCredentials(apiKey, webhookSecret)).toEqual({ body: { apiKey, webhookSecret } });
  });
});

describe("peySettingsControls", () => {
  const ready = { ...initial, hasApiKey: true, hasWebhookSecret: true, canActivate: true, cashBankAccountId: "bank-1" };

  it("allows account setup before activation and needs only the API key to test", () => {
    expect(peySettingsControls(initial, true, false, true)).toEqual({
      canSaveAccount: true, canChangeActive: false, canTestConnection: false
    });
    expect(peySettingsControls({ ...initial, hasApiKey: true }, true, false, false)).toEqual({
      canSaveAccount: false, canChangeActive: false, canTestConnection: true
    });
  });

  it("honors the server activation flag and disables mutations when read-only or busy", () => {
    expect(peySettingsControls(ready, true, false, true)).toEqual({
      canSaveAccount: true, canChangeActive: true, canTestConnection: true
    });
    expect(peySettingsControls({ ...ready, canActivate: false }, true, false, true).canChangeActive).toBe(false);
    for (const [canManage, busy] of [[false, false], [true, true]]) {
      expect(peySettingsControls(ready, canManage, busy, true)).toEqual({
        canSaveAccount: false, canChangeActive: false, canTestConnection: false
      });
    }
  });
});
