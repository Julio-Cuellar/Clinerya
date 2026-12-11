package com.jclinical.accounting.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountingMessagingConfigTest {

    private final AccountingRabbitConfig config = new AccountingRabbitConfig();

    @Test
    void declaresDurableQueuesAndRoutesFailedMessagesToDeadLetterExchange() {
        List<Queue> eventQueues = List.of(config.consumptionReconciledQueue(), config.paymentRegisteredQueue(),
                config.supplyWastedQueue(), config.cashExpenseRegisteredQueue(), config.cashExpenseVoidedQueue(),
                config.purchaseOrderCreatedQueue());
        List<String> names = List.of(AccountingRabbitConfig.CONSUMPTION_RECONCILED_QUEUE,
                AccountingRabbitConfig.PAYMENT_REGISTERED_QUEUE, AccountingRabbitConfig.SUPPLY_WASTED_QUEUE,
                AccountingRabbitConfig.CASH_EXPENSE_REGISTERED_QUEUE, AccountingRabbitConfig.CASH_EXPENSE_VOIDED_QUEUE,
                AccountingRabbitConfig.PURCHASE_ORDER_CREATED_QUEUE);
        List<String> routingKeys = List.of(DomainEventRoutingKeys.CONSUMPTION_RECONCILED,
                DomainEventRoutingKeys.PAYMENT_REGISTERED, DomainEventRoutingKeys.SUPPLY_WASTED,
                DomainEventRoutingKeys.CASH_EXPENSE_REGISTERED, DomainEventRoutingKeys.CASH_EXPENSE_VOIDED,
                DomainEventRoutingKeys.PURCHASE_ORDER_CREATED);

        for (int i = 0; i < eventQueues.size(); i++) {
            Queue queue = eventQueues.get(i);
            assertEquals(names.get(i), queue.getName());
            assertTrue(queue.isDurable());
            assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE,
                    queue.getArguments().get("x-dead-letter-exchange"));
            assertEquals(routingKeys.get(i), queue.getArguments().get("x-dead-letter-routing-key"));
        }
        assertEquals(AccountingRabbitConfig.DEAD_LETTER_QUEUE, config.areDeadLetterQueue().getName());
    }

    @Test
    void createsBindingsForEachEventQueueAndDeadLetterRoutingKey() {
        TopicExchange events = new TopicExchange("domain.events");
        DirectExchange deadLetters = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        Queue dlq = config.areDeadLetterQueue();
        var consumption = config.consumptionReconciledQueue();
        var payment = config.paymentRegisteredQueue();
        var waste = config.supplyWastedQueue();
        var cashRegistered = config.cashExpenseRegisteredQueue();
        var cashVoided = config.cashExpenseVoidedQueue();
        var purchase = config.purchaseOrderCreatedQueue();

        assertEquals(DomainEventRoutingKeys.CONSUMPTION_RECONCILED,
                config.consumptionReconciledBinding(consumption, events).getRoutingKey());
        assertEquals(DomainEventRoutingKeys.PAYMENT_REGISTERED,
                config.paymentRegisteredBinding(payment, events).getRoutingKey());
        assertEquals(DomainEventRoutingKeys.SUPPLY_WASTED,
                config.supplyWastedBinding(waste, events).getRoutingKey());
        assertEquals(DomainEventRoutingKeys.CASH_EXPENSE_REGISTERED,
                config.cashExpenseRegisteredBinding(cashRegistered, events).getRoutingKey());
        assertEquals(DomainEventRoutingKeys.CASH_EXPENSE_VOIDED,
                config.cashExpenseVoidedBinding(cashVoided, events).getRoutingKey());
        assertEquals(DomainEventRoutingKeys.PURCHASE_ORDER_CREATED,
                config.purchaseOrderCreatedBinding(purchase, events).getRoutingKey());
        assertEquals(6, List.of(config.areDeadLetterBinding(dlq, deadLetters),
                config.areDeadLetterPaymentBinding(dlq, deadLetters), config.areDeadLetterSupplyBinding(dlq, deadLetters),
                config.areDeadLetterCashRegisteredBinding(dlq, deadLetters), config.areDeadLetterCashVoidedBinding(dlq, deadLetters),
                config.areDeadLetterPurchaseCreatedBinding(dlq, deadLetters)).size());
    }

    @Test
    void declaresTicketVoidedQueueBindingAndDeadLetterRoute() {
        assertEquals("cash.ticket.voided", DomainEventRoutingKeys.TICKET_VOIDED);
        String queueName = AccountingRabbitConfig.TICKET_VOIDED_QUEUE;
        assertEquals("are.ticket.voided", queueName);

        Queue queue = config.ticketVoidedQueue();
        assertEquals(queueName, queue.getName());
        assertTrue(queue.isDurable());
        assertEquals("cash.ticket.voided", queue.getArguments().get("x-dead-letter-routing-key"));

        TopicExchange events = new TopicExchange("domain.events");
        DirectExchange deadLetters = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        assertEquals("cash.ticket.voided", config.ticketVoidedBinding(queue, events).getRoutingKey());
        assertEquals("cash.ticket.voided",
                config.areDeadLetterTicketVoidedBinding(config.areDeadLetterQueue(), deadLetters).getRoutingKey());
    }
}
