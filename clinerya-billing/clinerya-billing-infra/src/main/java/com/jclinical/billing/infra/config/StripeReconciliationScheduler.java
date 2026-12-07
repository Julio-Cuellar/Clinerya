package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.stripe.ReconcileResult;
import com.jclinical.billing.domain.stripe.StripeReconciliationService;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cada madrugada compara las suscripciones locales con Stripe y corrige lo que un webhook perdido
 * dejó mal. Solo corre con Stripe habilitado.
 */
@Component
@ConditionalOnProperty(name = "app.billing.stripe.enabled", havingValue = "true")
public class StripeReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(StripeReconciliationScheduler.class);

    private final StripeReconciliationService reconciliation;
    private final Clock clock;

    @Autowired
    public StripeReconciliationScheduler(StripeReconciliationService reconciliation) {
        this(reconciliation, Clock.systemUTC());
    }

    StripeReconciliationScheduler(StripeReconciliationService reconciliation, Clock clock) {
        this.reconciliation = reconciliation;
        this.clock = clock;
    }

    @Scheduled(cron = "${app.billing.stripe.reconcile-cron:0 0 3 * * *}")
    /** Concilia a diario las suscripciones con el estado real en Stripe y registra cuántas corrigió. */
    public void run() {
        try {
            ReconcileResult result = reconciliation.reconcile(clock.instant());
            log.info(">>>> [BILLING] Conciliacion con Stripe: {} revisadas, {} corregidas, {} con error",
                    result.checked(), result.corrected(), result.failed());
        } catch (RuntimeException e) {
            log.error(">>>> [BILLING] Error en la conciliacion con Stripe", e);
        }
    }
}
