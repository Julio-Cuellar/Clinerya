package com.jclinical.cash.infra.adapters.in.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.jclinical.cash.domain.ports.in.HandleConfirmedPeyPaymentUseCase;
import com.jclinical.cash.infra.config.CashRabbitConfig;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class PaymentConfirmedCashListenerTest {

    private final PaymentCodiConfirmedEvent event = new PaymentCodiConfirmedEvent(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1, 15_050L, Instant.now(), Instant.now());

    @Test
    void delegatesTheConfirmedPaymentToTheUseCase() {
        HandleConfirmedPeyPaymentUseCase useCase = mock(HandleConfirmedPeyPaymentUseCase.class);
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("useCase", useCase);

        new PaymentConfirmedCashListener(beans.getBeanProvider(HandleConfirmedPeyPaymentUseCase.class))
                .onConfirmed(event);

        verify(useCase).onConfirmed(event);
    }

    @Test
    void withoutTheUseCaseTheMessageFailsSoItReachesTheDeadLetterQueueInsteadOfBeingLost() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();

        PaymentConfirmedCashListener listener = new PaymentConfirmedCashListener(
                beans.getBeanProvider(HandleConfirmedPeyPaymentUseCase.class));

        assertThrows(IllegalStateException.class, () -> listener.onConfirmed(event));
    }

    @Test
    void listensOnItsOwnQueueWithTheDomainEventContainerFactory() throws NoSuchMethodException {
        Method method = PaymentConfirmedCashListener.class.getMethod("onConfirmed", PaymentCodiConfirmedEvent.class);
        RabbitListener annotation = method.getAnnotation(RabbitListener.class);

        assertEquals(CashRabbitConfig.PAYMENT_CONFIRMED_QUEUE, annotation.queues()[0]);
        assertEquals("domainEventListenerContainerFactory", annotation.containerFactory());
    }
}
