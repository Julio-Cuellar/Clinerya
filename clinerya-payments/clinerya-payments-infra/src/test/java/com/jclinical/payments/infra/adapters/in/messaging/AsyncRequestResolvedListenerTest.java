package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.issuance.async.InsertJobResult;
import com.jclinical.payments.domain.issuance.async.IssuanceAcceptancePort;
import com.jclinical.payments.domain.issuance.async.IssuanceCapacityExceededException;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AsyncRequestResolvedListenerTest {
    @Test
    void acknowledgesOnlyAfterAcceptanceReturns() throws Exception {
        var acceptance = mock(IssuanceAcceptancePort.class);
        var gate = mock(IntakeGate.class);
        var channel = mock(Channel.class);
        var raw = message();
        new AsyncRequestResolvedListener(acceptance, gate).onRequestResolved(paymentRequired(), channel, raw);
        var order = inOrder(acceptance, channel);
        order.verify(acceptance).accept(org.mockito.ArgumentMatchers.any());
        order.verify(channel).basicAck(17L, false);
    }

    @Test
    void capacityExhaustionPausesIntakeAndPreservesTheRabbitMessage() throws Exception {
        var acceptance = mock(IssuanceAcceptancePort.class);
        org.mockito.Mockito.doThrow(new IssuanceCapacityExceededException(InsertJobResult.GLOBAL_CAPACITY_FULL))
                .when(acceptance).accept(org.mockito.ArgumentMatchers.any());
        var gate = mock(IntakeGate.class);
        var channel = mock(Channel.class);
        new AsyncRequestResolvedListener(acceptance, gate).onRequestResolved(paymentRequired(), channel, message());
        verify(gate).pause();
        verify(channel, never()).basicAck(17L, false);
        verify(channel).basicNack(17L, false, true);
    }

    private static Message message() {
        var properties = new MessageProperties();
        properties.setDeliveryTag(17L);
        return new Message(new byte[0], properties);
    }

    private static RequestResolvedMessage paymentRequired() {
        return new RequestResolvedMessage(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "PAYMENT_REQUIRED", UUID.randomUUID(), UUID.randomUUID(), 100L, Instant.parse("2030-01-01T00:00:00Z"));
    }
}
