package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudAssessmentRejectedException;
import com.jclinical.payments.domain.fraud.FraudCompletedService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FraudCompletedListenerTest {

    private final FraudCompletedService service = mock(FraudCompletedService.class);
    private final FraudCompletedListener listener = new FraudCompletedListener(service);
    private final FraudAssessmentCompleted completed = new FraudAssessmentCompleted("1.0", UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "POST_WEBHOOK", Decision.ALLOW, 0, "v1.0.0",
            List.of(), OffsetDateTime.parse("2026-12-14T15:30:00Z"));

    @Test
    void theCompletedEventIsHandedToTheService() {
        when(service.onCompleted(completed)).thenReturn(FraudCompletedService.Outcome.PAID);

        listener.onCompleted(completed);

        verify(service).onCompleted(completed);
    }

    @Test
    void aRejectedAssessmentPropagatesSoItEndsInTheDeadLetterQueue() {
        FraudAssessmentRejectedException rejected = new FraudAssessmentRejectedException("otra clínica");
        when(service.onCompleted(completed)).thenThrow(rejected);

        assertSame(rejected, assertThrows(FraudAssessmentRejectedException.class, () -> listener.onCompleted(completed)));
    }

    @Test
    void itListensOnTheCompletedQueueWithTheDomainEventFactory() throws Exception {
        Method method = FraudCompletedListener.class.getMethod("onCompleted", FraudAssessmentCompleted.class);
        RabbitListener annotation = method.getAnnotation(RabbitListener.class);

        assertEquals("payments.fraud.assessment.completed", annotation.queues()[0]);
        assertEquals("domainEventListenerContainerFactory", annotation.containerFactory());
    }
}
