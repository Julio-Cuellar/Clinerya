package com.jclinical.cash.infra.adapters.in.messaging;

import com.jclinical.cash.domain.ports.in.HandleConfirmedPeyPaymentUseCase;
import com.jclinical.cash.infra.config.CashRabbitConfig;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Listener de {@code payment.codi.confirmed} para Cash (H4). Solo delega: una TX local por evento y el ACK ocurre
 * después del commit. No registra el cuerpo del evento (I9). Tras los reintentos del contenedor el mensaje pasa al
 * DLX y queda en {@code payments.dlq}. Si el ensamblado no incluye el adaptador de Payments (sin paciente ni cuenta
 * de Pey), la cola no tiene consumidor activo y el caso de uso falla de forma explícita.
 */
@Component
@Slf4j
public class PaymentConfirmedCashListener {

    private final ObjectProvider<HandleConfirmedPeyPaymentUseCase> handler;

    public PaymentConfirmedCashListener(ObjectProvider<HandleConfirmedPeyPaymentUseCase> handler) {
        this.handler = handler;
    }

    @RabbitListener(queues = CashRabbitConfig.PAYMENT_CONFIRMED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onConfirmed(PaymentCodiConfirmedEvent event) {
        log.debug("payment.codi.confirmed recibido en Cash");
        HandleConfirmedPeyPaymentUseCase useCase = handler.getIfAvailable();
        if (useCase == null) {
            throw new IllegalStateException("Cash no tiene configurado el registro de anticipos de Pey.");
        }
        useCase.onConfirmed(event);
    }
}
