package com.jclinical.accounting.domain.service;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.JournalQueryResult;
import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.core.events.CashExpenseRegisteredEvent;
import com.jclinical.core.events.CashExpenseVoidedEvent;
import com.jclinical.core.events.ConsumoConciliadoEvent;
import com.jclinical.core.events.MermaCaducidadEvent;
import com.jclinical.core.events.PaymentRegisteredEvent;
import com.jclinical.core.events.PayrollPaymentRegisteredEvent;
import com.jclinical.core.events.PurchaseOrderCreatedEvent;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalEntryServiceTest {

    private final InMemoryJournalRepository repository = new InMemoryJournalRepository();
    private static final UUID ACTING_USER = UUID.randomUUID();
    private final JournalEntryService service = new JournalEntryService(repository, (c, u, p) -> true);

    @Test
    void recordsMixedPaymentWithBankLineAndAdvanceWhenQuotationIsNotFullyPaid() {
        UUID bankAccountId = UUID.randomUUID();
        PaymentRegisteredEvent event = new PaymentRegisteredEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("100.00"),
                new BigDecimal("250.00"),
                List.of(new PaymentRegisteredEvent.NonCashPaymentLine(bankAccountId, new BigDecimal("200.00"), "CARD", "AUTH-1")),
                false,
                LocalDateTime.parse("2026-08-09T10:15:00"));

        Optional<JournalEntry> result = service.recordPaymentRegistered(event);

        assertTrue(result.isPresent());
        JournalEntry entry = result.orElseThrow();
        assertEquals("PagoRegistrado", entry.getSourceEventType());
        assertEquals(LocalDate.parse("2026-08-09"), entry.getEntryDate());
        assertBalanced(entry, "350.00");
        assertLine(entry, "11100", new BigDecimal("100.00"), BigDecimal.ZERO, null);
        assertLine(entry, "11200", new BigDecimal("200.00"), BigDecimal.ZERO, bankAccountId);
        assertLine(entry, "11200", new BigDecimal("50.00"), BigDecimal.ZERO, null);
        assertLine(entry, "21100", BigDecimal.ZERO, new BigDecimal("350.00"), null);
    }

    @Test
    void skipsDuplicateSourceEvents() {
        UUID eventId = UUID.randomUUID();
        repository.knownSourceEventIds.add(eventId);
        PaymentRegisteredEvent event = new PaymentRegisteredEvent(
                eventId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                BigDecimal.TEN,
                BigDecimal.ZERO,
                List.of(),
                true,
                LocalDateTime.now());

        Optional<JournalEntry> result = service.recordPaymentRegistered(event);

        assertFalse(result.isPresent());
        assertEquals(0, repository.entries.size());
    }

    @Test
    void recordsCashExpenseAndVoidAsOppositeEntries() {
        UUID clinicId = UUID.randomUUID();
        CashExpenseRegisteredEvent expense = new CashExpenseRegisteredEvent(
                UUID.randomUUID(),
                clinicId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Papeleria",
                new BigDecimal("75.00"),
                LocalDateTime.parse("2026-08-09T13:00:00"));
        CashExpenseVoidedEvent voided = new CashExpenseVoidedEvent(
                UUID.randomUUID(),
                clinicId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("75.00"),
                "Captura duplicada",
                LocalDateTime.parse("2026-08-09T13:30:00"));

        JournalEntry expenseEntry = service.recordCashExpenseRegistered(expense).orElseThrow();
        JournalEntry voidEntry = service.recordCashExpenseVoided(voided).orElseThrow();

        assertLine(expenseEntry, "52200", new BigDecimal("75.00"), BigDecimal.ZERO, null);
        assertLine(expenseEntry, "11100", BigDecimal.ZERO, new BigDecimal("75.00"), null);
        assertLine(voidEntry, "11100", new BigDecimal("75.00"), BigDecimal.ZERO, null);
        assertLine(voidEntry, "52200", BigDecimal.ZERO, new BigDecimal("75.00"), null);
        assertBalanced(expenseEntry, "75.00");
        assertBalanced(voidEntry, "75.00");
    }

    @Test
    void recordsTicketVoidAsBalancedReversalOfCashBankAndServiceIncome() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        UUID bankId = UUID.randomUUID();
        Object event = ticketVoidedEvent(eventId, clinicId, ticketId, new BigDecimal("40.00"),
                new BigDecimal("60.00"), List.of(new PaymentRegisteredEvent.NonCashPaymentLine(
                        bankId, new BigDecimal("60.00"), "CARD", "AUTH-9")), true);

        JournalEntry reversal = invokeRecordTicketVoided(event).orElseThrow();

        assertEquals("PagoAnulado", reversal.getSourceEventType());
        assertEquals(eventId, reversal.getSourceEventId());
        assertEquals(clinicId, reversal.getClinicId());
        assertBalanced(reversal, "100.00");
        assertLine(reversal, "11100", BigDecimal.ZERO, new BigDecimal("40.00"), null);
        assertLine(reversal, "11200", BigDecimal.ZERO, new BigDecimal("60.00"), bankId);
        assertLine(reversal, "41000", new BigDecimal("100.00"), BigDecimal.ZERO, null);

        assertFalse(invokeRecordTicketVoided(event).isPresent());
        assertEquals(1, repository.entries.size());
    }

    @Test
    void reversesAnAdvanceToTheAdvanceLiabilityAccount() throws Exception {
        UUID eventId = UUID.randomUUID();
        Object event = ticketVoidedEvent(eventId, UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("75.00"), BigDecimal.ZERO, List.of(), false);

        JournalEntry reversal = invokeRecordTicketVoided(event).orElseThrow();

        assertEquals("PagoAnulado", reversal.getSourceEventType());
        assertEquals(eventId, reversal.getSourceEventId());
        assertBalanced(reversal, "75.00");
        assertLine(reversal, "11100", BigDecimal.ZERO, new BigDecimal("75.00"), null);
        assertLine(reversal, "21100", new BigDecimal("75.00"), BigDecimal.ZERO, null);
    }

    @Test
    void recordsPurchaseOrderOnlyWhenBankAccountIsPresent() {
        PurchaseOrderCreatedEvent withoutBank = new PurchaseOrderCreatedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "PO-1",
                "Proveedor",
                new BigDecimal("900.00"),
                null,
                LocalDateTime.now());

        assertFalse(service.recordPurchaseOrderCreated(withoutBank).isPresent());

        UUID bankAccountId = UUID.randomUUID();
        PurchaseOrderCreatedEvent withBank = new PurchaseOrderCreatedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "PO-2",
                "Proveedor",
                new BigDecimal("900.00"),
                bankAccountId,
                LocalDateTime.parse("2026-08-09T09:00:00"));

        JournalEntry entry = service.recordPurchaseOrderCreated(withBank).orElseThrow();

        assertLine(entry, "12100", new BigDecimal("900.00"), BigDecimal.ZERO, null);
        assertLine(entry, "11200", BigDecimal.ZERO, new BigDecimal("900.00"), bankAccountId);
        assertBalanced(entry, "900.00");
    }

    @Test
    void rejectsPayrollWhenAmountsDoNotMatch() {
        PayrollPaymentRegisteredEvent invalid = new PayrollPaymentRegisteredEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                new BigDecimal("1000.00"),
                new BigDecimal("800.00"),
                new BigDecimal("100.00"),
                LocalDate.parse("2026-08-09"));

        assertThrows(IllegalArgumentException.class, () -> service.recordPayrollPayment(invalid));
    }

    @Test
    void createsManualEntryWithGeneratedIdsAndBalancedLines() {
        UUID clinicId = UUID.randomUUID();
        JournalEntry manual = JournalEntry.builder()
                .entryDate(LocalDate.parse("2026-08-09"))
                .description("Ajuste manual")
                .lines(List.of(
                        JournalLine.builder().accountCode("11100").debit(new BigDecimal("10.00")).credit(BigDecimal.ZERO).build(),
                        JournalLine.builder().accountCode("41000").debit(BigDecimal.ZERO).credit(new BigDecimal("10.00")).build()
                ))
                .build();

        JournalEntry saved = service.createManualEntry(ACTING_USER, clinicId, manual);

        assertEquals(clinicId, saved.getClinicId());
        assertEquals("Manual", saved.getSourceEventType());
        assertTrue(saved.getLines().stream().allMatch(line -> line.getId() != null));
        assertBalanced(saved, "10.00");
    }

    @Test
    void recordsReconciledConsumptionAndSkipsEmptyOrDuplicateEvents() {
        UUID clinicId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        ConsumoConciliadoEvent event = new ConsumoConciliadoEvent(eventId, clinicId, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), LocalDateTime.parse("2026-08-10T08:30:00"), List.of(
                new ConsumoConciliadoEvent.MaterialLine(UUID.randomUUID(), "Guantes", new BigDecimal("2"), new BigDecimal("3.50")),
                new ConsumoConciliadoEvent.MaterialLine(UUID.randomUUID(), "Gasas", null, null)));

        JournalEntry entry = service.recordConsumptionReconciled(event).orElseThrow();
        assertEquals("Consumo de insumos conciliado - visita " + event.visitId(), entry.getDescription());
        assertEquals(LocalDate.parse("2026-08-10"), entry.getEntryDate());
        assertLine(entry, "51000", new BigDecimal("7.00"), BigDecimal.ZERO, null);
        assertBalanced(entry, "7.00");
        assertFalse(service.recordConsumptionReconciled(event).isPresent());
        assertFalse(service.recordConsumptionReconciled(new ConsumoConciliadoEvent(UUID.randomUUID(), clinicId, null, null, null, null, null,
                List.of(new ConsumoConciliadoEvent.MaterialLine(null, "", BigDecimal.ZERO, BigDecimal.TEN)))).isPresent());
    }

    @Test
    void recordsWasteAndUsesFallbackDescriptionForMissingMaterialName() {
        MermaCaducidadEvent event = new MermaCaducidadEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                UUID.randomUUID(), new BigDecimal("3"), new BigDecimal("2"), null);
        JournalEntry entry = service.recordSupplyWasted(event).orElseThrow();
        assertEquals("Merma o caducidad de insumo", entry.getDescription());
        assertEquals(LocalDate.now(), entry.getEntryDate());
        assertBalanced(entry, "6");
        assertFalse(service.recordSupplyWasted(event).isPresent());
        assertFalse(service.recordSupplyWasted(new MermaCaducidadEvent(UUID.randomUUID(), event.clinicId(), null, "", null,
                BigDecimal.TEN, BigDecimal.ZERO, null)).isPresent());
    }

    @Test
    void handlesPaymentLinesWithNullZeroAndUnassignedRemainder() {
        UUID bank = UUID.randomUUID();
        PaymentRegisteredEvent event = new PaymentRegisteredEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), null, new BigDecimal("100"),
                java.util.Arrays.asList(null, new PaymentRegisteredEvent.NonCashPaymentLine(bank, new BigDecimal("60"), "CARD", null),
                        new PaymentRegisteredEvent.NonCashPaymentLine(null, BigDecimal.ZERO, "CASH", null)), true, null);
        JournalEntry entry = service.recordPaymentRegistered(event).orElseThrow();
        assertEquals(3, entry.getLines().size());
        assertLine(entry, "11200", new BigDecimal("60"), BigDecimal.ZERO, bank);
        assertLine(entry, "11200", new BigDecimal("40"), BigDecimal.ZERO, null);
        assertLine(entry, "41000", BigDecimal.ZERO, new BigDecimal("100"), null);
        assertEquals(LocalDate.now(), entry.getEntryDate());
        assertFalse(service.recordPaymentRegistered(new PaymentRegisteredEvent(UUID.randomUUID(), UUID.randomUUID(), null, null, null, null,
                null, null, null, false, null)).isPresent());
    }

    @Test
    void recordsPayrollWithCustomFundingAndNoDeduction() {
        UUID bank = UUID.randomUUID();
        PayrollPaymentRegisteredEvent event = new PayrollPaymentRegisteredEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), bank,
                "11300", "Inversiones", new BigDecimal("900"), new BigDecimal("900"), BigDecimal.ZERO, null);
        JournalEntry entry = service.recordPayrollPayment(event).orElseThrow();
        assertEquals("11300", entry.getLines().get(1).getAccountCode());
        assertEquals("Inversiones", entry.getLines().get(1).getAccountName());
        assertEquals(2, entry.getLines().size());
        assertEquals(LocalDate.now(), entry.getEntryDate());
        assertBalanced(entry, "900");
    }

    @Test
    void validatesJournalQueriesAndRequiresPermissions() {
        UUID clinicId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> service.queryByClinic(ACTING_USER, clinicId,
                LocalDate.parse("2026-02-02"), LocalDate.parse("2026-02-01"), null, null, 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.queryByClinic(ACTING_USER, clinicId, null, null, null, null, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.queryByClinic(ACTING_USER, clinicId, null, null, null, null, 0, 101));
        JournalQueryResult result = service.queryByClinic(ACTING_USER, clinicId, null, null, "  pago ", " ALL ", 2, 10);
        assertEquals(2, result.page());
        assertEquals(LocalDate.of(1900, 1, 1), repository.lastFrom);
        assertEquals(LocalDate.of(9999, 12, 31), repository.lastTo);
        assertEquals("pago", repository.lastSearch);
        assertEquals("ALL", repository.lastEventType);

        JournalEntryService denied = new JournalEntryService(repository, (c, u, p) -> false);
        assertThrows(ClinicAccessDeniedException.class, () -> denied.listByClinic(ACTING_USER, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> denied.queryByClinic(ACTING_USER, clinicId, null, null, null, null, 0, 10));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listByClinic(null, clinicId));
        assertEquals(0, service.listByClinic(ACTING_USER, UUID.randomUUID()).size());
    }

    @Test
    void rejectsUnbalancedManualJournalAndZeroCashExpense() {
        JournalEntry unbalanced = JournalEntry.builder().description("invalid").lines(List.of(
                JournalLine.builder().accountCode("11100").debit(BigDecimal.TEN).credit(BigDecimal.ZERO).build(),
                JournalLine.builder().accountCode("41000").debit(BigDecimal.ZERO).credit(BigDecimal.ONE).build())).build();
        assertThrows(IllegalStateException.class, () -> service.createManualEntry(ACTING_USER, UUID.randomUUID(), unbalanced));
        CashExpenseRegisteredEvent zero = new CashExpenseRegisteredEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                null, BigDecimal.ZERO, null);
        assertFalse(service.recordCashExpenseRegistered(zero).isPresent());
    }

    private static void assertBalanced(JournalEntry entry, String expectedTotal) {
        BigDecimal expected = new BigDecimal(expectedTotal);
        assertEquals(expected, entry.totalDebits());
        assertEquals(expected, entry.totalCredits());
    }

    private static Object ticketVoidedEvent(UUID eventId, UUID clinicId, UUID ticketId,
                                             BigDecimal cashAmount, BigDecimal nonCashAmount,
                                             List<PaymentRegisteredEvent.NonCashPaymentLine> nonCashLines,
                                             boolean fullyPaid) throws Exception {
        Class<?> eventType = ticketVoidedEventType();
        Constructor<?> constructor = assertDoesNotThrow(() -> eventType.getConstructor(
                UUID.class, UUID.class, UUID.class, UUID.class,
                BigDecimal.class, BigDecimal.class, List.class, boolean.class, LocalDateTime.class));
        return constructor.newInstance(eventId, clinicId, ticketId, UUID.randomUUID(), cashAmount,
                nonCashAmount, nonCashLines, fullyPaid, LocalDateTime.parse("2026-08-09T13:30:00"));
    }

    private static Class<?> ticketVoidedEventType() {
        return assertDoesNotThrow(() -> Class.forName("com.jclinical.core.events.TicketVoidedEvent"),
                "El evento de anulación de ticket debe existir en core");
    }

    @SuppressWarnings("unchecked")
    private Optional<JournalEntry> invokeRecordTicketVoided(Object event) throws Exception {
        Method method = assertDoesNotThrow(() -> ManageJournalUseCase.class
                .getMethod("recordTicketVoided", event.getClass()),
                "ManageJournalUseCase debe exponer recordTicketVoided");
        return (Optional<JournalEntry>) method.invoke(service, event);
    }

    private static void assertLine(
            JournalEntry entry,
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            UUID bankAccountId) {
        boolean found = entry.getLines().stream().anyMatch(line ->
                accountCode.equals(line.getAccountCode())
                        && debit.compareTo(line.getDebit()) == 0
                        && credit.compareTo(line.getCredit()) == 0
                        && (bankAccountId == null || bankAccountId.equals(line.getBankAccountId())));
        assertTrue(found, "Expected line " + accountCode + " debit=" + debit + " credit=" + credit);
    }

    private static final class InMemoryJournalRepository implements JournalEntryRepositoryPort {
        private final List<JournalEntry> entries = new ArrayList<>();
        private final List<UUID> knownSourceEventIds = new ArrayList<>();
        private LocalDate lastFrom;
        private LocalDate lastTo;
        private String lastSearch;
        private String lastEventType;

        @Override
        public JournalEntry save(JournalEntry entry) {
            entries.add(entry);
            knownSourceEventIds.add(entry.getSourceEventId());
            return entry;
        }

        @Override
        public boolean existsBySourceEventId(UUID sourceEventId) {
            return knownSourceEventIds.contains(sourceEventId);
        }

        @Override
        public List<JournalEntry> findByClinicId(UUID clinicId) {
            return entries.stream().filter(entry -> clinicId.equals(entry.getClinicId())).toList();
        }

        @Override
        public List<JournalEntry> findByClinicIdAndEntryDateBetween(UUID clinicId, LocalDate from, LocalDate to) {
            return findByClinicId(clinicId).stream()
                    .filter(entry -> !entry.getEntryDate().isBefore(from) && !entry.getEntryDate().isAfter(to))
                    .toList();
        }

        @Override
        public List<JournalEntry> findByClinicIdAndBankAccountId(UUID clinicId, UUID bankAccountId) {
            return findByClinicId(clinicId).stream()
                    .filter(entry -> entry.getLines().stream().anyMatch(line -> bankAccountId.equals(line.getBankAccountId())))
                    .toList();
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
            lastFrom = from; lastTo = to; lastSearch = search; lastEventType = sourceEventType;
            List<JournalEntry> filtered = findByClinicIdAndEntryDateBetween(clinicId, from, to);
            BigDecimal debit = filtered.stream().map(JournalEntry::totalDebits).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal credit = filtered.stream().map(JournalEntry::totalCredits).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new JournalQueryResult(filtered, filtered.size(), debit, credit, page, size, 1);
        }
    }
}
