/** Configuración por clínica. Solo incluye indicadores y una pista enmascarada de las credenciales. */
export interface PeySettingsView {
  hasApiKey: boolean;
  apiKeyHint: string | null;
  hasWebhookSecret: boolean;
  webhookPath: string | null;
  peyAccountRef: string | null;
  cashBankAccountId: string | null;
  active: boolean;
  canActivate: boolean;
  /** Instantes ISO-8601 del servidor, o null mientras estén pendientes. */
  connectionVerifiedAt: string | null;
  webhookVerifiedAt: string | null;
}

/** Cada campo omitido conserva la credencial guardada. */
export type PeyCredentialsUpdate =
  | { apiKey: string; webhookSecret?: string }
  | { apiKey?: string; webhookSecret: string };

export interface PeyAccountUpdate {
  peyAccountRef?: string;
  cashBankAccountId: string;
  active: boolean;
}

export type PeySecretKind = "API_KEY" | "WEBHOOK_SECRET";

export interface PeyConnectionTestResult {
  status: "OK" | "INVALID_KEY" | "UNREACHABLE" | "NOT_CONFIGURED";
  message: string;
}

export interface PeyBankAccount {
  id: string;
  name: string;
}

export type DepositPolicyMode = "FIXED" | "PERCENT";
export interface DepositPolicyLimits {
  maxFixedAmountCents: number;
  minQrTtlSeconds: number;
  maxQrTtlSeconds: number;
}
export interface DepositPolicyView extends DepositPolicyLimits {
  enabled: boolean;
  mode: DepositPolicyMode;
  fixedAmountCents: number | null;
  percentBasisPoints: number | null;
  qrTtlSeconds: number;
}
export interface DepositPolicyUpdate {
  enabled: boolean;
  mode: DepositPolicyMode;
  fixedAmountCents: number | null;
  percentBasisPoints: number | null;
  qrTtlSeconds: number;
}
