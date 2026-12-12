package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudCompletedService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Consume {@code fraud.assessment.completed} (contrato antifraude v1.0, etapa POST_WEBHOOK) y se lo pasa a
 * {@link FraudCompletedService} (B9). Cola {@code payments.fraud.assessment.completed} con su DLQ
 * (declarada por {@code FraudAssessmentTopology}); la fábrica de contenedores reintenta 3 veces y manda el mensaje
 * a la DLQ.
 *
 * <p>El servicio de antifraude (Python) no escribe el encabezado {@code __TypeId__}: el tipo se infiere del
 * parámetro del método. Una evaluación de otra clínica o con un valor fuera del contrato se rechaza con excepción
 * (termina en la DLQ tras los reintentos, no se descarta en silencio). Idempotente: el mismo mensaje entregado
 * dos veces no repite ningún efecto ({@code ux_fraud_reviews_post_webhook_correlation}).
 *
 * <p>Privacidad (I9): solo se registra el nombre del evento y el resultado, nunca ids ni cuerpo.
 */
@Component
public class FraudCompletedListener {

    /** Cola declarada por {@code FraudAssessmentTopology} (B5). */
    public static final String COMPLETED_QUEUE = "payments.fraud.assessment.completed";

    private static final Logger log = LoggerFactory.getLogger(FraudCompletedListener.class);

    private final FraudCompletedService service;

    public FraudCompletedListener(FraudCompletedService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @RabbitListener(queues = COMPLETED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onCompleted(FraudAssessmentCompleted completed) {
        FraudCompletedService.Outcome outcome = service.onCompleted(completed);
        log.info("fraud.assessment.completed procesado: {}", outcome);
    }
}
