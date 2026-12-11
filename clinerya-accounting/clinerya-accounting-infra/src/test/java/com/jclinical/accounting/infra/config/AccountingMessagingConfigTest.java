package com.jclinical.accounting.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.util.List;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
    void declaresTicketVoidedQueueBindingAndDeadLetterRoute() throws Exception {
        Field routingKeyField = assertDoesNotThrow(() -> DomainEventRoutingKeys.class.getField("TICKET_VOIDED"));
        assertEquals("cash.ticket.voided", routingKeyField.get(null));
        Field queueField = assertDoesNotThrow(() -> AccountingRabbitConfig.class.getField("TICKET_VOIDED_QUEUE"));
        String queueName = (String) queueField.get(null);
        assertEquals("are.ticket.voided", queueName);

        Method queueMethod = assertDoesNotThrow(() -> AccountingRabbitConfig.class.getMethod("ticketVoidedQueue"));
        Queue queue = (Queue) queueMethod.invoke(config);
        assertEquals(queueName, queue.getName());
        assertTrue(queue.isDurable());
        assertEquals("cash.ticket.voided", queue.getArguments().get("x-dead-letter-routing-key"));

        TopicExchange events = new TopicExchange("domain.events");
        DirectExchange deadLetters = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        Method liveBindingMethod = assertDoesNotThrow(() -> AccountingRabbitConfig.class
                .getMethod("ticketVoidedBinding", Queue.class, TopicExchange.class));
        assertEquals("cash.ticket.voided", ((org.springframework.amqp.core.Binding) liveBindingMethod
                .invoke(config, queue, events)).getRoutingKey());
        Method deadLetterBindingMethod = assertDoesNotThrow(() -> AccountingRabbitConfig.class
                .getMethod("areDeadLetterTicketVoidedBinding", Queue.class, DirectExchange.class));
        assertEquals("cash.ticket.voided", ((org.springframework.amqp.core.Binding) deadLetterBindingMethod
                .invoke(config, config.areDeadLetterQueue(), deadLetters)).getRoutingKey());
    }
}
