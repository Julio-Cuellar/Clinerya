// @vitest-environment jsdom
import { act, cleanup, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { BankAccountResponse } from "@modules/accounting/types";
import type { ClinicStaffResponse, StaffPayrollLineResponse, StaffPayrollPeriodResponse } from "@shared/api/api";
import { usePayroll } from "./usePayroll";
import { PayrollPanel } from "@modules/staff/components/payroll/PayrollPanel";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    staffApi: {
      ...actual.staffApi,
      listPayrollPeriods: vi.fn(), listPayrollLines: vi.fn(), createPayrollPeriod: vi.fn(), upsertPayrollLine: vi.fn(),
      generatePayrollLines: vi.fn(), previewPeriodCommissions: vi.fn(), applyPeriodCommissions: vi.fn(),
      deletePayrollLine: vi.fn(), closePayrollPeriod: vi.fn(), payPayrollPeriod: vi.fn()
    },
    accountingApi: { ...actual.accountingApi, listBankAccounts: vi.fn() }
  };
});

const period: StaffPayrollPeriodResponse = {
  id: "period-1", clinicId: "clinic-1", name: "Nómina enero", periodStart: "2026-01-01", periodEnd: "2026-01-15",
  status: "DRAFT", paymentStatus: "UNPAID", grossAmount: 0, netAmount: 0,
  closedAt: null, paidAt: null, paymentAccountId: null, paymentJournalEntryId: null
};
const staff: ClinicStaffResponse[] = [
  { staffId: "staff-1", clinicId: "clinic-1", userId: "user-1", role: "DOCTOR", fullName: "Ana Pérez", attendsPatients: false, practitioner: false },
  { staffId: "staff-2", clinicId: "clinic-1", userId: "user-2", role: "ASSISTANT", fullName: "Luis Díaz", attendsPatients: false, practitioner: false }
];
const debitAccount: BankAccountResponse = {
  id: "account-1", clinicId: "clinic-1", openingBalanceSetupId: null, openingJournalEntryId: null,
  accountCode: "102-01", bankName: "Banco Uno", alias: "Operativa", accountLast4: "1234", currency: "MXN",
  openingBalance: 0, accountType: "DEBIT", accountKind: "BANK", openingDate: "2026-01-01", creditCutoffDate: null,
  creditPaymentDueDate: null, creditLimit: null, creditCurrentAmount: null, creditMinimumPayment: null,
  creditNoInterestPayment: null, creditCurrentPaymentDue: null, active: true, deactivatedAt: null,
  deactivationReason: null, lastModifiedAt: null, lastModificationReason: null,
  createdAt: "2026-01-01T00:00:00", updatedAt: "2026-01-01T00:00:00"
};
const line: StaffPayrollLineResponse = {
  id: "line-1", clinicId: "clinic-1", payrollPeriodId: period.id, staffId: staff[0].staffId,
  baseSalary: 10000, commissionAmount: 1000, bonusAmount: 500, deductionAmount: 200,
  grossAmount: 11500, netAmount: 11300, notes: "Quincena"
};

