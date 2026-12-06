package com.jclinical.accounting.infra.adapters.in.web;

import com.jclinical.accounting.domain.model.IncomeStatementReport;
import com.jclinical.accounting.domain.model.TrialBalanceReport;
import com.jclinical.accounting.domain.model.WasteReport;
import com.jclinical.accounting.domain.ports.in.GenerateAccountingReportsUseCase;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountingReportControllerTest {

    private final GenerateAccountingReportsUseCase reports = mock(GenerateAccountingReportsUseCase.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final AccountingReportController controller = new AccountingReportController(reports, currentUser);
    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();
    private final LocalDate from = LocalDate.of(2026, 1, 1);
    private final LocalDate to = LocalDate.of(2026, 1, 31);

    @Test
    void createsIncomeStatementResponseAndPassesComparisonFlag() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(reports.generateIncomeStatement(actor, clinic, from, to, false)).thenReturn(incomeStatement());

        var response = controller.incomeStatement(clinic, from, to, false);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(from, response.getBody().period().from());
        assertEquals(new BigDecimal("125"), response.getBody().current().income());
        assertEquals("41000", response.getBody().accounts().getFirst().accountCode());
        assertEquals(new BigDecimal("20"), response.getBody().trend().getFirst().netProfit());
        verify(reports).generateIncomeStatement(actor, clinic, from, to, false);
    }

    @Test
    void rejectsIncomeStatementWithInvertedDatesBeforeCallingUseCase() {
        assertThrows(ResponseStatusException.class, () -> controller.incomeStatement(clinic, to, from, true));
    }

    @Test
    void mapsTrialBalanceAccountsMovementsAndTotals() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(reports.generateTrialBalance(actor, clinic, from, to)).thenReturn(trialBalance());

        var response = controller.trialBalance(clinic, from, to);

        assertEquals("10100", response.getBody().accounts().getFirst().code());
        assertEquals("Ingreso", response.getBody().accounts().getFirst().movements().getFirst().description());
        assertEquals(new BigDecimal("125"), response.getBody().totals().debit());
        verify(reports).generateTrialBalance(actor, clinic, from, to);
    }

    @Test
    void rejectsTrialBalanceWithInvertedDates() {
        assertThrows(ResponseStatusException.class, () -> controller.trialBalance(clinic, to, from));
    }

    @Test
    void mapsWasteReportAndRejectsInvertedDates() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(reports.generateWasteReport(actor, clinic, from, to)).thenReturn(
                new WasteReport(from, to, new BigDecimal("12.50"), 1,
                        List.of(new WasteReport.Line(UUID.randomUUID(), UUID.randomUUID(), from, "Merma", new BigDecimal("12.50")))));

        var response = controller.waste(clinic, from, to);

        assertEquals(new BigDecimal("12.50"), response.getBody().totalAmount());
        assertEquals("Merma", response.getBody().lines().getFirst().description());
        verify(reports).generateWasteReport(actor, clinic, from, to);
        assertThrows(ResponseStatusException.class, () -> controller.waste(clinic, to, from));
    }

    private IncomeStatementReport incomeStatement() {
        var summary = new IncomeStatementReport.Summary(new BigDecimal("125"), BigDecimal.ZERO,
                new BigDecimal("125"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("125"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ONE, BigDecimal.ONE);
        return new IncomeStatementReport(new IncomeStatementReport.Period(from, to), null, summary, summary,
                new IncomeStatementReport.Change(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                List.of(new IncomeStatementReport.AccountLine("41000", "Servicios", "INCOME",
                        new BigDecimal("125"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE)),
                List.of(new IncomeStatementReport.TrendPoint(from, to, new BigDecimal("125"), BigDecimal.ZERO,
                        new BigDecimal("20"))));
    }

    private TrialBalanceReport trialBalance() {
        var movement = new TrialBalanceReport.Movement(UUID.randomUUID(), UUID.randomUUID(), from,
                "Ingreso", "PAYMENT", new BigDecimal("125"), BigDecimal.ZERO);
        var account = new TrialBalanceReport.AccountLine("10100", "Caja", "DEBIT", "ASSET",
                BigDecimal.ZERO, new BigDecimal("125"), BigDecimal.ZERO, new BigDecimal("125"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("125"), "DEBIT", "DEBIT",
                new BigDecimal("125"), new BigDecimal("125"), List.of(movement));
        var totals = new TrialBalanceReport.Totals(BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("125"), BigDecimal.ZERO, new BigDecimal("125"), BigDecimal.ZERO,
                BigDecimal.ZERO, new BigDecimal("125"));
        return new TrialBalanceReport(from, to, List.of(account), totals);
    }
}
