package com.jclinical.accounting.infra.config;

import com.jclinical.accounting.domain.service.JournalEntryService;
import com.jclinical.core.events.TicketVoidedEvent;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TransactionalJournalUseCaseTest {

    @Test
    void delegatesJournalOperationsIncludingTicketVoids() {
        JournalEntryService service = mock(JournalEntryService.class);
        TransactionalJournalUseCase useCase = new TransactionalJournalUseCase(service);
        LocalDate queryDate = LocalDate.of(2026, 12, 11);
        TicketVoidedEvent ticketVoided = new TicketVoidedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                java.math.BigDecimal.TEN, java.math.BigDecimal.ZERO, List.of(), true, LocalDateTime.now());

        useCase.recordConsumptionReconciled(null);
        useCase.recordPaymentRegistered(null);
        useCase.recordTicketVoided(ticketVoided);
        useCase.recordSupplyWasted(null);
        useCase.listByClinic(null, null);
        useCase.queryByClinic(null, null, queryDate, queryDate, null, null, 0, 10);
        useCase.createManualEntry(null, null, null);
        useCase.recordCashExpenseRegistered(null);
        useCase.recordCashExpenseVoided(null);
        useCase.recordPurchaseOrderCreated(null);
        useCase.recordPayrollPayment(null);

        verify(service).recordConsumptionReconciled(null);
        verify(service).recordPaymentRegistered(null);
        verify(service).recordTicketVoided(ticketVoided);
        verify(service).recordSupplyWasted(null);
        verify(service).listByClinic(null, null);
        verify(service).queryByClinic(null, null, queryDate, queryDate, null, null, 0, 10);
        verify(service).createManualEntry(null, null, null);
        verify(service).recordCashExpenseRegistered(null);
        verify(service).recordCashExpenseVoided(null);
        verify(service).recordPurchaseOrderCreated(null);
        verify(service).recordPayrollPayment(null);
    }
}
