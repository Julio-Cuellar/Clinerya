export type BillingReturnState = "success" | "cancelled";

/**
 * Estado con el que Stripe Checkout regresa al navegador. Es solo informativo: volver con
 * "success" no concede acceso; el plan se activa cuando el servidor recibe invoice.paid.
 */
export function billingReturnState(search: string): BillingReturnState | null {
  const value = new URLSearchParams(search).get("billing");
  return value === "success" || value === "cancelled" ? value : null;
}

/** Llave de idempotencia por intento de pago: un doble clic no crea dos sesiones. */
export function newIdempotencyKey(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID();
  }
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
}
