import type { PlanUsage, QuotaLevel, QuotaWarning } from "./types";

const WARNING_THRESHOLD = 80;
const MB = 1024 * 1024;
const GB = MB * 1024;

/** Porcentaje de uso (0-100). Nulo cuando el plan no pone tope. */
export function quotaPercent(used: number, limit: number | null): number | null {
  if (limit === null) return null;
  if (limit <= 0) return 100;
  return Math.min(100, Math.round((used / limit) * 100));
}

export function quotaLevel(used: number, limit: number | null): QuotaLevel {
  if (limit === null) return "ok";
  if (used >= limit) return "exceeded";
  return (quotaPercent(used, limit) ?? 0) >= WARNING_THRESHOLD ? "warning" : "ok";
}

export function formatStorage(bytes: number): string {
  if (bytes >= GB) {
    const gb = Math.round((bytes / GB) * 10) / 10;
    return `${gb} GB`;
  }
  return `${Math.round(bytes / MB)} MB`;
}

/** Cuotas cercanas o por encima de su tope; vacio si la clinica no tiene plan. */
export function quotaWarnings(usage: PlanUsage): QuotaWarning[] {
  if (!usage.hasPlan) return [];
  const candidates: QuotaWarning[] = [
    {
      type: "USERS",
      label: "Usuarios",
      level: quotaLevel(usage.collaborators, usage.userLimit),
      percent: quotaPercent(usage.collaborators, usage.userLimit)
    },
    {
      type: "ROOMS",
      label: "Consultorios",
      level: quotaLevel(usage.activeRooms, usage.roomLimit),
      percent: quotaPercent(usage.activeRooms, usage.roomLimit)
    },
    {
      type: "STORAGE",
      label: "Almacenamiento",
      level: quotaLevel(usage.storageBytes, usage.storageLimitBytes),
      percent: quotaPercent(usage.storageBytes, usage.storageLimitBytes)
    }
  ];
  return candidates.filter((candidate) => candidate.level !== "ok");
}
