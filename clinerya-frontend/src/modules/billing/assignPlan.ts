import type { AssignPlanRequest, PlanCode, PlanStatus } from "./types";

export interface AssignPlanForm {
  planCode: PlanCode;
  status: PlanStatus;
  extraUsers: number;
  extraStorageGib: number;
  reason: string;
}

export type AssignPlanResult = { ok: true; request: AssignPlanRequest } | { ok: false; error: string };

const GIB = 1024 ** 3;

/** Valida el formulario del selector de plan y lo convierte al cuerpo que espera el backend. */
export function buildAssignPlanRequest(form: AssignPlanForm): AssignPlanResult {
  if (!Number.isInteger(form.extraUsers) || form.extraUsers < 0) {
    return { ok: false, error: "Los usuarios extra deben ser un entero mayor o igual a 0." };
  }
  if (!Number.isFinite(form.extraStorageGib) || form.extraStorageGib < 0) {
    return { ok: false, error: "El almacenamiento extra debe ser mayor o igual a 0." };
  }
  return {
    ok: true,
    request: {
      planCode: form.planCode,
      status: form.status,
      extraUsers: form.extraUsers,
      extraStorageBytes: Math.round(form.extraStorageGib * GIB),
      reason: form.reason.trim() || "Prueba manual de plan"
    }
  };
}
