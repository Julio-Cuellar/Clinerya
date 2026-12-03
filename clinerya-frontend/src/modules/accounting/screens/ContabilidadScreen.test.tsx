// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { ContabilidadScreen } from "./ContabilidadScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  const empty = () => vi.fn();
  return { ...actual, accountingApi: {
    ...actual.accountingApi,
    listJournalEntries: empty(), queryJournalEntries: empty(), getOpeningBalances: empty(), listBankAccounts: empty(),
    getTrialBalance: empty(), getWasteReport: empty(), getIncomeStatement: empty(), listBankAccountMovements: empty(),
    createJournalEntry: empty(), createOpeningBalances: empty(), createBankAccount: empty(), updateBankAccount: empty(),
    transferFunds: empty(), correctBankAccountBalance: empty(), deactivateBankAccount: empty()
  } };
});

const report = {
  period: { from: "2025-01-01", to: "2025-01-31" },
  current: { income: 0, directCosts: 0, grossProfit: 0, waste: 0, otherExpenses: 0, netProfit: 0, totalExpenses: 0, directCostPercentage: 0, wastePercentage: 0, otherExpensesPercentage: 0, netMarginPercentage: 0, grossMarginPercentage: 0 },
  previous: { income: 0, directCosts: 0, grossProfit: 0, waste: 0, otherExpenses: 0, netProfit: 0 },
  change: { incomePercentage: null, expensesPercentage: null, netProfitPercentage: null }, trend: [], accounts: []
};
const openingSetup = {
  entryDate: "2025-01-01", cashOpeningAmount: 100, totalOpeningAssets: 100,
  journalEntryId: "entry-1", capitalAccountCode: "31000", capitalAccountName: "Capital inicial"
};

describe("ContabilidadScreen reports and navigation", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.history.replaceState({}, "", "/contabilidad/reportes-generales");
    vi.mocked(api.accountingApi.listJournalEntries).mockResolvedValue([] as never);
    vi.mocked(api.accountingApi.queryJournalEntries).mockResolvedValue({ content: [], page: 0, totalPages: 0, totalElements: 0 } as never);
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue(openingSetup as never);
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([]);
    vi.mocked(api.accountingApi.getTrialBalance).mockResolvedValue({ rows: [], accounts: [], totals: { initialBalance: 0, debit: 0, credit: 0, finalBalance: 0 } } as never);
    vi.mocked(api.accountingApi.getWasteReport).mockResolvedValue({ from: "2025-01-01", to: "2025-01-31", lines: [], totalEvents: 0, totalAmount: 0 } as never);
    vi.mocked(api.accountingApi.getIncomeStatement).mockResolvedValue(report as never);
    vi.mocked(api.accountingApi.listBankAccountMovements).mockResolvedValue([]);
  });
  afterEach(cleanup);

  it("loads data, switches all report tabs and updates the date filters", async () => {
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    await waitFor(() => expect(api.accountingApi.getIncomeStatement).toHaveBeenCalled());
    expect(screen.getByRole("tab", { name: "Resumen" })).toBeTruthy();
    expect(api.accountingApi.listJournalEntries).toHaveBeenCalledWith("c1");
    const tabs = ["Saldos iniciales", "Libro Diario", "Mermas", "Cuentas operativas", "Balanza de Comprobación", "Estado de Resultados", "Resumen"];
    for (const label of tabs) {
      await userEvent.click(screen.getByRole("tab", { name: label }));
      expect(screen.getByRole("tab", { name: label }).getAttribute("aria-selected")).toBe("true");
    }
    const dates = screen.getAllByDisplayValue(/2025|20\d\d/);
    expect(dates.length).toBeGreaterThan(0);
  });

  it("renders an empty state without clinic and avoids backend calls", () => {
    render(<ContabilidadScreen hasClinic={false} />);
    expect(screen.getByText("Completa los datos de tu clínica")).toBeTruthy();
    expect(api.accountingApi.listJournalEntries).not.toHaveBeenCalled();
  });

  it("registers opening balances and enters the accounting workspace", async () => {
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue(null);
    vi.mocked(api.accountingApi.createOpeningBalances).mockResolvedValue({ ...openingSetup, bankAccounts: [] } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    expect(await screen.findByRole("heading", { name: "Abre la contabilidad con saldos iniciales" })).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Efectivo en caja"), { target: { value: "500" } });
    await userEvent.click(screen.getByRole("button", { name: "Registrar saldos iniciales" }));
    expect(await screen.findByRole("tab", { name: "Resumen" })).toBeTruthy();
    expect(api.accountingApi.createOpeningBalances).toHaveBeenCalledWith("c1", expect.objectContaining({ cashOpeningAmount: 500, inventoryOpeningAmount: 0 }));
  });

  it("validates and saves balanced manual journal entries", async () => {
    vi.mocked(api.accountingApi.createJournalEntry).mockResolvedValue({} as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    await waitFor(() => expect(api.accountingApi.getIncomeStatement).toHaveBeenCalled());
    await userEvent.click(screen.getByRole("tab", { name: "Libro Diario" }));
    await userEvent.click(await screen.findByRole("button", { name: "Nueva Póliza" }));
    expect(screen.getByRole("heading", { name: "Registrar Póliza Contable Manual" })).toBeTruthy();
    const submit = screen.getByRole("button", { name: "Registrar Póliza" }) as HTMLButtonElement;
    expect(submit.disabled).toBe(true);
    await userEvent.type(screen.getByLabelText("Descripción de la póliza *"), "Pago de renta");
    fireEvent.change(screen.getAllByPlaceholderText("Debe")[0], { target: { value: "250" } });
    expect(submit.disabled).toBe(false);
    expect(screen.getByText("Póliza Cuadrada y Balanceada")).toBeTruthy();
    await userEvent.click(submit);
    expect(await screen.findByText("Póliza registrada con éxito.")).toBeTruthy();
    expect(api.accountingApi.createJournalEntry).toHaveBeenCalledWith("c1", expect.objectContaining({
      description: "Pago de renta",
      lines: [
        expect.objectContaining({ accountCode: "11100", debit: 250, credit: 0 }),
        expect.objectContaining({ accountCode: "41000", debit: 0, credit: 250 })
      ]
    }));
  });
});
