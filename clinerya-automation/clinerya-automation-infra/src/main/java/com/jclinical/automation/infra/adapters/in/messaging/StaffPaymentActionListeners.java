package com.jclinical.automation.infra.adapters.in.messaging;

import com.jclinical.automation.domain.ports.in.HandleStaffPaymentActionsUseCase;
import com.jclinical.automation.infra.config.AutomationRabbitConfig;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** Consumer Rabbit del reenvío; delega a una operación transaccional y no registra el cuerpo ni el QR. */
@Component
@Slf4j
public class StaffPaymentActionListeners {

    private final HandleStaffPaymentActionsUseCase actions;

    public StaffPaymentActionListeners(HandleStaffPaymentActionsUseCase actions) {
        this.actions = actions;
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_RESEND_REQUESTED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onResendRequested(PaymentQrResendRequestedEvent event) {
        log.debug("payment.codi.resend.requested recibido");
        actions.handle(event);
    }
}
