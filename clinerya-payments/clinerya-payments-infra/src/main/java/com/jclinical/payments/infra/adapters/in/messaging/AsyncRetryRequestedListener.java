package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.PaymentRetryRequestedEvent;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.async.IssuanceAcceptancePort;
import com.jclinical.payments.domain.issuance.async.IssuanceCapacityExceededException;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;

/** Acepta reintentos de forma durable y confirma Rabbit solo tras el commit. */
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "true")
public class AsyncRetryRequestedListener {
    private final IssuanceAcceptancePort acceptance;
    private final IntakeGate gate;

    public AsyncRetryRequestedListener(IssuanceAcceptancePort acceptance, IntakeGate gate) {
        this.acceptance = acceptance;
        this.gate = gate;
    }

    @RabbitListener(id = "paymentsAsyncRetryRequested", queues = PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE,
            containerFactory = PaymentsRabbitConfig.INTAKE_CONTAINER_FACTORY)
    public void onRetryRequested(PaymentRetryRequestedEvent event, Channel channel, Message raw) throws Exception {
        if (event == null) throw new IllegalArgumentException("payment.retry.requested vacio");
        IssuanceCommand command = IssuanceCommand.retryRequested(event.eventId(), event.clinicId(), event.requestId(),
                event.intentId(), event.holdId(), event.doctorStaffId(), event.attemptNumber(), event.depositCents(),
                event.validUntil());
        try {
            acceptance.accept(command);
            channel.basicAck(raw.getMessageProperties().getDeliveryTag(), false);
        } catch (IssuanceCapacityExceededException | DataAccessException transientFailure) {
            gate.pause();
            channel.basicNack(raw.getMessageProperties().getDeliveryTag(), false, true);
        }
    }
}
