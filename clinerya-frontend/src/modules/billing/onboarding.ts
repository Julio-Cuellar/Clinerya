import type { BillingReturnState } from "./billingReturn";

export type OnboardingStage = "choose-plan" | "confirming" | "payment-success" | "clinic-setup" | "app";

export interface OnboardingInput {
  /** Solo el titular de la clínica puede pagar; al resto nunca se le bloquea el acceso aquí. */
  isOwner: boolean;
  hasPlan: boolean;
  planStatus: string | null;
  /** Estado con el que Stripe devolvió al navegador. Es informativo: el plan solo lo activa el webhook. */
  returnState: BillingReturnState | null;
  setupPending: boolean;
  paymentAcknowledged: boolean;
}

/**
 * Decide qué pantalla toca al entrar. Se calcula siempre desde el estado del servidor y del
 * navegador, no desde estado en memoria, para que sobreviva a la ida y vuelta a Stripe sin
 * pedir iniciar sesión otra vez. Orden: planes → pago → datos de la clínica → aplicación.
 */
export function resolveOnboardingStage(input: OnboardingInput): OnboardingStage {
  if (!input.isOwner) return "app";

  const planActive = input.hasPlan && input.planStatus !== "LAPSED";

  if (input.returnState === "success") {
    if (!planActive) return "confirming";
    if (!input.paymentAcknowledged) return "payment-success";
  }
  if (!planActive) return "choose-plan";
  return input.setupPending ? "clinic-setup" : "app";
}
