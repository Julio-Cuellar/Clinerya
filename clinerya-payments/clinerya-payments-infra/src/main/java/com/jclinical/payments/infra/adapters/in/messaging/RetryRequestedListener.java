package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.PaymentRetryRequestedEvent;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.Objects;

/**
 * B6b: consume {@code payment.retry.requested} (intento {@code n+1}, mandado por Automation) y reutiliza el flujo de
 * emision de B6 con el {@code intentId} y el numero de intento que impone Automation. Se crea solo con la emision
 * habilitada. Un comando incompleto es invalido y se rechaza con excepcion: tras los reintentos del contenedor termina
 * en la DLQ en lugar de perderse. La idempotencia y las respuestas ({@code payment.retry.rejected}, etc.) viven en
 * {@link CodiIssuanceService}. Solo se registra el nombre del evento (I9).
 */
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "false", matchIfMissing = true)
public class RetryRequestedListener {

    private static final Logger log = LoggerFactory.getLogger(RetryRequestedListener.class);

    private final CodiIssuanceService service;

    public RetryRequestedListener(CodiIssuanceService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @RabbitListener(queues = PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onRetryRequested(PaymentRetryRequestedEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("payment.retry.requested vacio");
        }
        log.debug("payment.retry.requested recibido");
        service.handle(IssuanceCommand.retryRequested(event.eventId(), event.clinicId(), event.requestId(),
                event.intentId(), event.holdId(), event.doctorStaffId(), event.attemptNumber(), event.depositCents(),
                event.validUntil()));
    }
}
