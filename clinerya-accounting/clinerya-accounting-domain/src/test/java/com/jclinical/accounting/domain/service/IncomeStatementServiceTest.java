package com.jclinical.accounting.domain.service;

import com.jclinical.accounting.domain.model.IncomeStatementReport;
import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.JournalQueryResult;
import com.jclinical.accounting.domain.model.TrialBalanceReport;
import com.jclinical.accounting.domain.model.WasteReport;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IncomeStatementServiceTest {

    private final InMemoryJournalRepository repository = new InMemoryJournalRepository();
    private static final StaffPermissionCheckerPort ALLOW_ALL = (c, u, p) -> true;
    private static final UUID ACTING_USER = UUID.randomUUID();
    private final IncomeStatementService service = new IncomeStatementService(repository, ALLOW_ALL);

    @Test
    void calculatesCurrentPeriodComparisonAccountsAndTrend() {
        UUID clinicId = UUID.randomUUID();
        repository.entries.add(entry(clinicId, "2026-07-02",
                line("41000", "Ingresos por servicios", "0", "1000"),
                line("11100", "Caja", "1000", "0")));
        repository.entries.add(entry(clinicId, "2026-07-04",
                line("51000", "Costo de insumos", "200", "0"),
                line("12100", "Inventario", "0", "200")));
        repository.entries.add(entry(clinicId, "2026-07-05",
                line("52100", "Mermas", "25", "0"),
                line("12100", "Inventario", "0", "25")));
        repository.entries.add(entry(clinicId, "2026-07-06",
                line("52200", "Gastos generales", "75", "0"),
                line("11100", "Caja", "0", "75")));
        repository.entries.add(entry(clinicId, "2026-06-24",
                line("41000", "Ingresos por servicios", "0", "800"),
                line("11100", "Caja", "800", "0")));
        repository.entries.add(entry(clinicId, "2026-06-26",
                line("51000", "Costo de insumos", "160", "0"),
                line("12100", "Inventario", "0", "160")));

        IncomeStatementReport report = service.generateIncomeStatement(
                ACTING_USER,
                clinicId,
                LocalDate.parse("2026-07-01"),
                LocalDate.parse("2026-07-07"),
                true);

        assertEquals(new BigDecimal("1000"), report.current().income());
        assertEquals(new BigDecimal("200"), report.current().directCosts());
        assertEquals(new BigDecimal("800"), report.current().grossProfit());
        assertEquals(new BigDecimal("25"), report.current().waste());
        assertEquals(new BigDecimal("75"), report.current().otherExpenses());
        assertEquals(new BigDecimal("300"), report.current().totalExpenses());
        assertEquals(new BigDecimal("700"), report.current().netProfit());
        assertEquals(new BigDecimal("70.00"), report.current().netMarginPercentage());

        assertEquals(LocalDate.parse("2026-06-24"), report.comparisonPeriod().from());
        assertEquals(LocalDate.parse("2026-06-30"), report.comparisonPeriod().to());
        assertEquals(new BigDecimal("800"), report.previous().income());
        assertEquals(new BigDecimal("640"), report.previous().netProfit());
        assertEquals(new BigDecimal("25.00"), report.change().incomePercentage());
        assertEquals(new BigDecimal("9.38"), report.change().netProfitPercentage());
        assertEquals(4, report.accounts().size());
        assertEquals(6, report.trend().size());
        assertEquals(new BigDecimal("1000"), report.trend().stream()
                .map(IncomeStatementReport.TrendPoint::income)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(new BigDecimal("300"), report.trend().stream()
                .map(IncomeStatementReport.TrendPoint::expenses)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void omitsComparisonAndMarksNewActivityWithoutAnArtificialPercentage() {
        UUID clinicId = UUID.randomUUID();
        repository.entries.add(entry(clinicId, "2026-07-01",
                line("41000", "Ingresos", "0", "100")));

        IncomeStatementReport report = service.generateIncomeStatement(
                ACTING_USER,
                clinicId,
                LocalDate.parse("2026-07-01"),
                LocalDate.parse("2026-07-01"),
                false);

        assertNull(report.comparisonPeriod());
        assertNull(report.change().incomePercentage());
        assertEquals(BigDecimal.ZERO, report.previous().income());
    }

    @Test
    void buildsTrialBalanceWithOpeningBalancesNatureAndOnlyInPeriodMovements() {
        UUID clinicId = UUID.randomUUID();
        repository.entries.add(entry(clinicId, "2026-06-30",
                line("11100", "Caja", "500", "0"),
                line("41000", "Ingresos", "0", "200"),
                line("29900", "", "0", "50")));
        JournalEntry current = entry(clinicId, "2026-07-02",
                line("11100", "Caja", "75", "0"),
                line("41000", "Ingresos", "0", "40"),
                line("99900", "Cuenta custom", "0", "12"),
                line("11100", "Caja", "0", "0"));
        repository.entries.add(current);
        repository.entries.add(entry(clinicId, "2026-07-09", line("11100", "Caja", "900", "0")));

        TrialBalanceReport report = service.generateTrialBalance(ACTING_USER, clinicId,
                LocalDate.parse("2026-07-01"), LocalDate.parse("2026-07-07"));

        assertEquals(List.of("11100", "29900", "41000", "99900"),
                report.accounts().stream().map(TrialBalanceReport.AccountLine::code).toList());
        TrialBalanceReport.AccountLine cash = report.accounts().get(0);
        assertEquals(new BigDecimal("500"), cash.initialBalance());
        assertEquals(new BigDecimal("75"), cash.debit());
        assertEquals(new BigDecimal("575"), cash.finalBalance());
        assertEquals("DEBIT", cash.balanceNature());
        assertEquals(1, cash.movements().size());
        TrialBalanceReport.AccountLine revenue = report.accounts().get(2);
        assertEquals(new BigDecimal("200"), revenue.initialCredit());
        assertEquals(new BigDecimal("40"), revenue.credit());
        assertEquals(new BigDecimal("240"), revenue.finalBalance());
        assertEquals("INCOME", revenue.category());
        assertEquals("Cuenta sin nombre", report.accounts().get(1).name());
        assertEquals("CUSTOM", report.accounts().get(3).category());
        assertEquals(new BigDecimal("575"), report.totals().finalDebit());
        assertEquals(new BigDecimal("302"), report.totals().finalCredit());
    }

    @Test
    void reportsOnlyPositiveWasteLinesAndValidatesAccessAndPeriod() {
        UUID clinicId = UUID.randomUUID();
        repository.entries.add(entry(clinicId, "2026-07-01",
                line("52100", "Merma", "25", "0"), line("12100", "Almacén", "0", "25")));
        repository.entries.add(entry(clinicId, "2026-07-02",
                line("52100", "Reverso", "0", "5")));

        WasteReport report = service.generateWasteReport(ACTING_USER, clinicId,
                LocalDate.parse("2026-07-01"), LocalDate.parse("2026-07-07"));

        assertEquals(1, report.totalEvents());
        assertEquals(new BigDecimal("25"), report.totalAmount());
        assertEquals(new BigDecimal("25"), report.lines().get(0).amount());
        assertThrows(IllegalArgumentException.class, () -> service.generateWasteReport(
                ACTING_USER, clinicId, LocalDate.parse("2026-07-08"), LocalDate.parse("2026-07-01")));
        assertThrows(NullPointerException.class, () -> service.generateWasteReport(
                ACTING_USER, clinicId, null, LocalDate.parse("2026-07-01")));

        IncomeStatementService denied = new IncomeStatementService(repository, (c, u, p) -> false);
        assertThrows(RuntimeException.class, () -> denied.generateWasteReport(
                ACTING_USER, clinicId, LocalDate.parse("2026-07-01"), LocalDate.parse("2026-07-07")));
        assertThrows(RuntimeException.class, () -> service.generateIncomeStatement(
                null, clinicId, LocalDate.parse("2026-07-01"), LocalDate.parse("2026-07-07"), false));
    }

    @Test
    void incomeStatementNeedsFinancialReportsWhileTrialBalanceAndWasteNeedAdvancedReports() {
        UUID clinicId = UUID.randomUUID();
        LocalDate from = LocalDate.parse("2026-07-01");
        LocalDate to = LocalDate.parse("2026-07-07");
        IncomeStatementService basicOnly = new IncomeStatementService(repository,
                (c, u, p) -> p == StaffPermission.VIEW_FINANCIAL_REPORTS);
        IncomeStatementService advancedOnly = new IncomeStatementService(repository,
                (c, u, p) -> p == StaffPermission.VIEW_ADVANCED_REPORTS);

        basicOnly.generateIncomeStatement(ACTING_USER, clinicId, from, to, false);
        assertThrows(RuntimeException.class, () -> basicOnly.generateTrialBalance(ACTING_USER, clinicId, from, to));
        assertThrows(RuntimeException.class, () -> basicOnly.generateWasteReport(ACTING_USER, clinicId, from, to));

        advancedOnly.generateTrialBalance(ACTING_USER, clinicId, from, to);
        advancedOnly.generateWasteReport(ACTING_USER, clinicId, from, to);
        assertThrows(RuntimeException.class,
                () -> advancedOnly.generateIncomeStatement(ACTING_USER, clinicId, from, to, false));
    }

    private static JournalEntry entry(UUID clinicId, String date, JournalLine... lines) {
        return JournalEntry.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .entryDate(LocalDate.parse(date))
                .lines(List.of(lines))
                .build();
    }

    private static JournalLine line(String code, String name, String debit, String credit) {
        return JournalLine.builder()
                .accountCode(code)
                .accountName(name)
                .debit(new BigDecimal(debit))
                .credit(new BigDecimal(credit))
                .build();
    }

    private static final class InMemoryJournalRepository implements JournalEntryRepositoryPort {
        private final List<JournalEntry> entries = new ArrayList<>();

        @Override
        public JournalEntry save(JournalEntry entry) {
            entries.add(entry);
            return entry;
        }

        @Override
        public boolean existsBySourceEventId(UUID sourceEventId) {
            return false;
        }

        @Override
        public List<JournalEntry> findByClinicId(UUID clinicId) {
            return entries.stream().filter(entry -> clinicId.equals(entry.getClinicId())).toList();
        }

        @Override
        public List<JournalEntry> findByClinicIdAndEntryDateBetween(UUID clinicId, LocalDate from, LocalDate to) {
            return entries.stream()
                    .filter(entry -> clinicId.equals(entry.getClinicId()))
                    .filter(entry -> !entry.getEntryDate().isBefore(from) && !entry.getEntryDate().isAfter(to))
                    .toList();
        }

        @Override
        public List<JournalEntry> findByClinicIdAndBankAccountId(UUID clinicId, UUID bankAccountId) {
            return List.of();
        }

        @Override
        public JournalQueryResult queryByClinic(
                UUID clinicId,
                LocalDate from,
                LocalDate to,
                String search,
                String sourceEventType,
                int page,
                int size) {
            List<JournalEntry> filtered = findByClinicId(clinicId).stream()
                    .filter(entry -> !entry.getEntryDate().isBefore(from) && !entry.getEntryDate().isAfter(to))
                    .filter(entry -> sourceEventType == null || sourceEventType.isBlank()
                            || sourceEventType.equals(entry.getSourceEventType()))
                    .toList();
            BigDecimal debit = filtered.stream()
                    .flatMap(entry -> entry.getLines().stream())
                    .map(line -> line.getDebit() == null ? BigDecimal.ZERO : line.getDebit())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal credit = filtered.stream()
                    .flatMap(entry -> entry.getLines().stream())
                    .map(line -> line.getCredit() == null ? BigDecimal.ZERO : line.getCredit())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            return new JournalQueryResult(filtered, filtered.size(), debit, credit, 0, size, 1);
        }
    }
}
