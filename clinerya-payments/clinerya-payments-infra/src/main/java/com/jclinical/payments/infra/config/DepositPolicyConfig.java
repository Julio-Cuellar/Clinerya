package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.ClinicDepositQuote;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.policy.DepositPolicyService;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcClinicPeyAccountRepository;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcDepositPolicyRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

/**
 * Ensambla la cuenta de Pey por clínica y la política de anticipo (B2).
 *
 * <p>Los dos límites externos no tienen valor por defecto porque no están verificados (Q-L3, Q-L4):
 * {@code app.payments.codi.max-charge-cents} (límite vigente de un cobro CoDi, centavos) y
 * {@code app.payments.pey.max-qr-ttl-seconds} (vigencia máxima del QR en Pey). Mientras falte alguno,
 * {@link DepositPolicyService} no se crea y nada puede cotizar un anticipo (fail-closed). Un valor no
 * positivo detiene el arranque.
 */
@Configuration
public class DepositPolicyConfig {

    @Bean
    public ClinicPeyAccountPort clinicPeyAccountPort(JdbcTemplate jdbcTemplate) {
        return new JdbcClinicPeyAccountRepository(jdbcTemplate);
    }

    @Bean
    public DepositPolicyPort depositPolicyPort(JdbcTemplate jdbcTemplate) {
        return new JdbcDepositPolicyRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.payments",
            name = {"codi.max-charge-cents", "pey.max-qr-ttl-seconds"})
    public DepositPolicyService depositPolicyService(
            DepositPolicyPort policies,
            ClinicPeyAccountPort accounts,
            @Value("${app.payments.codi.max-charge-cents}") long maxChargeCents,
            @Value("${app.payments.pey.max-qr-ttl-seconds}") long maxQrTtlSeconds) {
        return new DepositPolicyService(policies, accounts,
                new DepositLimits(maxChargeCents, Duration.ofSeconds(maxQrTtlSeconds)));
    }

    /**
     * Contrato público de cotización para otros módulos (A3): solo existe cuando existe {@link DepositPolicyService},
     * es decir, cuando los límites externos están configurados. Sin él, los consumidores no cotizan (fail-closed).
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.payments",
            name = {"codi.max-charge-cents", "pey.max-qr-ttl-seconds"})
    public DepositQuotePort depositQuotePort(DepositPolicyService depositPolicyService) {
        return new ClinicDepositQuote(depositPolicyService);
    }
}
