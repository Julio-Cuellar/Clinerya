import type { ClinicPlan } from "./types";

/**
 * Fase del plan de una clínica tal como la ve el titular en Plan y facturación:
 * sin plan, vigente (`active`), con un pago pendiente (`grace`) o vencido (`lapsed`).
 */
export type PlanPhase = "none" | "active" | "grace" | "lapsed";

export type StatusTone = "success" | "warning" | "danger" | "neutral";

/** Fase del plan. Un estado desconocido de un plan existente se trata como vigente. */
export function planPhase(plan: Pick<ClinicPlan, "hasPlan" | "status"> | null): PlanPhase {
  if (!plan?.hasPlan) return "none";
  if (plan.status === "GRACE") return "grace";
  if (plan.status === "LAPSED") return "lapsed";
  return "active";
}

/**
 * Solo se abre un Checkout nuevo sin una suscripción vigente: con plan activo o en gracia se
 * administra desde el portal de Stripe, para no crear una segunda suscripción (CLINYA-38).
 */
export function canCheckout(phase: PlanPhase): boolean {
  return phase === "none" || phase === "lapsed";
}

const LABELS: Record<PlanPhase, string> = {
  none: "Sin plan",
  active: "Activo",
  grace: "Pago pendiente",
  lapsed: "Vencido"
};

const TONES: Record<PlanPhase, StatusTone> = {
  none: "neutral",
  active: "success",
  grace: "warning",
  lapsed: "danger"
};

export function statusLabel(phase: PlanPhase): string {
  return LABELS[phase];
}

export function statusTone(phase: PlanPhase): StatusTone {
  return TONES[phase];
}
