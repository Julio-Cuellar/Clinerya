package com.jclinical.accounting.infra.adapters.in.web;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.JournalQueryResult;
import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
import com.jclinical.accounting.infra.adapters.in.web.dto.CreateJournalEntryRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.CreateJournalLineRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JournalEntryControllerTest {

    private final ManageJournalUseCase journal = mock(ManageJournalUseCase.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final JournalEntryController controller = new JournalEntryController(journal, currentUser);
    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();

    @Test
    void listsEntriesForCurrentUserAndClinic() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(journal.listByClinic(actor, clinic)).thenReturn(List.of(entry()));

        var response = controller.listByClinic(clinic);

        assertEquals(1, response.getBody().size());
        assertEquals(new BigDecimal("75"), response.getBody().getFirst().totalDebit());
        assertEquals("Banco", response.getBody().getFirst().lines().getFirst().accountName());
        verify(journal).listByClinic(actor, clinic);
    }

    @Test
    void passesAllJournalQueryFiltersAndMapsPagination() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        var query = new JournalQueryResult(List.of(entry()), 7, new BigDecimal("75"), new BigDecimal("75"), 2, 3, 3);
        when(journal.queryByClinic(actor, clinic, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31),
                "Banco", "MANUAL", 2, 3)).thenReturn(query);

        var response = controller.query(clinic, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31),
                "Banco", "MANUAL", 2, 3);

        assertEquals(7, response.getBody().totalEntries());
        assertEquals(3, response.getBody().totalPages());
        verify(journal).queryByClinic(actor, clinic, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31),
                "Banco", "MANUAL", 2, 3);
    }

    @Test
    void createsManualEntryWithMappedJournalLines() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(journal.createManualEntry(eq(actor), eq(clinic), any(JournalEntry.class))).thenAnswer(invocation -> invocation.getArgument(2));
        var request = new CreateJournalEntryRequest("Apertura", LocalDate.of(2026, 1, 1), List.of(
                new CreateJournalLineRequest("10100", "Banco", new BigDecimal("75"), BigDecimal.ZERO)));

        var response = controller.createManual(clinic, request);

        assertEquals("Apertura", response.getBody().description());
        assertEquals("10100", response.getBody().lines().getFirst().accountCode());
        assertEquals(new BigDecimal("75"), response.getBody().totalDebit());
        verify(journal).createManualEntry(eq(actor), eq(clinic), any(JournalEntry.class));
    }

    private JournalEntry entry() {
        return JournalEntry.builder().id(UUID.randomUUID()).clinicId(clinic).description("Ajuste")
                .entryDate(LocalDate.of(2026, 1, 1)).lines(List.of(JournalLine.builder()
                        .id(UUID.randomUUID()).accountCode("10100").accountName("Banco")
                        .debit(new BigDecimal("75")).credit(new BigDecimal("75")).build())).build();
    }
}
