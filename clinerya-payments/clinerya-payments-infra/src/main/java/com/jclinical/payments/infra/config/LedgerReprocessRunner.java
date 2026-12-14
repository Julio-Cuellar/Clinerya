package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.ledger.LedgerReprocessService;
import com.jclinical.payments.domain.ledger.ReprocessReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * Reproceso único de la bandeja M3 hacia el ledger al arrancar (M-casos). Solo se registra con
 * {@code app.payments.ledger.reprocess-on-startup=true}; está apagado por defecto. Es idempotente:
 * dejarlo encendido tras la primera corrida no duplica nada, pero se apaga una vez que
 * {@code tools/migrations/payments_m_casos_check.sql} no reporta pendientes. Solo registra conteos
 * (nunca ids de transacción ni cuerpos).
 */
public class LedgerReprocessRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LedgerReprocessRunner.class);

    private final LedgerReprocessService service;
    private final int maxRows;

    public LedgerReprocessRunner(LedgerReprocessService service, int maxRows) {
        this.service = service;
        this.maxRows = maxRows;
    }

    @Override
    public void run(ApplicationArguments args) {
        ReprocessReport report = service.reprocess(maxRows);
        log.info("Reproceso de la bandeja de Pey: registradas={}, ya registradas={}, notificaciones repetidas ignoradas={}, "
                        + "incompletas={}, sin intent={}, con error={}",
                report.recorded(), report.alreadyRecorded(), report.ignoredRenotifications(),
                report.skippedIncomplete(), report.skippedWithoutIntent(), report.failed());
        if (report.skippedIncomplete() + report.skippedWithoutIntent() + report.failed() > 0) {
            log.warn("El reproceso dejó filas sin resolver: revisar con payments_m_casos_check.sql");
        }
    }
}
