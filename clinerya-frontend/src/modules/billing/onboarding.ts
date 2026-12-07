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
  // Sin plan no hay nada que ver: se elige uno. Con el plan vencido (LAPSED) la clínica sigue
  // abierta en solo lectura, así que no se bloquea al titular ni se le pide editar datos.
  if (!input.hasPlan) return "choose-plan";
  return planActive && input.setupPending ? "clinic-setup" : "app";
}

export interface ReadOnlyNotice {
  message: string;
  /** Solo el titular puede pagar de nuevo. */
  canReactivate: boolean;
}

/** Aviso permanente del modo solo lectura (plan vencido); `null` si no aplica. */
export function readOnlyNotice(input: { isOwner: boolean; hasPlan: boolean; planStatus: string | null }): ReadOnlyNotice | null {
  if (!input.hasPlan || input.planStatus !== "LAPSED") return null;
  return input.isOwner
    ? { message: "Tu plan venció y la clínica está en modo solo lectura: puedes consultar tu información, pero no editarla. Reactiva tu suscripción para volver a trabajar.", canReactivate: true }
    : { message: "El plan de la clínica venció y está en modo solo lectura. Pide al titular que reactive la suscripción para volver a editar.", canReactivate: false };
}
