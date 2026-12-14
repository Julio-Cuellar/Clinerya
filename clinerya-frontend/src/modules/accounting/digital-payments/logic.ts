import type { DigitalPaymentRow, DigitalPaymentsFilters } from "./types";

export function buildDigitalPaymentsQuery(filters: DigitalPaymentsFilters): URLSearchParams {
  const query = new URLSearchParams();
  if (filters.statuses.length) query.set("status", filters.statuses.join(","));
  if (filters.from) query.set("from", `${filters.from}T00:00:00Z`);
  if (filters.to) {
    const exclusiveTo = new Date(`${filters.to}T00:00:00Z`);
    exclusiveTo.setUTCDate(exclusiveTo.getUTCDate() + 1);
    query.set("to", exclusiveTo.toISOString());
  }
  const min = parseAmountCents(filters.minAmount);
  const max = parseAmountCents(filters.maxAmount);
  if (min !== null) query.set("minAmountCents", String(min));
  if (max !== null) query.set("maxAmountCents", String(max));
  if (filters.patientId.trim()) query.set("patientId", filters.patientId.trim());
  if (filters.requestId.trim()) query.set("requestId", filters.requestId.trim());
  if (filters.onlyErrors) query.set("onlyErrors", "true");
  query.set("page", String(filters.page));
  query.set("size", String(filters.size));
  return query;
}

function parseAmountCents(value: string): number | null {
  if (!value.trim()) return null;
  const amount = Number(value);
  return Number.isFinite(amount) ? Math.round(amount * 100) : null;
}

export function formatCents(cents: number): string {
  return new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN" }).format(cents / 100);
}

export function isDigitalPaymentError(row: Pick<DigitalPaymentRow, "status" | "failureReason" | "lastCauseCode" | "lastHttpStatus">): boolean {
  return Boolean(row.failureReason || row.lastCauseCode || row.lastHttpStatus) || ["UNKNOWN", "ISSUE_FAILED", "REVIEW_REQUIRED"].includes(row.status);
}

export function formatAge(seconds: number): string {
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} h ${minutes % 60} min`;
  return `${Math.floor(hours / 24)} d ${Math.floor((hours % 24) * 60 + minutes % 60)} min`;
}
