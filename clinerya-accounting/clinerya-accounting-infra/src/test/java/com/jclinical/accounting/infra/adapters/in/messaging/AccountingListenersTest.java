package com.jclinical.accounting.infra.adapters.in.messaging;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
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
import java.lang.reflect.Method;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
    void ticketVoidedListenerIsBoundAndDelegatesTheReversal() throws Exception {
        Class<?> eventType = assertDoesNotThrow(() -> Class.forName("com.jclinical.core.events.TicketVoidedEvent"));
        Class<?> listenerType = assertDoesNotThrow(() ->
                Class.forName("com.jclinical.accounting.infra.adapters.in.messaging.TicketVoidedListener"));
        Method useCaseMethod = assertDoesNotThrow(() -> ManageJournalUseCase.class
                .getMethod("recordTicketVoided", eventType));
        Object event = eventType.getConstructor(UUID.class, UUID.class, UUID.class, UUID.class,
                        java.math.BigDecimal.class, java.math.BigDecimal.class, List.class, boolean.class, LocalDateTime.class)
                .newInstance(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        java.math.BigDecimal.TEN, java.math.BigDecimal.ZERO, List.of(), true, LocalDateTime.now());
        Object journalUseCase = org.mockito.Mockito.mock(ManageJournalUseCase.class);
        org.mockito.Mockito.when((Optional<?>) useCaseMethod.invoke(journalUseCase, event)).thenReturn(Optional.empty());
        Object listener = assertDoesNotThrow(() -> listenerType
                .getConstructor(ManageJournalUseCase.class).newInstance(journalUseCase));
        Method listenerMethod = assertDoesNotThrow(() -> listenerType.getMethod("onTicketVoided", eventType));

        RabbitListener annotation = listenerMethod.getAnnotation(RabbitListener.class);
        assertNotNull(annotation);
        listenerMethod.invoke(listener, event);
        useCaseMethod.invoke(org.mockito.Mockito.verify(journalUseCase), event);
    }
}
