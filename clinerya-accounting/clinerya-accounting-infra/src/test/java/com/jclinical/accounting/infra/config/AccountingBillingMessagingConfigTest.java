package com.jclinical.accounting.infra.config;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.accounting.domain.service.SubscriptionRevenueService;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountingBillingMessagingConfigTest {

    private final AccountingRabbitConfig rabbit = new AccountingRabbitConfig();
    private final AccountingDomainConfig domain = new AccountingDomainConfig();

    @Test
    void invoicePaidQueueIsDurableAndDeadLettersToTheSharedExchange() {
        Queue queue = rabbit.billingInvoicePaidQueue();

        assertEquals("are.billing.invoice.paid", AccountingRabbitConfig.BILLING_INVOICE_PAID_QUEUE);
        assertEquals(AccountingRabbitConfig.BILLING_INVOICE_PAID_QUEUE, queue.getName());
        assertTrue(queue.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.BILLING_INVOICE_PAID, queue.getArguments().get("x-dead-letter-routing-key"));
    }

    @Test
    void invoicePaidQueueIsBoundToTheEventAndItsDeadLetterKeyReachesTheErrorQueue() {
        TopicExchange events = new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE);
        DirectExchange deadLetters = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);

        Binding live = rabbit.billingInvoicePaidBinding(rabbit.billingInvoicePaidQueue(), events);
        Binding dead = rabbit.areDeadLetterBillingInvoicePaidBinding(rabbit.areDeadLetterQueue(), deadLetters);

        assertEquals(DomainEventRoutingKeys.BILLING_INVOICE_PAID, live.getRoutingKey());
        assertEquals(AccountingRabbitConfig.BILLING_INVOICE_PAID_QUEUE, live.getDestination());
        assertEquals(DomainEventRoutingKeys.BILLING_INVOICE_PAID, dead.getRoutingKey());
        assertEquals(AccountingRabbitConfig.DEAD_LETTER_QUEUE, dead.getDestination());
    }

    @Test
    void platformClinicIdCanBeLeftBlankAndThenCostlyInvoicesAreRejected() {
        JournalEntryRepositoryPort repository = mock(JournalEntryRepositoryPort.class);

        SubscriptionRevenueService service = domain.subscriptionRevenueService(repository, "  ", new BigDecimal("0.16"));

        assertThrows(IllegalStateException.class, () -> service.recordInvoicePaid(invoice(34684L)));
    }

    @Test
    void configuredPlatformClinicReceivesTheEntry() {
        UUID platform = UUID.randomUUID();
        JournalEntryRepositoryPort repository = mock(JournalEntryRepositoryPort.class);
        when(repository.save(org.mockito.ArgumentMatchers.any(JournalEntry.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        SubscriptionRevenueService service =
                domain.subscriptionRevenueService(repository, " " + platform + " ", new BigDecimal("0.16"));

        assertEquals(platform, service.recordInvoicePaid(invoice(34684L)).orElseThrow().getClinicId());
    }

    @Test
    void transactionalWrapperDelegatesToTheDomainService() {
        SubscriptionRevenueService delegate = mock(SubscriptionRevenueService.class);
        BillingInvoicePaidEvent event = invoice(34684L);
        JournalEntry entry = JournalEntry.builder().id(UUID.randomUUID()).build();
        when(delegate.recordInvoicePaid(event)).thenReturn(Optional.of(entry));

        Optional<JournalEntry> result = new TransactionalSubscriptionRevenueUseCase(delegate).recordInvoicePaid(event);

        assertSame(entry, result.orElseThrow());
        verify(delegate).recordInvoicePaid(event);
    }

    private static BillingInvoicePaidEvent invoice(long cents) {
        return new BillingInvoicePaidEvent("stripe-invoice:in_1", UUID.randomUUID(), "sub_1", "in_1", "PLUS",
                cents, "mxn", Instant.parse("2026-12-07T18:30:00Z"));
    }
}
