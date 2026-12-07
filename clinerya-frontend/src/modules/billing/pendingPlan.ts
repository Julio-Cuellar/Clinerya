import type { PlanCode } from "./types";

const PLAN_CODES: readonly PlanCode[] = ["PLUS", "PRO", "MAX"];
const linkKey = "clinicloud.pending-plan";
const userKey = (userId: string) => `clinicloud.pending-plan.${userId}`;

function asPlanCode(value: string | null | undefined): PlanCode | null {
  const normalized = value?.trim().toUpperCase();
  return PLAN_CODES.find((code) => code === normalized) ?? null;
}

/** Plan del enlace de registro (`/?register=true&plan=PRO`); un valor desconocido se ignora, nunca elige precio. */
export function parsePlanParam(search: string): PlanCode | null {
  return asPlanCode(new URLSearchParams(search).get("plan"));
}

/**
 * Guarda el plan del enlace. Vive en localStorage y no en estado de React porque registrarse, verificar
 * el correo y pagar en Stripe pueden recargar la página.
 */
export function rememberPendingPlan(plan: PlanCode | null): void {
  if (plan) localStorage.setItem(linkKey, plan);
}

/** Pasa el plan recordado al usuario que acaba de verificar su correo. Se puede reclamar una sola vez. */
export function claimPendingPlan(userId: string): void {
  const plan = asPlanCode(localStorage.getItem(linkKey));
  localStorage.removeItem(linkKey);
  if (plan) localStorage.setItem(userKey(userId), plan);
}

export function pendingPlanFor(userId: string): PlanCode | null {
  return asPlanCode(localStorage.getItem(userKey(userId)));
}

/** Se borra al iniciar el pago: si Stripe devuelve «cancelado», el titular vuelve a la elección de plan. */
export function clearPendingPlan(userId: string): void {
  localStorage.removeItem(userKey(userId));
}
