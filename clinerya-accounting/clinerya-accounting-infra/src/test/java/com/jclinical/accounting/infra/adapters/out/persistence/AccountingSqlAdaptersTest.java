package com.jclinical.accounting.infra.adapters.out.persistence;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.OpeningBalanceSetup;
import com.jclinical.accounting.infra.config.AccountingDomainConfig;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountingSqlAdaptersTest {

    private final AccountingDomainConfig config = new AccountingDomainConfig();

    @Test
    void bankAccountAdapterMapsSingleAndMultipleRecordsAndOptionalLookup() {
        var spring = mock(SpringDataBankAccountRepository.class);
        var mapper = config.bankAccountMapper();
        var adapter = new SqlBankAccountRepository(spring, mapper);
        UUID clinic = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        var domain = bankAccount(accountId, clinic);
        var entity = mapper.toEntity(domain);
        when(spring.save(any(BankAccountEntity.class))).thenReturn(entity);
        when(spring.saveAll(any())).thenReturn(List.of(entity));
        when(spring.findByClinicIdOrderByCreatedAtAsc(clinic)).thenReturn(List.of(entity));
        when(spring.findByIdAndClinicId(accountId, clinic)).thenReturn(Optional.of(entity));

        assertEquals(accountId, adapter.save(domain).getId());
        assertEquals("Cuenta", adapter.saveAll(List.of(domain)).getFirst().getAlias());
        assertEquals(1, adapter.findByClinicId(clinic).size());
        assertEquals(accountId, adapter.findByIdAndClinicId(accountId, clinic).orElseThrow().getId());
        when(spring.findByIdAndClinicId(accountId, clinic)).thenReturn(Optional.empty());
        assertTrue(adapter.findByIdAndClinicId(accountId, clinic).isEmpty());
        verify(spring).findByClinicIdOrderByCreatedAtAsc(clinic);
    }

    @Test
    void journalAdapterMapsCRUDQueriesAndNumericAggregateValues() {
        var spring = mock(SpringDataJournalEntryRepository.class);
        var mapper = config.journalEntryMapper();
        var adapter = new SqlJournalEntryRepository(spring, mapper);
        UUID clinic = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        var entry = journalEntry(entryId, clinic);
        var entity = mapper.toEntity(entry);
        when(spring.save(any(JournalEntryEntity.class))).thenReturn(entity);
        when(spring.existsBySourceEventId(entryId)).thenReturn(true);
        when(spring.findByClinicIdOrderByCreatedAtDesc(clinic)).thenReturn(List.of(entity));
        when(spring.findByClinicIdAndEntryDateBetweenOrderByEntryDateAscCreatedAtAsc(clinic,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))).thenReturn(List.of(entity));
        when(spring.findByClinicIdAndBankAccountId(clinic, entry.getLines().getFirst().getBankAccountId())).thenReturn(List.of(entity));
        when(spring.search(org.mockito.ArgumentMatchers.eq(clinic), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(entity), org.springframework.data.domain.PageRequest.of(1, 5), 6));
        when(spring.totals(clinic, null, null, "", "")).thenReturn(List.<Object[]>of(new Object[]{new BigDecimal("25"), "25.00"}));

        assertEquals(entryId, adapter.save(entry).getId());
        assertTrue(adapter.existsBySourceEventId(entryId));
        assertEquals(1, adapter.findByClinicId(clinic).size());
        assertEquals(1, adapter.findByClinicIdAndEntryDateBetween(clinic, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 1, 31)).size());
        assertEquals(1, adapter.findByClinicIdAndBankAccountId(clinic, entry.getLines().getFirst().getBankAccountId()).size());
        var result = adapter.queryByClinic(clinic, null, null, "", "", 1, 5);
        assertEquals(6, result.totalEntries());
        assertEquals(new BigDecimal("25"), result.totalDebit());
        assertEquals(new BigDecimal("25.00"), result.totalCredit());
        assertEquals(1, result.page());
        assertEquals(2, result.totalPages());
    }

    @Test
    void journalQueryDefaultsMissingAggregateTotalsToZero() {
        var spring = mock(SpringDataJournalEntryRepository.class);
        var adapter = new SqlJournalEntryRepository(spring, config.journalEntryMapper());
        when(spring.search(any(), any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(spring.totals(any(), any(), any(), any(), any())).thenReturn(List.of());

        var result = adapter.queryByClinic(UUID.randomUUID(), null, null, "", "", 0, 20);

        assertEquals(BigDecimal.ZERO, result.totalDebit());
        assertEquals(BigDecimal.ZERO, result.totalCredit());
        assertEquals(1, result.totalPages());
    }

    @Test
    void openingBalanceAdapterMapsSaveAndOptionalExistence() {
        var spring = mock(SpringDataOpeningBalanceSetupRepository.class);
        var mapper = config.openingBalanceSetupMapper();
        var adapter = new SqlOpeningBalanceSetupRepository(spring, mapper);
        UUID clinic = UUID.randomUUID();
        var setup = OpeningBalanceSetup.builder().id(UUID.randomUUID()).clinicId(clinic)
                .entryDate(LocalDate.of(2026, 1, 1)).cashOpeningAmount(BigDecimal.TEN)
                .inventoryOpeningAmount(BigDecimal.ZERO).totalOpeningAssets(BigDecimal.TEN)
                .capitalAccountCode("30100").capitalAccountName("Capital").journalEntryId(UUID.randomUUID()).build();
        var entity = mapper.toEntity(setup);
        when(spring.save(any(OpeningBalanceSetupEntity.class))).thenReturn(entity);
        when(spring.findByClinicId(clinic)).thenReturn(Optional.of(entity));
        when(spring.existsByClinicId(clinic)).thenReturn(true);

        assertEquals(setup.getId(), adapter.save(setup).getId());
        assertEquals(setup.getId(), adapter.findByClinicId(clinic).orElseThrow().getId());
        assertTrue(adapter.existsByClinicId(clinic));
        when(spring.findByClinicId(clinic)).thenReturn(Optional.empty());
        when(spring.existsByClinicId(clinic)).thenReturn(false);
        assertTrue(adapter.findByClinicId(clinic).isEmpty());
        assertFalse(adapter.existsByClinicId(clinic));
    }

    private BankAccount bankAccount(UUID id, UUID clinic) {
        return BankAccount.builder().id(id).clinicId(clinic).accountCode("11200").bankName("Banco")
                .alias("Cuenta").currency("MXN").openingBalance(BigDecimal.TEN)
                .openingDate(LocalDate.of(2026, 1, 1)).active(true).build();
    }

    private JournalEntry journalEntry(UUID id, UUID clinic) {
        return JournalEntry.builder().id(id).clinicId(clinic).description("Pago")
                .entryDate(LocalDate.of(2026, 1, 5)).sourceEventType("PAYMENT")
                .sourceEventId(UUID.randomUUID()).lines(List.of(JournalLine.builder()
                        .id(UUID.randomUUID()).bankAccountId(UUID.randomUUID()).accountCode("11200")
                        .accountName("Banco").debit(new BigDecimal("25")).credit(new BigDecimal("25")).build())).build();
    }
}
