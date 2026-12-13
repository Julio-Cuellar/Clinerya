package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.policy.DepositPolicyService;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.settings.ClinicBankAccountsPort;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase;
import com.jclinical.payments.domain.settings.PeyConnectionCheckPort;
import com.jclinical.payments.domain.settings.PeySettingsAuditPort;
import com.jclinical.payments.domain.settings.PeySettingsPermissionPort;
import com.jclinical.payments.domain.settings.PeySettingsService;
import com.jclinical.payments.domain.settings.DepositPolicySettingsService;
import com.jclinical.payments.domain.settings.ManageDepositPolicyUseCase;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;

/** Ensambla la configuración de Pey con los puertos por clínica y las transacciones de Payments. */
@Configuration(proxyBeanMethods = false)
public class PeySettingsConfig {

    private static final int WEBHOOK_KEY_BYTES = 32;

    /** Compone el caso de uso transaccional con claves de URL aleatorias y un reloj UTC. */
    @Bean
    public ManagePeySettingsUseCase peySettings(PlatformTransactionManager manager, ClinicPeyCredentialsPort credentials,
                                               ClinicPeyAccountPort accounts, PeyClientProvider clients,
                                               PeySettingsAuditPort audit, PeyConnectionCheckPort connection,
                                               PeySettingsPermissionPort permissions, ClinicBankAccountsPort banks) {
        SecureRandom random = new SecureRandom();
        var settings = new PeySettingsService(credentials, accounts, invalidateAfterCommit(clients), audit,
                connection, permissions, banks, () -> {
                    byte[] bytes = new byte[WEBHOOK_KEY_BYTES];
                    random.nextBytes(bytes);
                    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
                }, Clock.systemUTC());
        return new TransactionalPeySettingsUseCase(settings, manager);
    }

    /** Ensambla los ajustes de anticipo con los mismos permisos y auditoría que la configuración Pey. */
    @Bean
    @ConditionalOnProperty(prefix = "app.payments", name = {"codi.max-charge-cents", "pey.max-qr-ttl-seconds"})
    public ManageDepositPolicyUseCase depositPolicySettings(PlatformTransactionManager manager,
            DepositPolicyPort policies, ClinicPeyAccountPort accounts, DepositPolicyService domain,
            PeySettingsPermissionPort permissions, PeySettingsAuditPort audit,
            @Value("${app.payments.codi.max-charge-cents}") long maxChargeCents,
            @Value("${app.payments.pey.max-qr-ttl-seconds}") long maxQrTtlSeconds) {
        var limits = new DepositLimits(maxChargeCents, java.time.Duration.ofSeconds(maxQrTtlSeconds));
        return new TransactionalDepositPolicyUseCase(new DepositPolicySettingsService(policies, accounts, domain,
                limits, permissions, audit, Clock.systemUTC()), manager);
    }

    /** Usa la misma URL base de Pey que la integración de Payments. */
    @Bean
    public PeyConnectionCheckPort peyConnectionChecker(@Value("${app.payments.pey.base-url}") String baseUrl) {
        return new PeyConnectionChecker(baseUrl);
    }

    /** Crea la bitácora JDBC de configuración de Pey. */
    @Bean
    public PeySettingsAuditPort peySettingsAudit(JdbcTemplate jdbc) {
        return new JdbcPeySettingsAudit(jdbc);
    }

    private static PeyClientProvider invalidateAfterCommit(PeyClientProvider delegate) {
        return new PeyClientProvider() {
            @Override
            public PeyClient forClinic(UUID clinicId) {
                return delegate.forClinic(clinicId);
            }

            @Override
            public void invalidate(UUID clinicId) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        delegate.invalidate(clinicId);
                    }
                });
            }
        };
    }
}
