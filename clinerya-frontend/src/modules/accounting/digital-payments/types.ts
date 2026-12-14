export const digitalPaymentStatuses = ["QUEUED", "ASSESSING", "ISSUING", "ISSUED", "UNKNOWN", "ISSUE_FAILED", "REVIEW_REQUIRED", "RISK_PENDING", "EXPIRED", "CANCELLED", "CLOSED", "PAID"] as const;
export type DigitalPaymentStatus = typeof digitalPaymentStatuses[number];
export type TimelineSource = "STATUS" | "JOB" | "PEY_CALL" | "RECEIPT" | "EVENT" | "MESSAGE" | "WEBHOOK" | "FRAUD" | "CASE" | "ACTION" | "LEDGER";
export type TimelineSeverity = "INFO" | "WARN" | "ERROR";

export interface DigitalPaymentRow {
  intentId: string; requestId: string; patientId: string; status: DigitalPaymentStatus | string; attemptNumber: number;
  amountCents: number; channel: string; failureReason: string | null; lastCauseCode: string | null; lastHttpStatus: number | null;
  jobState: string | null; createdAt: string; updatedAt: string; expiresAt: string | null;
}
export interface DigitalPaymentsPage { rows: DigitalPaymentRow[]; total: number; page: number; size: number }
export interface DigitalPaymentsSummary {
  byStatus: Record<string, number>; readyJobs: number; inFlightJobs: number; oldestReadyAgeSeconds: number; openCases: number;
}
export interface PaymentTimelineEntry {
  at: string; source: TimelineSource | string; code: string; severity: TimelineSeverity | string; title: string; detail: string | null;
}
export interface AllowedAction { kind: string; enabled: boolean; reason: string }
export type PaymentStaffActionStatus = "REQUESTED" | "COMPLETED" | "REJECTED";
export interface PaymentStaffActionResponse { actionId: string; status: PaymentStaffActionStatus }
export interface PaymentStaffActionView {
  actionId: string; kind: string; status: PaymentStaffActionStatus; outcomeCode: string | null;
  createdAt: string; updatedAt: string;
}
export interface DigitalPaymentDetail {
  row: DigitalPaymentRow; maskedChargeRef: string | null; errorSummary: string | null; messagesAvailable: boolean;
  timeline: PaymentTimelineEntry[]; allowedActions: AllowedAction[];
}
export interface DigitalPaymentsFilters {
  statuses: string[]; from: string; to: string; minAmount: string; maxAmount: string; patientId: string; requestId: string;
  onlyErrors: boolean; page: number; size: number;
}
