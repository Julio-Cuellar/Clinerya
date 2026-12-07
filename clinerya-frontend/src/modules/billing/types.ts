export type PlanCode = "PLUS" | "PRO" | "MAX";

export interface PlanCatalogItem {
  code: PlanCode;
  name: string;
  monthlyPriceMxn: number;
  includedUsers: number | null;
  maxRooms: number | null;
  includedStorageBytes: number | null;
  permissionCount: number;
  modules: string[];
}

export interface StoragePackage {
  gib: number;
  monthlyMxn: number;
}

export interface PlanCatalog {
  plans: PlanCatalogItem[];
  extraUserMonthlyMxn: number;
  storagePackages: StoragePackage[];
}

export interface ClinicPlan {
  hasPlan: boolean;
  planCode: PlanCode | null;
  planName: string | null;
  status: string | null;
  extraUsers: number | null;
  extraStorageBytes: number | null;
  userLimit: number | null;
  roomLimit: number | null;
  storageLimitBytes: number | null;
}

export interface PlanUsage {
  hasPlan: boolean;
  collaborators: number;
  userLimit: number | null;
  activeRooms: number;
  roomLimit: number | null;
  storageBytes: number;
  storageLimitBytes: number | null;
}

export type QuotaLevel = "ok" | "warning" | "exceeded";
export type QuotaType = "USERS" | "ROOMS" | "STORAGE";

export interface QuotaWarning {
  type: QuotaType;
  level: QuotaLevel;
  label: string;
  percent: number | null;
}

export type PlanStatus = "ACTIVE" | "GRACE" | "LAPSED";

export interface AssignPlanRequest {
  planCode: PlanCode;
  status: PlanStatus;
  extraUsers: number;
  extraStorageBytes: number;
  reason: string;
}

/** Factura de Stripe tal como la muestra el historial de facturación. */
export interface InvoiceSummary {
  id: string;
  number: string | null;
  createdAt: string | null;
  totalCents: number;
  currency: string | null;
  status: string | null;
  hostedInvoiceUrl: string | null;
  pdfUrl: string | null;
}
