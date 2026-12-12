package com.jclinical.payments.infra.fraud;

import java.util.Map;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;

/** Payments-owned Rabbit queues for the antifraud event contract, each with the shared DLX. */
@Configuration
public class FraudAssessmentTopology {
    static final String EVENTS_EXCHANGE = "jclinical.domain.events";
    static final String DEAD_EXCHANGE = "jclinical.dlx";

    @Bean Queue fraudAssessmentRequestedQueue() { return QueueBuilder.durable("payments.fraud.assessment.requested")
            .withArguments(Map.of("x-dead-letter-exchange", DEAD_EXCHANGE, "x-dead-letter-routing-key", "payments.fraud.assessment.requested.dead")).build(); }
    @Bean Queue fraudAssessmentCompletedQueue() { return QueueBuilder.durable("payments.fraud.assessment.completed")
            .withArguments(Map.of("x-dead-letter-exchange", DEAD_EXCHANGE, "x-dead-letter-routing-key", "payments.fraud.assessment.completed.dead")).build(); }
    @Bean Queue fraudAssessmentRequestedDlq() { return QueueBuilder.durable("payments.fraud.assessment.requested.dlq").build(); }
    @Bean Queue fraudAssessmentCompletedDlq() { return QueueBuilder.durable("payments.fraud.assessment.completed.dlq").build(); }
    @Bean Binding requestedBinding(@Qualifier("fraudAssessmentRequestedQueue") Queue fraudAssessmentRequestedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(fraudAssessmentRequestedQueue).to(domainEventsExchange).with("fraud.assessment.requested"); }
    @Bean Binding completedBinding(@Qualifier("fraudAssessmentCompletedQueue") Queue fraudAssessmentCompletedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(fraudAssessmentCompletedQueue).to(domainEventsExchange).with("fraud.assessment.completed"); }
    @Bean Binding requestedDeadBinding(@Qualifier("fraudAssessmentRequestedDlq") Queue fraudAssessmentRequestedDlq, DirectExchange domainEventsDeadLetterExchange) { return BindingBuilder.bind(fraudAssessmentRequestedDlq).to(domainEventsDeadLetterExchange).with("payments.fraud.assessment.requested.dead"); }
    @Bean Binding completedDeadBinding(@Qualifier("fraudAssessmentCompletedDlq") Queue fraudAssessmentCompletedDlq, DirectExchange domainEventsDeadLetterExchange) { return BindingBuilder.bind(fraudAssessmentCompletedDlq).to(domainEventsDeadLetterExchange).with("payments.fraud.assessment.completed.dead"); }
}
