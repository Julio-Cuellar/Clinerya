/**
 * Textos de la prueba gratuita. La prueba de 14 días solo aplica a la primera suscripción de una clínica,
 * así que solo se promete cuando el servidor confirmó que sigue disponible (`true`). Mientras se consulta
 * (`null`) o si ya la usó (`false`) se ofrece la suscripción sin mencionar ninguna prueba.
 */
export type TrialAvailability = boolean | null;

export function trialIntro(trial: TrialAvailability): string {
  return trial === true
    ? "Incluye 14 días de prueba. Registras tu tarjeta ahora y no se te cobra hasta que termine la prueba; puedes cancelar antes. Precios en MXN por mes, sin IVA."
    : "Precios en MXN por mes, sin IVA. Puedes cancelar cuando quieras.";
}

export function planButtonLabel(trial: TrialAvailability, planName: string): string {
  return trial === true ? `Empezar prueba de 14 días con ${planName}` : `Suscribirme a ${planName}`;
}

export function payButtonLabel(trial: TrialAvailability): string {
  return trial === true ? "Pagar con Stripe (14 días de prueba)" : "Pagar con Stripe";
}

export function noPlanIntro(trial: TrialAvailability): string {
  return trial === true
    ? "Esta clínica todavía no tiene un plan activo. Elige un plan para comenzar tu prueba de 14 días."
    : "Esta clínica todavía no tiene un plan activo. Elige un plan para continuar.";
}
