package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.jobs.JobsReport;
import com.jclinical.payments.domain.jobs.PaymentJobsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Objects;

/**
 * Dispara los jobs de B12 de forma periodica. APAGADO por defecto: solo existe como bean con
 * {@code app.payments.jobs.enabled=true} ({@link PaymentJobsConfig}). Varias instancias conviven: cada transicion es un
 * compare-and-set por fila y los eventos tienen id determinista, asi que una segunda ejecucion simultanea no duplica
 * efectos. Propiedades: {@code app.payments.jobs.interval-ms} (60 000) y {@code app.payments.jobs.initial-delay-ms}
 * (30 000, para no correr contra un arranque a medias). Una falla inesperada se registra sin datos del pago y el
 * siguiente ciclo reintenta.
 */
public class PaymentJobsScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentJobsScheduler.class);

    private final PaymentJobsService service;

    public PaymentJobsScheduler(PaymentJobsService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Scheduled(fixedDelayString = "${app.payments.jobs.interval-ms:60000}",
            initialDelayString = "${app.payments.jobs.initial-delay-ms:30000}")
    public void run() {
        try {
            JobsReport report = service.runAll();
            if (report.anyTransition() || report.failedStages() > 0) {
                log.info("Jobs de pagos: {}", report);
            }
        } catch (RuntimeException failure) {
            log.error("Los jobs de pagos no se pudieron ejecutar: {}", failure.getClass().getSimpleName());
        }
    }
}
