package com.jclinical.notifications.infra.config;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase;
import com.jclinical.notifications.domain.service.BillingNotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class NotificationsBillingMessagingConfigTest {

    private final NotificationsRabbitConfig config = new NotificationsRabbitConfig();

    @Test
    void declaresDurableQueuesThatDeadLetterToTheSharedExchangeWithTheirOwnKey() {
        List<Queue> queues = List.of(config.billingPaymentFailedQueue(), config.billingEntitlementChangedQueue());
        List<String> names = List.of("notifications.billing.payment_failed", "notifications.billing.entitlement_changed");
        List<String> keys = List.of(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED,
                DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED);

        for (int i = 0; i < queues.size(); i++) {
            Queue queue = queues.get(i);
            assertEquals(names.get(i), queue.getName());
            assertTrue(queue.isDurable());
            assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
            assertEquals(keys.get(i), queue.getArguments().get("x-dead-letter-routing-key"));
        }
        assertEquals("notifications.billing.payment_failed", NotificationsRabbitConfig.PAYMENT_FAILED_QUEUE);
        assertEquals("notifications.billing.entitlement_changed", NotificationsRabbitConfig.ENTITLEMENT_CHANGED_QUEUE);
        assertEquals("notifications.dlq", config.notificationsDeadLetterQueue().getName());
        assertTrue(config.notificationsDeadLetterQueue().isDurable());
    }

    @Test
    void bindsEachQueueToItsEventAndRoutesDeadLettersToTheErrorQueue() {
        TopicExchange events = new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE);
        DirectExchange deadLetters = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        Queue dlq = config.notificationsDeadLetterQueue();

        Binding failed = config.billingPaymentFailedBinding(config.billingPaymentFailedQueue(), events);
        Binding changed = config.billingEntitlementChangedBinding(config.billingEntitlementChangedQueue(), events);
        Binding deadFailed = config.notificationsDeadLetterPaymentFailedBinding(dlq, deadLetters);
        Binding deadChanged = config.notificationsDeadLetterEntitlementChangedBinding(dlq, deadLetters);

        assertEquals(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED, failed.getRoutingKey());
        assertEquals(NotificationsRabbitConfig.PAYMENT_FAILED_QUEUE, failed.getDestination());
        assertEquals(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED, changed.getRoutingKey());
        assertEquals(NotificationsRabbitConfig.ENTITLEMENT_CHANGED_QUEUE, changed.getDestination());
        assertEquals(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED, deadFailed.getRoutingKey());
        assertEquals(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED, deadChanged.getRoutingKey());
        assertEquals("notifications.dlq", deadFailed.getDestination());
        assertEquals("notifications.dlq", deadChanged.getDestination());
    }

    @Test
    void domainConfigCreatesTheBillingNotificationService() {
        BillingNotificationService service =
                new NotificationDomainConfig().billingNotificationService(mock(ManageNotificationsUseCase.class));

        assertNotNull(service);
    }

    @Test
    void transactionalWrapperDelegatesBothEvents() {
        BillingNotificationService delegate = mock(BillingNotificationService.class);
        TransactionalNotifyBillingEventsUseCase wrapper = new TransactionalNotifyBillingEventsUseCase(delegate);
        BillingPaymentFailedEvent failed = new BillingPaymentFailedEvent("e", UUID.randomUUID(), "sub", "in_1", "PLUS",
                Instant.now(), Instant.now());
        BillingEntitlementChangedEvent changed = new BillingEntitlementChangedEvent("ev", UUID.randomUUID(), "PLUS",
                "ACTIVE", null, null, 0, 0L, Instant.now());

        wrapper.onPaymentFailed(failed);
        wrapper.onEntitlementChanged(changed);

        verify(delegate).onPaymentFailed(failed);
        verify(delegate).onEntitlementChanged(changed);
    }
}
