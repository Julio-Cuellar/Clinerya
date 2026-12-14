package com.jclinical.automation.infra.adapters.in.messaging;

import com.jclinical.automation.domain.ports.in.HandleStaffPaymentActionsUseCase;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.automation.domain.service.StaffPaymentActionService;
import com.jclinical.automation.infra.config.AutomationRabbitConfig;
import com.jclinical.automation.infra.config.TransactionalPaymentEvents;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class StaffPaymentActionListenersTest {

    @Test
    void listenerUsesTheDedicatedQueueAndDelegatesWithoutTransformingTheEvent() {
        HandleStaffPaymentActionsUseCase useCase = mock(HandleStaffPaymentActionsUseCase.class);
        StaffPaymentActionListeners listener = new StaffPaymentActionListeners(useCase);
        UUID id = UUID.randomUUID();
        PaymentQrResendRequestedEvent event = new PaymentQrResendRequestedEvent(id, id, id, id, id,
                Instant.parse("2026-12-14T16:00:00Z"), Instant.parse("2026-12-14T15:00:00Z"));

        listener.onResendRequested(event);

        verify(useCase).handle(event);
        RabbitListener annotation = method().getAnnotation(RabbitListener.class);
        assertEquals(AutomationRabbitConfig.PAYMENT_RESEND_REQUESTED_QUEUE, annotation.queues()[0]);
        assertEquals("domainEventListenerContainerFactory", annotation.containerFactory());
    }

    @Test
    void transactionalWrapperOpensATransactionForTheNewEntryPoint() throws Exception {
        Method method = TransactionalPaymentEvents.class.getMethod("handle", PaymentQrResendRequestedEvent.class);
        assertTrue(method.isAnnotationPresent(Transactional.class));
        assertTrue(HandleStaffPaymentActionsUseCase.class.isAssignableFrom(TransactionalPaymentEvents.class));

        StaffPaymentActionService actions = mock(StaffPaymentActionService.class);
        TransactionalPaymentEvents wrapper = new TransactionalPaymentEvents(mock(PaymentEventService.class), actions);
        UUID id = UUID.randomUUID();
        PaymentQrResendRequestedEvent event = new PaymentQrResendRequestedEvent(id, id, id, id, id, Instant.now(), Instant.now());
        wrapper.handle(event);
        verify(actions).handle(event);
    }

    private Method method() {
        try {
            return StaffPaymentActionListeners.class.getMethod("onResendRequested", PaymentQrResendRequestedEvent.class);
        } catch (NoSuchMethodException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
