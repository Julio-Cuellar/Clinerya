package com.jclinical.payments.infra.adapters.in.scheduling;

import com.jclinical.payments.domain.webhook.DispatchReport;
import com.jclinical.payments.domain.webhook.WebhookProcessingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Objects;

/**
 * Dispara B8 periódicamente: procesa las filas {@code RECEIVED} de la bandeja del webhook de Pey. No necesita el
 * webhook para correr: también recoge las filas que quedaron esperando (intent aún en emisión, fallo transitorio).
 * Varias instancias conviven: cada fila se toma con {@code FOR UPDATE SKIP LOCKED}.
 *
 * <p>Propiedades: {@code app.payments.pey.dispatch.enabled} (por defecto {@code true}),
 * {@code app.payments.pey.dispatch.interval-ms} (2000) y {@code app.payments.pey.dispatch.batch-size} (50).
 * Una falla inesperada se registra sin datos del pago y el siguiente ciclo reintenta.
 */
public class PeyWebhookDispatchScheduler {

    private static final Logger log = LoggerFactory.getLogger(PeyWebhookDispatchScheduler.class);

    private final WebhookProcessingService service;
    private final int batchSize;

    public PeyWebhookDispatchScheduler(WebhookProcessingService service, int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize debe ser >= 1");
        }
        this.service = Objects.requireNonNull(service, "service");
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.payments.pey.dispatch.interval-ms:2000}")
    public void dispatch() {
        try {
            DispatchReport report = service.processPending(batchSize);
            if (report.processed() > 0 || report.failed() > 0) {
                log.info("Bandeja de Pey: {}", report);
            }
        } catch (RuntimeException e) {
            log.error("La bandeja de Pey no se pudo procesar: {}", e.getClass().getSimpleName());
        }
    }
}
