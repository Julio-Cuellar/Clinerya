package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.ports.out.DepositDecisionPort;
import com.jclinical.automation.infra.adapters.out.crossmodule.NoDepositDecisionAdapter;
import com.jclinical.automation.infra.adapters.out.crossmodule.QuotedDepositDecisionAdapter;
import com.jclinical.automation.infra.adapters.out.crossmodule.TreatmentCatalogAdapter;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.treatments.domain.ports.in.PublicTreatmentCatalogUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cableado explicito de la decision de anticipo (A3). Un unico bean {@link DepositDecisionPort}, sin
 * {@code @Primary}: con el contrato publico {@link DepositQuotePort} de core en el contexto (Payments lo publica solo
 * cuando sus limites externos estan configurados) es el adaptador real; sin el, nadie exige anticipo (fail-closed:
 * sin politica verificable no se inventa un cobro), que es el comportamiento anterior al plan de pagos.
 */
@Configuration
public class AutomationDepositConfig {

    private static final Logger log = LoggerFactory.getLogger(AutomationDepositConfig.class);

    @Bean
    public DepositDecisionPort automationDepositDecision(ObjectProvider<DepositQuotePort> quotes,
                                                         PublicTreatmentCatalogUseCase treatmentCatalog,
                                                         ObjectProvider<NotificationPublisherPort> notices) {
        DepositQuotePort quotePort = quotes.getIfAvailable();
        if (quotePort == null) {
            log.info("Sin cotizacion de anticipo disponible (Payments sin limites configurados): ninguna cita exige anticipo");
            return new NoDepositDecisionAdapter();
        }
        return new QuotedDepositDecisionAdapter(quotePort, new TreatmentCatalogAdapter(treatmentCatalog),
                notices.getIfAvailable());
    }
}
