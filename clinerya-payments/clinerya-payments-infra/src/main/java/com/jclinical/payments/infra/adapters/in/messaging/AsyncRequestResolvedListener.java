package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.async.IssuanceAcceptancePort;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import com.rabbitmq.client.Channel;

/** Acepta el comando asíncrono; el ACK sucede únicamente después del retorno transaccional del puerto. */
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "true")
public class AsyncRequestResolvedListener {
    private final IssuanceAcceptancePort acceptance;
    private final IntakeGate gate;

    public AsyncRequestResolvedListener(IssuanceAcceptancePort acceptance, IntakeGate gate) {
        this.acceptance = acceptance;
        this.gate = gate;
    }

    @RabbitListener(id = "paymentsAsyncRequestResolved", queues = PaymentsRabbitConfig.REQUEST_RESOLVED_QUEUE,
            containerFactory = PaymentsRabbitConfig.INTAKE_CONTAINER_FACTORY)
    public void onRequestResolved(RequestResolvedMessage message, Channel channel, Message raw) throws Exception {
        if (message == null || !message.requiresPayment()) {
            channel.basicAck(raw.getMessageProperties().getDeliveryTag(), false);
            return;
        }
        acceptThenAck(IssuanceCommand.requestResolved(message.eventId(), message.clinicId(), message.requestId(),
                message.holdId(), message.doctorStaffId(), message.depositCents(), message.validUntil()), channel, raw);
    }

    private void acceptThenAck(IssuanceCommand command, Channel channel, Message raw) throws Exception {
        try {
            acceptance.accept(command);
            channel.basicAck(raw.getMessageProperties().getDeliveryTag(), false);
        } catch (com.jclinical.payments.domain.issuance.async.IssuanceCapacityExceededException | DataAccessException transientFailure) {
            gate.pause();
            channel.basicNack(raw.getMessageProperties().getDeliveryTag(), false, true);
        }
    }
}
