const key = (userId: string) => `clinicloud.clinic-setup-pending.${userId}`;

/**
 * El registro marca que la clínica aún no tiene sus datos. Vive en localStorage y no en estado de
 * React porque pagar en Stripe recarga la página: sin esto el titular se saltaría la configuración.
 */
export function markClinicSetupPending(userId: string): void {
  localStorage.setItem(key(userId), "1");
}

export function isClinicSetupPending(userId: string): boolean {
  return localStorage.getItem(key(userId)) === "1";
}

export function clearPendingClinicSetup(userId: string): void {
  localStorage.removeItem(key(userId));
}
