package com.jclinical.accounting.infra.config;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.BankAccountType;
import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.OpeningBalanceSetup;
import com.jclinical.accounting.domain.ports.out.BankAccountRepositoryPort;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.accounting.domain.ports.out.OpeningBalanceSetupRepositoryPort;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.accounting.infra.adapters.out.persistence.BankAccountEntity;
import com.jclinical.accounting.infra.adapters.out.persistence.JournalEntryEntity;
import com.jclinical.accounting.infra.adapters.out.persistence.JournalLineEntity;
import com.jclinical.accounting.infra.adapters.out.persistence.OpeningBalanceSetupEntity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class AccountingDomainConfigTest {

    private final AccountingDomainConfig config = new AccountingDomainConfig();

    @Test
    void createsDomainServicesWithProvidedPorts() {
        var journalRepo = mock(JournalEntryRepositoryPort.class);
        var setupRepo = mock(OpeningBalanceSetupRepositoryPort.class);
        var accountRepo = mock(BankAccountRepositoryPort.class);
        var permissions = mock(StaffPermissionCheckerPort.class);

        assertNotNull(config.journalEntryService(journalRepo, permissions));
        assertNotNull(config.incomeStatementService(journalRepo, permissions));
        assertNotNull(config.openingBalanceService(setupRepo, accountRepo, journalRepo, permissions));
    }

    @Test
    void mapsJournalEntriesAndHandlesNullAndMissingLineCollections() {
        var mapper = config.journalEntryMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var line = JournalLine.builder().id(UUID.randomUUID()).accountCode("10100").accountName("Caja")
                .debit(BigDecimal.TEN).credit(BigDecimal.ZERO).build();
        var domain = JournalEntry.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .entryDate(LocalDate.of(2026, 1, 1)).lines(List.of(line)).build();

        JournalEntryEntity entity = mapper.toEntity(domain);

        assertSame(entity, entity.getLines().getFirst().getJournalEntry());
        assertEquals(line.getId(), mapper.toDomain(entity).getLines().getFirst().getId());
        domain.setLines(null);
        assertTrue(mapper.toEntity(domain).getLines().isEmpty());
        var noLines = JournalEntryEntity.builder().lines(null).build();
        assertTrue(mapper.toDomain(noLines).getLines().isEmpty());
    }

    @Test
    void mapsBankAccountEnumsAndUsesDefaultsForNullValues() {
        var mapper = config.bankAccountMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var domain = BankAccount.builder().id(UUID.randomUUID()).accountType(BankAccountType.CREDIT)
                .accountKind(com.jclinical.accounting.domain.model.OperationalAccountKind.RESERVE).build();
        var entity = mapper.toEntity(domain);
        assertEquals("CREDIT", entity.getAccountType());
        assertEquals("RESERVE", entity.getAccountKind());
        assertEquals(BankAccountType.CREDIT, mapper.toDomain(entity).getAccountType());
        var sparseEntity = BankAccountEntity.builder().build();
        assertEquals(BankAccountType.DEBIT, mapper.toDomain(sparseEntity).getAccountType());
        assertEquals("DEBIT", mapper.toEntity(BankAccount.builder().build()).getAccountType());
        assertEquals("BANK", mapper.toEntity(BankAccount.builder().build()).getAccountKind());
    }

    @Test
    void mapsOpeningBalanceAndReturnsNullForNullInputs() {
        var mapper = config.openingBalanceSetupMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var domain = OpeningBalanceSetup.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .entryDate(LocalDate.of(2026, 1, 1)).cashOpeningAmount(BigDecimal.TEN)
                .inventoryOpeningAmount(BigDecimal.ONE).totalOpeningAssets(new BigDecimal("11"))
                .capitalAccountCode("30100").capitalAccountName("Capital").journalEntryId(UUID.randomUUID())
                .notes("Migración").build();
        OpeningBalanceSetupEntity entity = mapper.toEntity(domain);
        assertEquals(domain.getClinicId(), mapper.toDomain(entity).getClinicId());
        assertEquals(domain.getNotes(), entity.getNotes());
    }
}
