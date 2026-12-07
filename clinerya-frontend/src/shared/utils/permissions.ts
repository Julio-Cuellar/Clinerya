import type { ModuleKey } from "@app/constants/modules";

/** Permiso que habilita crear o editar en cada módulo; los que no lo tienen no escriben desde su portada. */
const writePermissionByModule: Partial<Record<ModuleKey, string>> = {
  agenda: "MANAGE_AGENDA",
  pacientes: "MANAGE_PATIENTS",
  tratamientos: "MANAGE_TREATMENTS",
  caja: "MANAGE_CASH",
  inventario: "MANAGE_INVENTORY",
  personal: "MANAGE_STAFF",
  configuracion: "MANAGE_CLINIC",
  consultorios: "MANAGE_ROOMS",
  atencion: "MANAGE_PATIENT_CARE"
};

/**
 * Mientras los permisos no se conocen no se oculta nada: el backend sigue siendo quien decide.
 * Con el plan vencido (solo lectura) llegan únicamente los VIEW_*, así que las acciones de escritura se ocultan.
 */
export function hasPermission(permissions: readonly string[] | undefined, permission: string): boolean {
  return permissions === undefined || permissions.includes(permission);
}

export function canWriteModule(permissions: readonly string[] | undefined, moduleKey: ModuleKey): boolean {
  const required = writePermissionByModule[moduleKey];
  return required === undefined || hasPermission(permissions, required);
}
