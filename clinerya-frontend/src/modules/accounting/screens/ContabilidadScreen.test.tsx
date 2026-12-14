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
  }, digitalPaymentsApi: { list: empty(), summary: empty(), detail: empty() } };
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
const bankAccount = {
  id: "bank-1", clinicId: "c1", openingBalanceSetupId: null, openingJournalEntryId: null, accountCode: "11200",
  bankName: "BBVA", alias: "Cuenta principal", accountLast4: "1234", currency: "MXN", openingBalance: 2500,
  accountType: "DEBIT", accountKind: "BANK", openingDate: "2025-01-01", creditCutoffDate: null, creditPaymentDueDate: null,
  creditLimit: null, creditCurrentAmount: null, creditMinimumPayment: null, creditNoInterestPayment: null, creditCurrentPaymentDue: null,
  active: true, deactivatedAt: null, deactivationReason: null, lastModifiedAt: null, lastModificationReason: null,
  createdAt: "2025-01-01T00:00:00", updatedAt: "2025-01-01T00:00:00"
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

  it("navigates to the read-only digital payments route", async () => {
    vi.mocked(api.digitalPaymentsApi.list).mockResolvedValue({ rows: [], total: 0, page: 0, size: 20 } as never);
    vi.mocked(api.digitalPaymentsApi.summary).mockResolvedValue({ byStatus: {}, readyJobs: 0, inFlightJobs: 0, oldestReadyAgeSeconds: 0, openCases: 0 } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic permissions={["VIEW_ACCOUNTING"]} />);
    await userEvent.click(await screen.findByRole("tab", { name: "Pagos digitales" }));
    expect(window.location.pathname).toBe("/contabilidad/pagos-digitales");
    expect(await screen.findByRole("heading", { name: "Pagos digitales" })).toBeTruthy();
  });

  it("reads an intent id from the digital payment detail route", async () => {
    window.history.replaceState({}, "", "/contabilidad/pagos-digitales/intent-42");
    const row = {
      intentId: "intent-42", requestId: "request-42", patientId: "patient-42", status: "ISSUED", attemptNumber: 1,
      amountCents: 5000, channel: "CODI", failureReason: null, lastCauseCode: null, lastHttpStatus: null, jobState: "DONE",
      createdAt: "2026-12-13T10:00:00Z", updatedAt: "2026-12-13T10:01:00Z", expiresAt: null
    };
    vi.mocked(api.digitalPaymentsApi.list).mockResolvedValue({ rows: [], total: 0, page: 0, size: 20 } as never);
    vi.mocked(api.digitalPaymentsApi.summary).mockResolvedValue({ byStatus: {}, readyJobs: 0, inFlightJobs: 0, oldestReadyAgeSeconds: 0, openCases: 0 } as never);
    vi.mocked(api.digitalPaymentsApi.detail).mockResolvedValue({ row, maskedChargeRef: "••••ab12", errorSummary: null, messagesAvailable: false, timeline: [], allowedActions: [] } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic permissions={["VIEW_ACCOUNTING"]} />);
    expect(await screen.findByRole("heading", { name: "intent-42" })).toBeTruthy();
    expect(api.digitalPaymentsApi.detail).toHaveBeenCalledWith("c1", "intent-42");
  });

  it("hides the digital payments tab without VIEW_ACCOUNTING", async () => {
    render(<ContabilidadScreen clinicId="c1" hasClinic permissions={[]} />);
    await screen.findByRole("tab", { name: "Resumen" });
    expect(screen.queryByRole("tab", { name: "Pagos digitales" })).toBeNull();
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

  it("adds and removes opening accounts, validates bank details and saves normalized values", async () => {
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue(null);
    vi.mocked(api.accountingApi.createOpeningBalances).mockResolvedValue({ ...openingSetup, bankAccounts: [] } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    await screen.findByRole("heading", { name: "Abre la contabilidad con saldos iniciales" });

    await userEvent.click(screen.getByRole("button", { name: "Agregar banco" }));
    expect(screen.getAllByPlaceholderText("BBVA")).toHaveLength(2);
    await userEvent.click(screen.getAllByRole("button", { name: "Eliminar banco" })[1]);
    expect(screen.getAllByPlaceholderText("BBVA")).toHaveLength(1);

    await userEvent.type(screen.getByPlaceholderText("BBVA"), "  BBVA  ");
    await userEvent.type(screen.getByPlaceholderText("Cuenta principal"), " Principal ");
    fireEvent.change(screen.getAllByPlaceholderText("0.00")[2], { target: { value: "250" } });
    await userEvent.selectOptions(screen.getAllByRole("combobox")[0], "CREDIT");
    fireEvent.change(screen.getByPlaceholderText("1234"), { target: { value: "12x4" } });
    expect((screen.getByRole("button", { name: "Registrar saldos iniciales" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.change(screen.getByPlaceholderText("1234"), { target: { value: "1234" } });
    await userEvent.click(screen.getByRole("button", { name: "Registrar saldos iniciales" }));

    await waitFor(() => expect(api.accountingApi.createOpeningBalances).toHaveBeenCalledWith("c1", expect.objectContaining({
      bankAccounts: [expect.objectContaining({
        bankName: "BBVA", alias: "Principal", accountLast4: "1234", currency: "MXN",
        accountType: "CREDIT", accountKind: "BANK", openingBalance: 250
      })]
    })));
    expect(await screen.findByText("Saldos iniciales registrados con exito.")).toBeTruthy();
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

  it("registers a credit account with optional credit controls", async () => {
    vi.mocked(api.accountingApi.createBankAccount).mockResolvedValue({ ...bankAccount, accountType: "CREDIT", creditLimit: 30000, creditCurrentAmount: 7500 } as never);
    vi.mocked(api.accountingApi.getOpeningBalances).mockResolvedValue({ ...openingSetup, bankAccounts: [bankAccount] } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    await waitFor(() => expect(api.accountingApi.getIncomeStatement).toHaveBeenCalled());
    await userEvent.click(screen.getByRole("tab", { name: "Cuentas operativas" }));
    await userEvent.click(screen.getByRole("button", { name: "Nueva cuenta" }));
    await userEvent.type(screen.getByLabelText("Banco"), "  BBVA  ");
    await userEvent.type(screen.getByLabelText("Alias"), "  Tarjeta corporativa  ");
    await userEvent.selectOptions(screen.getByLabelText("Tipo"), "CREDIT");
    await userEvent.type(screen.getByLabelText("Ultimos 4 (banco)"), "1234");
    await userEvent.type(screen.getByLabelText("Límite de crédito"), "30000");
    await userEvent.type(screen.getByLabelText("Saldo actual"), "7500");
    await userEvent.type(screen.getByLabelText("Pago mínimo"), "500");
    await userEvent.type(screen.getByLabelText("Pago para no generar intereses"), "1200");
    await userEvent.type(screen.getByLabelText("Pago actual requerido"), "900");
    await userEvent.click(screen.getByRole("button", { name: "Registrar cuenta" }));

    await waitFor(() => expect(api.accountingApi.createBankAccount).toHaveBeenCalledWith("c1", expect.objectContaining({
      bankName: "BBVA", alias: "Tarjeta corporativa", accountLast4: "1234", currency: "MXN", accountType: "CREDIT", accountKind: "BANK",
      openingBalance: 0, creditLimit: 30000, creditCurrentAmount: 7500, creditMinimumPayment: 500,
      creditNoInterestPayment: 1200, creditCurrentPaymentDue: 900
    })));
    expect(await screen.findByText("Cuenta bancaria registrada con poliza de apertura.")).toBeTruthy();
  });

  it("registers a transfer between debit accounts from an account detail route", async () => {
    const destination = { ...bankAccount, id: "bank-2", alias: "Caja chica", accountKind: "PETTY_CASH", accountCode: "11150" };
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([bankAccount, destination] as never);
    window.history.replaceState({}, "", "/contabilidad/cuentas-bancarias/bank-1");
    vi.mocked(api.accountingApi.transferFunds).mockResolvedValue({} as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);
    expect(await screen.findByRole("heading", { name: "Transferir fondos" })).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Cuenta destino"), "bank-2");
    await userEvent.type(screen.getByLabelText("Monto"), "350.50");
    await userEvent.type(screen.getByLabelText("Descripcion"), "Reposición de caja chica");
    await userEvent.click(screen.getByRole("button", { name: "Registrar transferencia" }));

    await waitFor(() => expect(api.accountingApi.transferFunds).toHaveBeenCalledWith("c1", {
      sourceAccountId: "bank-1", destinationAccountId: "bank-2", amount: 350.5,
      entryDate: expect.any(String), description: "Reposición de caja chica"
    }));
    expect(await screen.findByText("Transferencia registrada en contabilidad.")).toBeTruthy();
  });

  it("corrects a bank balance and deactivates the account after confirmation", async () => {
    window.history.replaceState({}, "", "/contabilidad/cuentas-bancarias/bank-1");
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([bankAccount] as never);
    vi.mocked(api.accountingApi.correctBankAccountBalance).mockResolvedValue({} as never);
    vi.mocked(api.accountingApi.deactivateBankAccount).mockResolvedValue({ ...bankAccount, active: false } as never);
    vi.stubGlobal("confirm", vi.fn(() => true));
    render(<ContabilidadScreen clinicId="c1" hasClinic />);

    expect(await screen.findByRole("heading", { name: "Transferir fondos" })).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Saldo correcto"), "2800");
    await userEvent.type(screen.getByPlaceholderText("Correccion por captura inicial"), "Conciliación del estado de cuenta");
    await userEvent.click(screen.getByRole("button", { name: "Registrar correccion" }));
    expect(await screen.findByText("Poliza de correccion bancaria registrada.")).toBeTruthy();
    expect(api.accountingApi.correctBankAccountBalance).toHaveBeenCalledWith("c1", "bank-1", expect.objectContaining({ correctedBalance: 2800, reason: "Conciliación del estado de cuenta" }));

    const dateInputs = screen.getAllByLabelText("Fecha");
    fireEvent.change(dateInputs[1], { target: { value: "2026-12-03" } });
    await userEvent.type(screen.getByPlaceholderText("Cuenta cerrada o sustituida"), "Cierre por cambio de banco");
    await userEvent.click(screen.getByRole("button", { name: "Eliminar con baja contable" }));
    expect(await screen.findByText("Cuenta bancaria eliminada con baja contable.")).toBeTruthy();
    expect(api.accountingApi.deactivateBankAccount).toHaveBeenCalledWith("c1", "bank-1", expect.objectContaining({ reason: "Cierre por cambio de banco" }));
  });

  it("edits debit account details and clears credit-only values", async () => {
    window.history.replaceState({}, "", "/contabilidad/cuentas-bancarias/bank-1");
    vi.mocked(api.accountingApi.listBankAccounts).mockResolvedValue([bankAccount] as never);
    vi.mocked(api.accountingApi.updateBankAccount).mockResolvedValue({ ...bankAccount, alias: "Cuenta nómina" } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);

    await screen.findByRole("heading", { name: "Transferir fondos" });
    await userEvent.click(screen.getByRole("button", { name: "Modificar datos" }));
    expect(screen.getByRole("heading", { name: "Modificar cuenta bancaria" })).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Alias"), { target: { value: "Cuenta nómina" } });
    await userEvent.type(screen.getByPlaceholderText("Correccion de datos capturados"), "Cambio de alias");
    await userEvent.click(screen.getByRole("button", { name: "Guardar cambios" }));

    await waitFor(() => expect(api.accountingApi.updateBankAccount).toHaveBeenCalledWith("c1", "bank-1", expect.objectContaining({
      alias: "Cuenta nómina", accountType: "DEBIT", reason: "Cambio de alias", creditLimit: null, creditCurrentAmount: null
    })));
    expect(await screen.findByText("Datos de la cuenta bancaria actualizados.")).toBeTruthy();
  });

  it("searches, filters, expands and paginates journal entries", async () => {
    const journalEntry = {
      id: "journal-1", clinicId: "c1", description: "Pago de renta", entryDate: "2025-01-15", sourceEventType: "Manual",
      sourceEventId: "manual-1", createdAt: "2025-01-15T10:00:00", totalDebit: 250, totalCredit: 250,
      lines: [
        { id: "line-1", bankAccountId: null, accountCode: "11100", accountName: "Caja Operativa", debit: 250, credit: 0 },
        { id: "line-2", bankAccountId: null, accountCode: "41000", accountName: "Ingresos por Servicios Médicos", debit: 0, credit: 250 }
      ]
    };
    vi.mocked(api.accountingApi.queryJournalEntries).mockResolvedValue({
      entries: [journalEntry], totalEntries: 21, totalDebit: 250, totalCredit: 250, page: 0, size: 20, totalPages: 2
    } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);

    await userEvent.click(await screen.findByRole("tab", { name: "Libro Diario" }));
    expect(await screen.findByText("Pago de renta")).toBeTruthy();
    await userEvent.click(screen.getByText("Pago de renta"));
    expect(screen.getByText("Caja Operativa")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Siguiente" }));
    await waitFor(() => expect(api.accountingApi.queryJournalEntries).toHaveBeenLastCalledWith("c1", expect.objectContaining({ page: 1, size: 20 })));

    await userEvent.type(screen.getByPlaceholderText("Buscar póliza por descripción, cuenta o código..."), "renta");
    await waitFor(() => expect(api.accountingApi.queryJournalEntries).toHaveBeenLastCalledWith("c1", expect.objectContaining({ search: "renta", page: 0 })));
    await userEvent.selectOptions(screen.getByLabelText("Filtrar por evento"), "Manual");
    await waitFor(() => expect(api.accountingApi.queryJournalEntries).toHaveBeenLastCalledWith("c1", expect.objectContaining({ sourceEventType: "Manual" })));
  });

  it("filters T accounts, expands account movements and opens their journal entry", async () => {
    const journalEntry = {
      id: "journal-bank", clinicId: "c1", description: "Depósito bancario", entryDate: "2025-01-15", sourceEventType: "Manual",
      sourceEventId: "manual-bank", createdAt: "2025-01-15T10:00:00", totalDebit: 500, totalCredit: 500,
      lines: [
        { id: "bank-line", bankAccountId: "bank-1", accountCode: "11200", accountName: "Bancos", debit: 500, credit: 0 },
        { id: "income-line", bankAccountId: null, accountCode: "41000", accountName: "Ingresos por Servicios Médicos", debit: 0, credit: 500 }
      ]
    };
    vi.mocked(api.accountingApi.listJournalEntries).mockResolvedValue([journalEntry] as never);
    vi.mocked(api.accountingApi.getTrialBalance).mockResolvedValue({
      from: "2025-01-01", to: "2025-01-31", totals: { initialDebit: 0, initialCredit: 0, debit: 500, credit: 500, finalDebit: 500, finalCredit: 500, initialBalance: 0, finalBalance: 0 },
      accounts: [{
        code: "11200", name: "Bancos", nature: "DEBIT", category: "ASSET", initialBalance: 0,
        debit: 500, credit: 0, finalBalance: 500, initialDebit: 0, initialCredit: 0, balanceAmount: 500,
        balanceNature: "DEBIT", closingSide: "CREDIT", balancedTotal: 500, activity: 500,
        movements: [{ id: "bank-line", journalEntryId: "journal-bank", date: "2025-01-15", description: "Depósito bancario", sourceEventType: "Manual", debit: 500, credit: 0 }]
      }]
    } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);

    await userEvent.click(await screen.findByRole("tab", { name: "Balanza de Comprobación" }));
    await userEvent.click(screen.getByRole("button", { name: "Cuentas T" }));
    await userEvent.selectOptions(screen.getByLabelText("Filtrar cuentas por tipo"), "ASSET");
    await userEvent.type(screen.getByPlaceholderText("Buscar cuenta o código"), "bancos");

    expect(await screen.findByText("Bancos")).toBeTruthy();
    expect(screen.queryByText("Ingresos por Servicios Médicos")).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Mostrar movimientos de Bancos" }));
    await userEvent.click(screen.getByRole("button", { name: /Depósito bancario/ }));
    expect(await screen.findByRole("tab", { name: "Libro Diario" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Libro Diario" }).getAttribute("aria-selected")).toBe("true");
  });

  it("renders waste details and the income statement account breakdown", async () => {
    vi.mocked(api.accountingApi.getWasteReport).mockResolvedValue({
      from: "2025-01-01", to: "2025-01-31", totalAmount: 125, totalEvents: 1,
      lines: [{ journalEntryId: "waste-entry", sourceEventId: "waste-1", date: "2025-01-12", description: "Material caducado", amount: 125 }]
    } as never);
    vi.mocked(api.accountingApi.getIncomeStatement).mockResolvedValue({
      ...report,
      current: { ...report.current, income: 1000, directCosts: 200, grossProfit: 800, waste: 125, otherExpenses: 75, netProfit: 600, directCostPercentage: 20, wastePercentage: 12.5, otherExpensesPercentage: 7.5, netMarginPercentage: 60, grossMarginPercentage: 80 },
      previous: { ...report.previous, income: 800, directCosts: 160, grossProfit: 640, waste: 50, otherExpenses: 30, netProfit: 500 },
      change: { incomePercentage: 25, expensesPercentage: 25, netProfitPercentage: 20 },
      accounts: [{ accountCode: "41000", accountName: "Servicios", category: "INCOME", currentAmount: 1000, percentageOfIncome: 100, previousAmount: 800, changePercentage: 25 }]
    } as never);
    render(<ContabilidadScreen clinicId="c1" hasClinic />);

    await userEvent.click(await screen.findByRole("tab", { name: "Mermas" }));
    expect(await screen.findByText("Material caducado")).toBeTruthy();
    expect(screen.getByText("waste-1")).toBeTruthy();
    await userEvent.click(screen.getByRole("tab", { name: "Estado de Resultados" }));
    expect(await screen.findByText("(+) Ingresos operativos")).toBeTruthy();
    expect(screen.getByText("Servicios")).toBeTruthy();
    expect(screen.getByText("+25%")).toBeTruthy();
  });
});