describe("usePayroll", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.staffApi.listPayrollPeriods).mockResolvedValue([period]);
    vi.mocked(api.staffApi.listPayrollLines).mockResolvedValue([line]);
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([debitAccount, { ...debitAccount, id: "credit", accountType: "CREDIT" }, { ...debitAccount, id: "inactive", active: false }] as never);
  });
  afterEach(cleanup);

  it("loads the selected period, filters inactive and credit accounts, and supports selections", async () => {
    const { result } = renderHook(() => usePayroll("clinic-1", staff, true));
    await waitFor(() => expect(result.current.loading).toBe(false));

    expect(result.current.periods).toEqual([period]);
    expect(result.current.selectedPeriod).toEqual(period);
    expect(result.current.selectedPeriodId).toBe(period.id);
    expect(result.current.selectedStaffId).toBe(staff[0].staffId);
    expect(result.current.selectedBankAccountId).toBe(debitAccount.id);
    expect(result.current.bankAccounts).toEqual([debitAccount]);
    expect(result.current.lines).toEqual([line]);

    act(() => {
      result.current.selectStaff(staff[1].staffId);
      result.current.selectBankAccount("account-custom");
      result.current.startEditLine(line);
    });
    expect(result.current.selectedStaffId).toBe(staff[0].staffId);
    expect(result.current.selectedBankAccountId).toBe("account-custom");
    expect(result.current.editingLine).toEqual(line);
    act(() => result.current.startEditLine(null));
    expect(result.current.editingLineId).toBe("");

    const disabled = renderHook(() => usePayroll(undefined, [], true));
    await act(async () => disabled.result.current.clearFeedback());
    expect(api.staffApi.listPayrollPeriods).toHaveBeenCalledTimes(1);
    disabled.unmount();
  });

  it("creates periods and saves line values while recomputing period totals", async () => {
    const createdPeriod = { ...period, id: "period-2", name: "Nómina febrero" };
    const savedLine = { ...line, id: "line-2", baseSalary: 8000, commissionAmount: 0, bonusAmount: 0,
      deductionAmount: 0, grossAmount: 8000, netAmount: 8000, notes: "" };
    vi.mocked(api.staffApi.createPayrollPeriod).mockResolvedValue(createdPeriod);
    vi.mocked(api.staffApi.upsertPayrollLine).mockResolvedValue(savedLine);
    const { result } = renderHook(() => usePayroll("clinic-1", staff, true));
    await waitFor(() => expect(result.current.loading).toBe(false));

    await act(async () => result.current.createPeriod({ name: "  Nómina febrero  ", periodStart: "2026-02-01", periodEnd: "2026-02-15" }));
    expect(api.staffApi.createPayrollPeriod).toHaveBeenCalledWith("clinic-1", {
      name: "Nómina febrero", periodStart: "2026-02-01", periodEnd: "2026-02-15"
    });
    expect(result.current.selectedPeriodId).toBe("period-2");
    expect(result.current.lines).toEqual([]);
    expect(result.current.status).toBe("Periodo de nomina creado.");

    act(() => result.current.selectStaff(staff[1].staffId));
    await act(async () => result.current.saveLine({ baseSalary: 8000, commissionAmount: 0, bonusAmount: 0, deductionAmount: 0, notes: "  " }));
    expect(api.staffApi.upsertPayrollLine).toHaveBeenCalledWith("clinic-1", "period-2", staff[1].staffId, {
      baseSalary: 8000, commissionAmount: 0, bonusAmount: 0, deductionAmount: 0, notes: ""
    });
    expect(result.current.lines).toEqual([savedLine]);
    expect(result.current.periods[0].grossAmount).toBe(8000);
    expect(result.current.periods[0].netAmount).toBe(8000);
    expect(result.current.status).toBe("Linea de nomina guardada.");
  });

  it("generates and applies commissions, deletes draft lines, closes and pays periods", async () => {
    const generated = [line];
    const updatedPeriod = { ...period, status: "CLOSED" as const, grossAmount: line.grossAmount, netAmount: line.netAmount };
    vi.mocked(api.staffApi.generatePayrollLines).mockResolvedValue(generated);
    vi.mocked(api.staffApi.previewPeriodCommissions).mockResolvedValue([{ staffId: line.staffId, activityTotal: 2500, currentCommission: 250 }]);
    vi.mocked(api.staffApi.applyPeriodCommissions).mockResolvedValue(generated);
    vi.mocked(api.staffApi.deletePayrollLine).mockResolvedValue(period);
    vi.mocked(api.staffApi.closePayrollPeriod).mockResolvedValue(updatedPeriod);
    vi.mocked(api.staffApi.payPayrollPeriod).mockResolvedValue({ ...updatedPeriod, paymentStatus: "PAID" });
    const { result } = renderHook(() => usePayroll("clinic-1", staff, true));
    await waitFor(() => expect(result.current.loading).toBe(false));

    await act(async () => result.current.generateLines("PREVIOUS_PERIOD"));
    expect(result.current.status).toBe("Lineas copiadas del periodo anterior.");
    await act(async () => result.current.loadCommissionPreview());
    expect(result.current.commissionPreview).toEqual([{ staffId: line.staffId, activityTotal: 2500, currentCommission: 250 }]);
    await act(async () => result.current.applyCommissions());
    expect(result.current.commissionPreview).toBeNull();
    expect(result.current.status).toBe("Comisiones de actividad aplicadas a las lineas.");
    await act(async () => result.current.deleteLine(line));
    expect(api.staffApi.deletePayrollLine).toHaveBeenCalledWith("clinic-1", period.id, line.staffId);
    expect(result.current.status).toBe("Linea de nomina eliminada.");
    await act(async () => result.current.closePeriod());
    expect(result.current.selectedPeriod?.status).toBe("CLOSED");
    expect(result.current.status).toBe("Periodo de nomina cerrado.");
    await act(async () => result.current.payPeriod());
    expect(api.staffApi.payPayrollPeriod).toHaveBeenCalledWith("clinic-1", period.id, {
      bankAccountId: debitAccount.id, paymentDate: expect.any(String)
    });
    expect(result.current.status).toBe("Pago de nomina registrado en contabilidad.");
  });

  it("reconciles a persisted line after a write failure and reports errors when reconciliation fails", async () => {
    vi.mocked(api.staffApi.upsertPayrollLine).mockRejectedValue(new Error("timeout"));
    vi.mocked(api.staffApi.listPayrollLines).mockResolvedValueOnce([line]).mockResolvedValueOnce([line]);
    const { result } = renderHook(() => usePayroll("clinic-1", staff, true));
    await waitFor(() => expect(result.current.loading).toBe(false));

    await act(async () => result.current.saveLine({ baseSalary: line.baseSalary, commissionAmount: line.commissionAmount,
      bonusAmount: line.bonusAmount, deductionAmount: line.deductionAmount, notes: "Quincena" }));
    expect(result.current.error).toBe("");
    expect(result.current.status).toBe("Linea de nomina guardada.");

    vi.mocked(api.staffApi.createPayrollPeriod).mockRejectedValue(new Error("falló"));
    await act(async () => {
      await expect(result.current.createPeriod({ name: "X", periodStart: "2026-03-01", periodEnd: "2026-03-15" })).rejects.toThrow("falló");
    });
    expect(result.current.error).toBe("Ocurrió un error inesperado.");
    act(() => result.current.clearFeedback());
    expect(result.current.error).toBe("");
    expect(result.current.status).toBe("");
  });

  it("runs the payroll panel from period creation through capture, close, and payment", async () => {
    const user = userEvent.setup();
    const createdPeriod = { ...period, id: "period-created", name: "Nómina marzo" };
    const createdLine = { ...line, id: "line-created", payrollPeriodId: createdPeriod.id };
    const closedPeriod = { ...createdPeriod, status: "CLOSED" as const, grossAmount: line.grossAmount, netAmount: line.netAmount };
    vi.mocked(api.staffApi.listPayrollPeriods).mockResolvedValue([]);
    vi.mocked(api.staffApi.createPayrollPeriod).mockResolvedValue(createdPeriod);
    vi.mocked(api.staffApi.generatePayrollLines).mockResolvedValue([createdLine]);
    vi.mocked(api.staffApi.closePayrollPeriod).mockResolvedValue(closedPeriod);
    vi.mocked(api.staffApi.payPayrollPeriod).mockResolvedValue({ ...closedPeriod, paymentStatus: "PAID", paymentJournalEntryId: "JE-1" });
    render(<PayrollPanel clinicId="clinic-1" staff={staff} />);

    expect(await screen.findByText("Sin periodos")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Nuevo periodo" }));
    await user.click(screen.getByRole("button", { name: "Mes actual" }));
    expect((screen.getByLabelText("Nombre del periodo") as HTMLInputElement).value).toContain("Nomina");
    await user.click(screen.getByRole("button", { name: "Crear periodo" }));
    await waitFor(() => expect(api.staffApi.createPayrollPeriod).toHaveBeenCalledWith("clinic-1", expect.objectContaining({
      name: expect.stringContaining("Nomina"), periodStart: expect.stringMatching(/^\d{4}-\d{2}-01$/)
    })));
    expect(await screen.findByRole("heading", { name: "Nómina marzo" })).toBeTruthy();

    await user.click(screen.getByRole("button", { name: /Generar desde sueldos base/ }));
    await waitFor(() => expect(api.staffApi.generatePayrollLines).toHaveBeenCalledWith("clinic-1", createdPeriod.id, "BASE_COMPENSATION"));
    expect((await screen.findAllByText("Ana Pérez")).length).toBe(2);

    await user.click(screen.getByRole("button", { name: "Cerrar periodo" }));
    const closeModal = screen.getByRole("heading", { name: "Cerrar periodo de nomina" }).closest(".modal-card") as HTMLElement;
    await user.click(within(closeModal).getByRole("button", { name: "Cerrar periodo" }));
    await waitFor(() => expect(api.staffApi.closePayrollPeriod).toHaveBeenCalledWith("clinic-1", createdPeriod.id));

    await user.click(screen.getByRole("button", { name: "Pago" }));
    expect(await screen.findByRole("heading", { name: "Pago de Nómina marzo" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Pagar nómina" }));
    const payModal = screen.getByRole("heading", { name: "Registrar pago de nomina" }).closest(".modal-card") as HTMLElement;
    await user.click(within(payModal).getByRole("button", { name: "Pagar nómina" }));
    await waitFor(() => expect(api.staffApi.payPayrollPeriod).toHaveBeenCalledWith("clinic-1", createdPeriod.id, expect.objectContaining({ bankAccountId: debitAccount.id })));
    expect(await screen.findByText("Pago de nomina registrado en contabilidad.")).toBeTruthy();
    expect(screen.getByText("JE-1")).toBeTruthy();
  });
});
