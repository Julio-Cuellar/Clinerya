package com.jclinical.notifications.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Colas de Notifications para los eventos de cobro de Billing (CLINYA-30). Cada cola es durable y manda sus
 * mensajes fallidos a {@code jclinical.dlx}, de donde caen en {@code notifications.dlq}.
 */
@Configuration
public class NotificationsRabbitConfig {

    public static final String PAYMENT_FAILED_QUEUE = "notifications.billing.payment_failed";
    public static final String ENTITLEMENT_CHANGED_QUEUE = "notifications.billing.entitlement_changed";
    public static final String DEAD_LETTER_QUEUE = "notifications.dlq";

    @Bean
    public Queue billingPaymentFailedQueue() {
        return QueueBuilder.durable(PAYMENT_FAILED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.BILLING_PAYMENT_FAILED)
                .build();
    }

    @Bean
    public Queue billingEntitlementChangedQueue() {
        return QueueBuilder.durable(ENTITLEMENT_CHANGED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED)
                .build();
    }

    @Bean
    public Queue notificationsDeadLetterQueue() {
        return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    public Binding billingPaymentFailedBinding(Queue billingPaymentFailedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(billingPaymentFailedQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED);
    }

    @Bean
    public Binding billingEntitlementChangedBinding(Queue billingEntitlementChangedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(billingEntitlementChangedQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED);
    }

    @Bean
    public Binding notificationsDeadLetterPaymentFailedBinding(Queue notificationsDeadLetterQueue,
                                                               DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(notificationsDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED);
    }

    @Bean
    public Binding notificationsDeadLetterEntitlementChangedBinding(Queue notificationsDeadLetterQueue,
                                                                    DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(notificationsDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED);
    }
}
