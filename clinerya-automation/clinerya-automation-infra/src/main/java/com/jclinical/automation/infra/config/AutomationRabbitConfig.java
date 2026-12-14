package com.jclinical.automation.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.topology.EventQueues;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cola de la automatizacion para la respuesta del medico. Tras los reintentos del contenedor el
 * mensaje pasa al exchange de dead letters compartido y queda en automation.dlq.
 */
@Configuration
public class AutomationRabbitConfig {

    public static final String REQUEST_RESOLVED_QUEUE = "automation.appointment-request.resolved";
    public static final String DEAD_LETTER_QUEUE = "automation.dlq";
    public static final String WHATSAPP_MESSAGE_RECEIVED_QUEUE = "automation.whatsapp.message.received";
    public static final String REMINDER_SCHEDULED_QUEUE = "automation.reminders.appointment.scheduled";
    public static final String REMINDER_RESCHEDULED_QUEUE = "automation.reminders.appointment.rescheduled";
    public static final String REMINDER_CANCELLED_QUEUE = "automation.reminders.appointment.cancelled";
    public static final String REMINDER_DELETED_QUEUE = "automation.reminders.appointment.deleted";
    public static final String PAYMENT_ISSUED_QUEUE = "automation.payment.codi.issued";
    public static final String PAYMENT_SUSPENDED_QUEUE = "automation.payment.codi.suspended";
    /** H3: aviso de progreso «generando tu QR». La cola existe desde el esqueleto; el listener lo agrega el frente D. */
    public static final String PAYMENT_QUEUED_QUEUE = "automation.payment.codi.queued";
    /** Pagos digitales F2: reenvio del QR vigente pedido por el personal. La cola existe desde el esqueleto; el listener lo agrega el frente D. */
    public static final String PAYMENT_RESEND_REQUESTED_QUEUE = "automation.payment.codi.resend.requested";
    public static final String PAYMENT_FAILED_QUEUE = "automation.payment.codi.failed";
    public static final String PAYMENT_RETRY_REJECTED_QUEUE = "automation.payment.retry.rejected";
    public static final String PAYMENT_CONFIRMED_QUEUE = "automation.payment.codi.confirmed";

    @Bean
    public Queue automationRequestResolvedQueue() {
        return QueueBuilder.durable(REQUEST_RESOLVED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED)
                .build();
    }

    @Bean
    public Queue automationWhatsAppMessageQueue() {
        return QueueBuilder.durable(WHATSAPP_MESSAGE_RECEIVED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.WHATSAPP_MESSAGE_RECEIVED)
                .build();
    }

