package com.jclinical.automation.infra.adapters.in.messaging;

import com.jclinical.automation.domain.ports.in.HandlePaymentEventsUseCase;
import com.jclinical.automation.domain.ports.in.RetryPaymentUseCase;
import com.jclinical.automation.infra.config.AutomationRabbitConfig;
import com.jclinical.automation.infra.config.TransactionalPaymentEvents;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * El listener de RabbitMQ solo delega a un manejador {@code @Transactional} (N-10): una sola TX local por evento y el
 * ACK despues del commit. Cada cola de consumidor tiene su listener con el contenedor de reintentos del proyecto.
 */
class PaymentEventListenersTest {

    private final HandlePaymentEventsUseCase useCase = mock(HandlePaymentEventsUseCase.class);
    private final PaymentEventListeners listeners = new PaymentEventListeners(useCase);
    private final UUID id = UUID.randomUUID();

    @Test
    void eachListenerDelegatesItsEventToTheUseCase() {
        PaymentCodiIssuedEvent issued = new PaymentCodiIssuedEvent(id, id, id, id, 1, null, Instant.now());
        PaymentCodiSuspendedEvent suspended = new PaymentCodiSuspendedEvent(id, id, id, id, 1, "UNKNOWN", Instant.now());
        PaymentCodiFailedEvent failed = new PaymentCodiFailedEvent(id, id, id, id, 1, "ISSUE_FAILED", Instant.now());
        PaymentRetryRejectedEvent rejected = new PaymentRetryRejectedEvent(id, id, id, id, 2, "LIVE", Instant.now());

        PaymentCodiConfirmedEvent confirmed = new PaymentCodiConfirmedEvent(id, id, id, id, 1, 5L, Instant.now(), Instant.now());

        listeners.onConfirmed(confirmed);
        listeners.onIssued(issued);
        listeners.onSuspended(suspended);
        listeners.onFailed(failed);
        listeners.onRetryRejected(rejected);

        verify(useCase).onConfirmed(confirmed);
        verify(useCase).onIssued(issued);
        verify(useCase).onSuspended(suspended);
        verify(useCase).onFailed(failed);
        verify(useCase).onRetryRejected(rejected);
    }

    @Test
    void everyListenerReadsItsOwnQueueWithTheDomainEventContainerFactory() {
        Set<String> queues = Arrays.stream(PaymentEventListeners.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(RabbitListener.class))
                .filter(java.util.Objects::nonNull)
                .peek(annotation -> assertEquals("domainEventListenerContainerFactory", annotation.containerFactory()))
                .flatMap(annotation -> Arrays.stream(annotation.queues()))
                .collect(Collectors.toSet());

        assertTrue(queues.containsAll(Set.of(AutomationRabbitConfig.PAYMENT_ISSUED_QUEUE,
                AutomationRabbitConfig.PAYMENT_QUEUED_QUEUE,
                AutomationRabbitConfig.PAYMENT_SUSPENDED_QUEUE, AutomationRabbitConfig.PAYMENT_FAILED_QUEUE,
                AutomationRabbitConfig.PAYMENT_RETRY_REJECTED_QUEUE, AutomationRabbitConfig.PAYMENT_CONFIRMED_QUEUE)),
                queues.toString());
    }

    @Test
    void theTransactionalHandlerOpensOneTransactionPerEventAndPerRetry() {
        List<Method> entryPoints = Arrays.stream(TransactionalPaymentEvents.class.getDeclaredMethods())
                .filter(method -> java.lang.reflect.Modifier.isPublic(method.getModifiers()))
                .filter(method -> method.getName().startsWith("on") || method.getName().equals("retry"))
                .toList();

        assertTrue(entryPoints.size() >= 5, entryPoints.toString());
        for (Method method : entryPoints) {
            assertTrue(method.isAnnotationPresent(Transactional.class) || TransactionalPaymentEvents.class.isAnnotationPresent(Transactional.class),
                    method.getName() + " debe correr en una transaccion");
        }
        assertTrue(HandlePaymentEventsUseCase.class.isAssignableFrom(TransactionalPaymentEvents.class));
        assertTrue(RetryPaymentUseCase.class.isAssignableFrom(TransactionalPaymentEvents.class));
    }
}
