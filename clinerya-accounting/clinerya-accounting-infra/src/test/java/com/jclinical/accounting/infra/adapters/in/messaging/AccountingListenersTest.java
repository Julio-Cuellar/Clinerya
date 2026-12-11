package com.jclinical.accounting.infra.adapters.in.messaging;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
import com.jclinical.accounting.infra.config.AccountingRabbitConfig;
import com.jclinical.core.events.TicketVoidedEvent;
import com.jclinical.core.events.CashExpenseRegisteredEvent;
import com.jclinical.core.events.CashExpenseVoidedEvent;
import com.jclinical.core.events.ConsumoConciliadoEvent;
import com.jclinical.core.events.MermaCaducidadEvent;
import com.jclinical.core.events.PaymentRegisteredEvent;
import com.jclinical.core.events.PurchaseOrderCreatedEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

class AccountingListenersTest {

    private final ManageJournalUseCase journal = mock(ManageJournalUseCase.class);

    @Test
    void delegatesAllConsumedEventsAndHandlesAlreadyProcessedEvents() {
        CashExpenseRegisteredEvent expenseRegistered = mock(CashExpenseRegisteredEvent.class);
        CashExpenseVoidedEvent expenseVoided = mock(CashExpenseVoidedEvent.class);
        ConsumoConciliadoEvent consumption = mock(ConsumoConciliadoEvent.class);
        PaymentRegisteredEvent payment = mock(PaymentRegisteredEvent.class);
        PurchaseOrderCreatedEvent purchaseOrder = mock(PurchaseOrderCreatedEvent.class);
        MermaCaducidadEvent waste = mock(MermaCaducidadEvent.class);
        when(expenseRegistered.eventId()).thenReturn(UUID.randomUUID());
        when(expenseVoided.eventId()).thenReturn(UUID.randomUUID());
        when(consumption.eventId()).thenReturn(UUID.randomUUID());
        when(consumption.materials()).thenReturn(List.of());
        when(payment.eventId()).thenReturn(UUID.randomUUID());
        when(purchaseOrder.eventId()).thenReturn(UUID.randomUUID());
        when(waste.eventId()).thenReturn(UUID.randomUUID());
        when(journal.recordCashExpenseRegistered(expenseRegistered)).thenReturn(Optional.empty());
        when(journal.recordCashExpenseVoided(expenseVoided)).thenReturn(Optional.empty());
        when(journal.recordConsumptionReconciled(consumption)).thenReturn(Optional.empty());
        when(journal.recordPaymentRegistered(payment)).thenReturn(Optional.empty());
        when(journal.recordPurchaseOrderCreated(purchaseOrder)).thenReturn(Optional.empty());
        when(journal.recordSupplyWasted(waste)).thenReturn(Optional.empty());

        new CashExpenseRegisteredListener(journal).onCashExpenseRegistered(expenseRegistered);
        new CashExpenseVoidedListener(journal).onCashExpenseVoided(expenseVoided);
        new ConsumptionReconciledListener(journal).onConsumptionReconciled(consumption);
        new PaymentRegisteredListener(journal).onPaymentRegistered(payment);
        new PurchaseOrderCreatedListener(journal).onPurchaseOrderCreated(purchaseOrder);
        new SupplyWastedListener(journal).onSupplyWasted(waste);

        verify(journal).recordCashExpenseRegistered(expenseRegistered);
        verify(journal).recordCashExpenseVoided(expenseVoided);
        verify(journal).recordConsumptionReconciled(consumption);
        verify(journal).recordPaymentRegistered(payment);
        verify(journal).recordPurchaseOrderCreated(purchaseOrder);
        verify(journal).recordSupplyWasted(waste);
    }

    @Test
    void supportsGeneratedEntriesForEachEventType() {
        JournalEntry entry = mock(JournalEntry.class);
        when(entry.totalCredits()).thenReturn(java.math.BigDecimal.ONE);
        when(entry.totalDebits()).thenReturn(java.math.BigDecimal.ONE);
        when(entry.getId()).thenReturn(UUID.randomUUID());
        CashExpenseRegisteredEvent expenseRegistered = mock(CashExpenseRegisteredEvent.class);
        CashExpenseVoidedEvent expenseVoided = mock(CashExpenseVoidedEvent.class);
        ConsumoConciliadoEvent consumption = mock(ConsumoConciliadoEvent.class);
        PaymentRegisteredEvent payment = mock(PaymentRegisteredEvent.class);
        PurchaseOrderCreatedEvent purchaseOrder = mock(PurchaseOrderCreatedEvent.class);
        MermaCaducidadEvent waste = mock(MermaCaducidadEvent.class);
        when(consumption.materials()).thenReturn(List.of());
        when(journal.recordCashExpenseRegistered(expenseRegistered)).thenReturn(Optional.of(entry));
        when(journal.recordCashExpenseVoided(expenseVoided)).thenReturn(Optional.of(entry));
        when(journal.recordConsumptionReconciled(consumption)).thenReturn(Optional.of(entry));
        when(journal.recordPaymentRegistered(payment)).thenReturn(Optional.of(entry));
        when(journal.recordPurchaseOrderCreated(purchaseOrder)).thenReturn(Optional.of(entry));
        when(journal.recordSupplyWasted(waste)).thenReturn(Optional.of(entry));

        new CashExpenseRegisteredListener(journal).onCashExpenseRegistered(expenseRegistered);
        new CashExpenseVoidedListener(journal).onCashExpenseVoided(expenseVoided);
        new ConsumptionReconciledListener(journal).onConsumptionReconciled(consumption);
        new PaymentRegisteredListener(journal).onPaymentRegistered(payment);
        new PurchaseOrderCreatedListener(journal).onPurchaseOrderCreated(purchaseOrder);
        new SupplyWastedListener(journal).onSupplyWasted(waste);

        verify(journal).recordCashExpenseRegistered(expenseRegistered);
        verify(journal).recordCashExpenseVoided(expenseVoided);
        verify(journal).recordConsumptionReconciled(consumption);
        verify(journal).recordPaymentRegistered(payment);
        verify(journal).recordPurchaseOrderCreated(purchaseOrder);
        verify(journal).recordSupplyWasted(waste);
    }

    @Test
    void ticketVoidedListenerIsBoundToItsQueueAndDelegatesTheReversal() throws NoSuchMethodException {
        TicketVoidedEvent event = new TicketVoidedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), java.math.BigDecimal.TEN, java.math.BigDecimal.ZERO, List.of(), true, LocalDateTime.now());
        ManageJournalUseCase journalUseCase = org.mockito.Mockito.mock(ManageJournalUseCase.class);
        org.mockito.Mockito.when(journalUseCase.recordTicketVoided(event)).thenReturn(Optional.empty());
        TicketVoidedListener listener = new TicketVoidedListener(journalUseCase);

        RabbitListener annotation = TicketVoidedListener.class
                .getMethod("onTicketVoided", TicketVoidedEvent.class).getAnnotation(RabbitListener.class);
        assertNotNull(annotation);
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new String[] {AccountingRabbitConfig.TICKET_VOIDED_QUEUE}, annotation.queues());
        listener.onTicketVoided(event);
        org.mockito.Mockito.verify(journalUseCase).recordTicketVoided(event);
    }
}