    @Bean
    public Binding automationWhatsAppMessageBinding(Queue automationWhatsAppMessageQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationWhatsAppMessageQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.WHATSAPP_MESSAGE_RECEIVED);
    }

    @Bean
    public Binding automationWhatsAppDeadLetterBinding(Queue automationDeadLetterQueue, DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.WHATSAPP_MESSAGE_RECEIVED);
    }

    @Bean
    public Queue automationDeadLetterQueue() {
        return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    public Binding automationRequestResolvedBinding(Queue automationRequestResolvedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationRequestResolvedQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED);
    }

    @Bean
    public Binding automationDeadLetterBinding(Queue automationDeadLetterQueue, DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED);
    }

    // Recordatorio de cita (plan v2, S6): appointment_scheduled
    @Bean
    public Queue automationReminderScheduledQueue() {
        return QueueBuilder.durable(REMINDER_SCHEDULED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.APPOINTMENT_SCHEDULED)
                .build();
    }

    @Bean
    public Binding automationReminderScheduledBinding(Queue automationReminderScheduledQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationReminderScheduledQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED);
    }

    @Bean
    public Binding automationReminderScheduledDeadLetterBinding(Queue automationDeadLetterQueue,
                                                             DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED);
    }

    // Recordatorio de cita (plan v2, S6): appointment_rescheduled
    @Bean
    public Queue automationReminderRescheduledQueue() {
        return QueueBuilder.durable(REMINDER_RESCHEDULED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED)
                .build();
    }

    @Bean
    public Binding automationReminderRescheduledBinding(Queue automationReminderRescheduledQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationReminderRescheduledQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED);
    }

    @Bean
    public Binding automationReminderRescheduledDeadLetterBinding(Queue automationDeadLetterQueue,
                                                             DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED);
    }

    // Recordatorio de cita (plan v2, S6): appointment_cancelled
    @Bean
    public Queue automationReminderCancelledQueue() {
        return QueueBuilder.durable(REMINDER_CANCELLED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.APPOINTMENT_CANCELLED)
                .build();
    }

    @Bean
    public Binding automationReminderCancelledBinding(Queue automationReminderCancelledQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationReminderCancelledQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_CANCELLED);
    }

    @Bean
    public Binding automationReminderCancelledDeadLetterBinding(Queue automationDeadLetterQueue,
                                                             DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_CANCELLED);
    }

    // Recordatorio de cita (plan v2, S6): appointment_deleted
    @Bean
    public Queue automationReminderDeletedQueue() {
        return QueueBuilder.durable(REMINDER_DELETED_QUEUE)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DomainEventRoutingKeys.APPOINTMENT_DELETED)
                .build();
    }

    @Bean
    public Binding automationReminderDeletedBinding(Queue automationReminderDeletedQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(automationReminderDeletedQueue)
                .to(domainEventsExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_DELETED);
    }

    @Bean
    public Binding automationReminderDeletedDeadLetterBinding(Queue automationDeadLetterQueue,
                                                             DirectExchange domainEventsDeadLetterExchange) {
        return BindingBuilder.bind(automationDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(DomainEventRoutingKeys.APPOINTMENT_DELETED);
    }

    // ---- Eventos de pago de Payments (A4). Las colas nacen con EventQueues (DLX = jclinical.dlx, DLK = su clave);
    // la DLQ payments.dlq y sus bindings los declara clinerya-messaging: aqui no se declara otra (duplicaria mensajes).

    @Bean
    public Queue automationPaymentIssuedQueue() {
        return EventQueues.consumerQueue(PAYMENT_ISSUED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_ISSUED);
    }

    @Bean
    public Binding automationPaymentIssuedBinding(Queue automationPaymentIssuedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentIssuedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_ISSUED);
    }

    @Bean
    public Queue automationPaymentResendRequestedQueue() {
        return EventQueues.consumerQueue(PAYMENT_RESEND_REQUESTED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED);
    }

    @Bean
    public Binding automationPaymentResendRequestedBinding(Queue automationPaymentResendRequestedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentResendRequestedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED);
    }

    @Bean
    public Queue automationPaymentQueuedQueue() {
        return EventQueues.consumerQueue(PAYMENT_QUEUED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_QUEUED);
    }

    @Bean
    public Binding automationPaymentQueuedBinding(Queue automationPaymentQueuedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentQueuedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_QUEUED);
    }

    @Bean
    public Queue automationPaymentSuspendedQueue() {
        return EventQueues.consumerQueue(PAYMENT_SUSPENDED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED);
    }

    @Bean
    public Binding automationPaymentSuspendedBinding(Queue automationPaymentSuspendedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentSuspendedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED);
    }

    @Bean
    public Queue automationPaymentFailedQueue() {
        return EventQueues.consumerQueue(PAYMENT_FAILED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_FAILED);
    }

    @Bean
    public Binding automationPaymentFailedBinding(Queue automationPaymentFailedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentFailedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_FAILED);
    }

    @Bean
    public Queue automationPaymentRetryRejectedQueue() {
        return EventQueues.consumerQueue(PAYMENT_RETRY_REJECTED_QUEUE, DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED);
    }

    @Bean
    public Binding automationPaymentRetryRejectedBinding(Queue automationPaymentRetryRejectedQueue,
                                                         TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentRetryRejectedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED);
    }

    /** A5: Cash (B10) consume la misma clave con su propia cola; esta es la de Automation. */
    @Bean
    public Queue automationPaymentConfirmedQueue() {
        return EventQueues.consumerQueue(PAYMENT_CONFIRMED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED);
    }

    @Bean
    public Binding automationPaymentConfirmedBinding(Queue automationPaymentConfirmedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(automationPaymentConfirmedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED);
    }
}
