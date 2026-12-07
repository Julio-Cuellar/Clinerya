import type { PlanCatalogItem, StoragePackage } from "./types";

/**
 * Paquete de almacenamiento que realmente se manda al checkout. El plan con almacenamiento
 * ilimitado no lo necesita y un paquete fuera del catálogo se descarta; el servidor vuelve a validar.
 */
export function checkoutStorageFor(
  plan: PlanCatalogItem | undefined,
  selectedGib: number,
  packages: StoragePackage[]
): number {
  if (!plan || plan.includedStorageBytes === null || selectedGib <= 0) return 0;
  return packages.some((pack) => pack.gib === selectedGib) ? selectedGib : 0;
}

export function storageOptionLabel(pack: StoragePackage): string {
  return `${pack.gib} GB · $${pack.monthlyMxn} al mes`;
}
