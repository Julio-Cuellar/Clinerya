package com.jclinical.accounting.domain.service;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.JournalQueryResult;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubscriptionRevenueServiceTest {

    private static final UUID PLATFORM_CLINIC = UUID.fromString("00000000-0000-0000-0000-00000000c11a");
    private static final BigDecimal VAT_16 = new BigDecimal("0.16");

    private final InMemoryJournalRepository repository = new InMemoryJournalRepository();
    private final SubscriptionRevenueService service =
            new SubscriptionRevenueService(repository, PLATFORM_CLINIC, VAT_16);

    @Test
    void recordsPlusInvoiceSplittingIncomeAndVatInThePlatformLedger() {
        Optional<JournalEntry> result = service.recordInvoicePaid(invoice("stripe-invoice:in_1", 34684L, "mxn"));

        JournalEntry entry = result.orElseThrow();
        assertEquals(PLATFORM_CLINIC, entry.getClinicId());
        assertEquals("StripeInvoicePaid", entry.getSourceEventType());
        assertEquals(LocalDate.parse("2026-12-07"), entry.getEntryDate());
        assertLine(entry, "11500", "346.84", "0.00");
        assertLine(entry, "41100", "0.00", "299.00");
        assertLine(entry, "21400", "0.00", "47.84");
        assertEquals(new BigDecimal("346.84"), entry.totalDebits());
        assertEquals(entry.totalDebits(), entry.totalCredits());
    }

    @Test
    void entriesAreBalancedForAmountsThatDoNotDivideEvenlyByTheVatRate() {
        JournalEntry entry = service.recordInvoicePaid(invoice("stripe-invoice:in_2", 69484L, "mxn")).orElseThrow();
        assertEquals(entry.totalDebits(), entry.totalCredits());

        JournalEntry odd = service.recordInvoicePaid(invoice("stripe-invoice:in_3", 10001L, "mxn")).orElseThrow();
        assertEquals(new BigDecimal("100.01"), odd.totalDebits());
        assertEquals(odd.totalDebits(), odd.totalCredits());
    }

    @Test
    void ignoresAResentEventWithTheSameSourceEventId() {
        BillingInvoicePaidEvent event = invoice("stripe-invoice:in_dup", 34684L, "mxn");

        assertTrue(service.recordInvoicePaid(event).isPresent());
        assertTrue(service.recordInvoicePaid(event).isEmpty());
        assertEquals(1, repository.entries.size());
    }

    @Test
    void zeroAmountTrialInvoiceDoesNotCreateAnEntry() {
        assertTrue(service.recordInvoicePaid(invoice("stripe-invoice:in_trial", 0L, "mxn")).isEmpty());
        assertTrue(repository.entries.isEmpty());
    }

    @Test
    void incompleteEventsAreRejectedSoTheyEndInTheDeadLetterQueue() {
        assertThrows(IllegalArgumentException.class, () -> service.recordInvoicePaid(null));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(invoice(null, 34684L, "mxn")));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(invoice("  ", 34684L, "mxn")));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(invoice("stripe-invoice:in_x", -1L, "mxn")));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(invoice("stripe-invoice:in_x", 34684L, "usd")));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(invoice("stripe-invoice:in_x", 34684L, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(new BillingInvoicePaidEvent(
                        "stripe-invoice:in_x", null, "sub_1", "in_x", "PLUS", 34684L, "mxn", Instant.now())));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordInvoicePaid(new BillingInvoicePaidEvent(
                        "stripe-invoice:in_x", UUID.randomUUID(), "sub_1", "in_x", "PLUS", 34684L, "mxn", null)));
        assertTrue(repository.entries.isEmpty());
    }

    @Test
    void failsWhenThePlatformClinicIsNotConfigured() {
        SubscriptionRevenueService unconfigured = new SubscriptionRevenueService(repository, null, VAT_16);

        assertThrows(IllegalStateException.class,
                () -> unconfigured.recordInvoicePaid(invoice("stripe-invoice:in_1", 34684L, "mxn")));
        assertTrue(repository.entries.isEmpty());
    }

    @Test
    void zeroAmountInvoiceIsIgnoredEvenWithoutAPlatformClinic() {
        SubscriptionRevenueService unconfigured = new SubscriptionRevenueService(repository, null, VAT_16);

        assertTrue(unconfigured.recordInvoicePaid(invoice("stripe-invoice:in_trial", 0L, "mxn")).isEmpty());
    }

    private static BillingInvoicePaidEvent invoice(String sourceEventId, long amountPaidCents, String currency) {
        return new BillingInvoicePaidEvent(sourceEventId, UUID.randomUUID(), "sub_1", "in_1", "PLUS",
                amountPaidCents, currency, Instant.parse("2026-12-07T18:30:00Z"));
    }

    private static void assertLine(JournalEntry entry, String account, String debit, String credit) {
        JournalLine line = entry.getLines().stream()
                .filter(candidate -> account.equals(candidate.getAccountCode()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Falta la cuenta " + account));
        assertEquals(new BigDecimal(debit), line.getDebit());
        assertEquals(new BigDecimal(credit), line.getCredit());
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
            return entries.stream().anyMatch(entry -> sourceEventId.equals(entry.getSourceEventId()));
        }

        @Override
        public List<JournalEntry> findByClinicId(UUID clinicId) {
            return entries;
        }

        @Override
        public List<JournalEntry> findByClinicIdAndEntryDateBetween(UUID clinicId, LocalDate from, LocalDate to) {
            return entries;
        }

        @Override
        public List<JournalEntry> findByClinicIdAndBankAccountId(UUID clinicId, UUID bankAccountId) {
            return List.of();
        }

        @Override
        public JournalQueryResult queryByClinic(UUID clinicId, LocalDate from, LocalDate to, String search,
                                                String sourceEventType, int page, int size) {
            throw new UnsupportedOperationException();
        }
    }
}
