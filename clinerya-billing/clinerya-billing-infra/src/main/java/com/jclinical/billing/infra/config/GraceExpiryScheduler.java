package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.stripe.GraceExpiryResult;
import com.jclinical.billing.domain.stripe.StripeBillingService;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cada hora pasa a solo lectura (LAPSED) los planes cuya gracia de 7 días ya terminó, aunque
 * Stripe no mande otro evento. Solo corre con Stripe habilitado.
 */
@Component
@ConditionalOnProperty(name = "app.billing.stripe.enabled", havingValue = "true")
public class GraceExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(GraceExpiryScheduler.class);

    private final StripeBillingService billing;
    private final Clock clock;

    @Autowired
    public GraceExpiryScheduler(StripeBillingService billing) {
        this(billing, Clock.systemUTC());
    }

    GraceExpiryScheduler(StripeBillingService billing, Clock clock) {
        this.billing = billing;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    /** Cada hora pasa a solo lectura los planes cuya gracia ya terminó. */
    public void run() {
        try {
            GraceExpiryResult result = billing.expireGrace(clock.instant());
            if (result.expired() > 0 || result.failed() > 0) {
                log.info(">>>> [BILLING] Gracia vencida: {} plan(es) pasaron a solo lectura, {} con error",
                        result.expired(), result.failed());
            }
        } catch (RuntimeException e) {
            log.error(">>>> [BILLING] Error al vencer planes en gracia", e);
        }
    }
}
