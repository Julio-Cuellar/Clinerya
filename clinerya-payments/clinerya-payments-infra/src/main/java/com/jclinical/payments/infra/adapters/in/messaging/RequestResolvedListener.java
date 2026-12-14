package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.Objects;

/**
 * B6: consume {@code appointment.request.resolved} y, solo cuando exige anticipo, ordena emitir el CoDi
 * ({@link CodiIssuanceService#handle}). Se crea unicamente si la emision esta habilitada
 * ({@code app.payments.codi.issuance-enabled}); sin ella el mensaje se acumula en su cola.
 *
 * <p><b>Transaccion y ACK:</b> el servicio maneja sus transacciones cortas (§6.1); el ACK ocurre al volver. Un error
 * tecnico se propaga: el contenedor reintenta 3 veces y despues va a la DLQ (nunca se descarta en silencio).
 * <b>Idempotencia:</b> {@code eventId} es la clave del comando ({@code consumed_commands}); una reentrega no repite
 * efectos. <b>Privacidad:</b> solo se registra el nombre del evento.
 */
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "false", matchIfMissing = true)
public class RequestResolvedListener {

    private static final Logger log = LoggerFactory.getLogger(RequestResolvedListener.class);

    private final CodiIssuanceService service;

    public RequestResolvedListener(CodiIssuanceService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @RabbitListener(queues = PaymentsRabbitConfig.REQUEST_RESOLVED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onRequestResolved(RequestResolvedMessage message) {
        if (message == null || !message.requiresPayment()) {
            log.debug("appointment.request.resolved sin cobro: ignorado");
            return;
        }
        service.handle(IssuanceCommand.requestResolved(message.eventId(), message.clinicId(), message.requestId(),
                message.holdId(), message.doctorStaffId(), message.depositCents(), message.validUntil()));
    }
}
