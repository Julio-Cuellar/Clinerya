import type { DepositPolicyLimits, DepositPolicyMode, DepositPolicyUpdate } from "../types";

export interface DepositDraft { enabled: boolean; mode: DepositPolicyMode; value: string; qrMinutes: string }
export function fixedAmountToCents(value: string): number | null {
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return null;
  const [whole, fraction = ""] = value.split(".");
  const cents = BigInt(whole) * 100n + BigInt((fraction + "00").slice(0, 2));
  return cents <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(cents) : null;
}
export function percentToBasisPoints(value: string): number | null {
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return null;
  const [whole, fraction = ""] = value.split(".");
  const points = BigInt(whole) * 100n + BigInt((fraction + "00").slice(0, 2));
  return points <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(points) : null;
}
export function centsToFixedAmount(cents: number): string {
  const value = BigInt(cents);
  return `${value / 100n}.${String(value % 100n).padStart(2, "0")}`;
}
export function basisPointsToPercent(points: number): string {
  const value = BigInt(points);
  return `${value / 100n}.${String(value % 100n).padStart(2, "0")}`;
}
/** Ejemplo informativo sobre un precio de referencia de $800.00, con half-up a centavos. */
export function percentExample(points: number | null, baseCents = 80_000): string | null {
  if (points == null || !Number.isSafeInteger(points) || points < 1 || points > 10_000
      || !Number.isSafeInteger(baseCents) || baseCents < 0) return null;
  const amountCents = (BigInt(baseCents) * BigInt(points) + 5_000n) / 10_000n;
  return `${basisPointsToPercent(points)} % de $${centsToFixedAmount(baseCents)} = $${centsToFixedAmount(Number(amountCents))}`;
}
export function validateDepositDraft(draft: DepositDraft, limits: DepositPolicyLimits):
  { body: DepositPolicyUpdate } | { error: string } {
  const minutes = /^\d+$/.test(draft.qrMinutes) ? Number(draft.qrMinutes) : NaN;
  const seconds = minutes * 60;
  if (!Number.isSafeInteger(seconds) || seconds < limits.minQrTtlSeconds || seconds > limits.maxQrTtlSeconds)
    return { error: `La vigencia debe estar entre ${limits.minQrTtlSeconds / 60} y ${limits.maxQrTtlSeconds / 60} minutos.` };
  if (draft.mode === "FIXED") {
    const cents = fixedAmountToCents(draft.value);
    if (cents === null || cents <= 0 || cents > limits.maxFixedAmountCents)
      return { error: "Ingresa un monto mayor a $0 y dentro del límite CoDi, con hasta 2 decimales." };
    return { body: { enabled: draft.enabled, mode: "FIXED", fixedAmountCents: cents, percentBasisPoints: null, qrTtlSeconds: seconds } };
  }
  const points = percentToBasisPoints(draft.value);
  if (points === null || points < 1 || points > 10000)
    return { error: "Ingresa un porcentaje entre 0.01 % y 100 %, con hasta 2 decimales." };
  return { body: { enabled: draft.enabled, mode: "PERCENT", fixedAmountCents: null, percentBasisPoints: points, qrTtlSeconds: seconds } };
}
