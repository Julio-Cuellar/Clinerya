import { describe, expect, it } from "vitest";
import type { StaffPayrollLineResponse, StaffPayrollPeriodResponse } from "@shared/api/api";
import {
  estimateLineNet,
  formatCurrency,
  isoDateLocal,
  payrollPeriodPreset,
  payrollStage,
  staffMemberName,
  sumPayrollLines
} from "./payroll";

function line(overrides: Partial<StaffPayrollLineResponse> = {}): StaffPayrollLineResponse {
  return {
    id: "line-1",
    clinicId: "clinic-1",
    payrollPeriodId: "period-1",
    staffId: "staff-1",
    baseSalary: 1000,
    commissionAmount: 100,
    bonusAmount: 50,
    deductionAmount: 25,
    grossAmount: 1150,
    netAmount: 1125,
    ...overrides
  };
}

function period(overrides: Partial<StaffPayrollPeriodResponse> = {}): StaffPayrollPeriodResponse {
  return {
    id: "period-1",
    clinicId: "clinic-1",
    name: "Nomina",
    periodStart: "2025-01-01",
    periodEnd: "2025-01-15",
    status: "DRAFT",
    paymentStatus: "UNPAID",
    grossAmount: 0,
    netAmount: 0,
    closedAt: null,
    paidAt: null,
    paymentAccountId: null,
    paymentJournalEntryId: null,
    ...overrides
  };
}

describe("payroll date helpers", () => {
  it("formats local dates without shifting them through UTC", () => {
    expect(isoDateLocal(new Date(2025, 0, 3))).toBe("2025-01-03");
  });

  it("creates a month preset including leap-day February", () => {
    expect(payrollPeriodPreset("month", new Date(2024, 1, 15))).toEqual({
      start: "2024-02-01",
      end: "2024-02-29",
      name: "Nomina febrero 2024"
    });
  });

  it("creates first and second fortnight ranges at the day-15 boundary", () => {
    expect(payrollPeriodPreset("fortnight", new Date(2025, 2, 15))).toEqual({
      start: "2025-03-01",
      end: "2025-03-15",
      name: "Nomina 1a quincena marzo 2025"
    });
    expect(payrollPeriodPreset("fortnight", new Date(2025, 2, 16))).toEqual({
      start: "2025-03-16",
      end: "2025-03-31",
      name: "Nomina 2a quincena marzo 2025"
    });
  });

  it("creates a week range that crosses the year boundary", () => {
    expect(payrollPeriodPreset("week", new Date(2025, 0, 1))).toEqual({
      start: "2024-12-30",
      end: "2025-01-05",
      name: "Nomina semana del 30 dic al 5 ene 2025"
    });
  });
});

describe("payroll calculations and display", () => {
  it("sums every monetary column and treats missing amounts as zero", () => {
    const legacyLine = { ...line(), bonusAmount: undefined, deductionAmount: undefined } as unknown as StaffPayrollLineResponse;
    expect(sumPayrollLines([line(), legacyLine])).toEqual({
      baseSalary: 2000,
      commissionAmount: 200,
      bonusAmount: 50,
      deductionAmount: 25,
      grossAmount: 2300,
      netAmount: 2250
    });
    expect(sumPayrollLines([]).netAmount).toBe(0);
  });

  it("estimates net pay after commission, bonus and deductions", () => {
    expect(estimateLineNet({
      baseSalary: 1000,
      commissionAmount: 250,
      bonusAmount: 100,
      deductionAmount: 75
    })).toBe(1275);
  });

  it("formats zero-like amounts and finds staff names with a fallback", () => {
    expect(formatCurrency(undefined)).toContain("0.00");
    expect(staffMemberName([{ staffId: "staff-1", fullName: "Ana Pérez" } as never], "staff-1")).toBe("Ana Pérez");
    expect(staffMemberName([], "missing")).toBe("Personal no encontrado");
  });
});

describe("payroll lifecycle", () => {
  it("selects capture, review, closed and paid stages", () => {
    expect(payrollStage(undefined, 3)).toBe("capture");
    expect(payrollStage(period(), 0)).toBe("capture");
    expect(payrollStage(period(), 1)).toBe("review");
    expect(payrollStage(period({ status: "CLOSED" }), 1)).toBe("closed");
    expect(payrollStage(period({ paymentStatus: "PAID", status: "CLOSED" }), 1)).toBe("paid");
  });
});
